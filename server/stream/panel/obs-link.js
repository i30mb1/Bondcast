// Связь панели с OBS: соединение, пароль и «Подключить OBS».
//
// Из контейнера видно только, пускает ли порт. «OBS закрыт» и «связь в нём выключена» снаружи
// одинаковы: порт молчит. Различает их скрипт на Windows (launch-obs.ps1): человек жмёт кнопку,
// браузер открывает bondcast-obs://connect, скрипт смотрит на OBS и докладывает сюда.
//
// Кому верим в докладе. Панель видна всей домашней сети, а страница любого сайта умеет слать
// запросы на localhost. Поэтому доклад принимается, только если:
//   • в нём ключ из panel-data/obs-link.key — его читает лишь программа на этом компьютере;
//   • кнопку в панели нажали только что: чужой сайт, открывший ссылку, настройки OBS не тронет;
//   • это не браузер (у скрипта нет Origin).
// Пароль лежит в той же папке; из панели он уходит только в сам OBS — ни в ответы, ни в лог.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const CONNECT_MS = 5000;
// Неверный пароль OBS может показывать всплывающим окном — не стучимся с ним раз в две секунды.
const REFUSED_PAUSE_MS = 15000;
const WAIT_SCRIPT_MS = 25000; // нажал кнопку, а скрипт так и не отозвался
const WANTED_MS = 60000;      // браузер спрашивает «Открыть приложение?» — человек думает
const CLOSE_MS = 190000;      // столько launch-obs.ps1 ждёт закрытия OBS, с запасом
const OPENING_MS = 60000;     // OBS запускается
const DISABLED_MS = 190000;   // сколько помнить, что OBS открыт с выключенной связью
const FORGET_MS = 180000;     // дольше неудачу не показываем: про неё уже забыли

const AUTH_FAILED = 4009; // код закрытия obs-websocket

const TEXT = {
  waiting: 'Жду ответа компьютера. Браузер спросит — нажми «Открыть»',
  silent: 'Компьютер не ответил. Открой панель на том компьютере, где стоит OBS, и нажми ещё раз',
  working: 'Подключаю OBS…',
  close: 'Закрой OBS — остальное сделаю сам. Если в нём идёт трансляция, сначала закончи её',
  close_timeout: 'OBS так и не закрыли. Закрой и нажми ещё раз',
  opening: 'OBS запускается…',
  no_answer: 'OBS открылся, но панель не пускает. Нажми ещё раз или включи связь сам, «Вручную»',
  no_obs: 'OBS не найден на этом компьютере. Установи его с obsproject.com',
  bad_config: 'Настройки связи OBS не прочитались, поэтому я их не трогал. Включи её сам, «Вручную»',
};

function createObsLink({ obs, dataDir, logger, hosts, port = 4455, now = Date.now, connectMs = CONNECT_MS }) {
  const statePath = path.join(dataDir, 'obs-link.json');
  const keyPath = path.join(dataDir, 'obs-link.key');
  const log = (level, message) => logger.log('panel', level, `связь с OBS: ${message}`);

  // seen — связь уже работала: значит, в OBS она включена, и молчащий порт — это закрытый OBS.
  let saved = { password: null, port: null, seen: false };
  try {
    const raw = JSON.parse(fs.readFileSync(statePath, 'utf8'));
    saved = { password: raw.password || null, port: Number(raw.port) || null, seen: Boolean(raw.seen) };
  } catch (e) {
    if (e.code !== 'ENOENT') log('warn', `прежняя связь не прочиталась: ${e.code || 'файл испорчен'}`);
  }

  // Пишем в сам файл, а не подменяем его: права, поставленные на файл в Windows, должны остаться.
  const write = (file, text) => {
    fs.mkdirSync(dataDir, { recursive: true });
    fs.writeFileSync(file, text, { mode: 0o600 });
  };
  function save(patch) {
    saved = { ...saved, ...patch };
    try {
      write(statePath, JSON.stringify(saved));
    } catch (e) {
      log('error', `не сохранилась: ${e.message}`);
    }
  }

  function readKey() {
    try {
      const key = fs.readFileSync(keyPath, 'utf8').trim();
      if (/^[0-9a-f]{64}$/.test(key)) return key;
    } catch (e) { /* ещё не создан */ }
    const key = crypto.randomBytes(32).toString('hex');
    write(keyPath, key);
    return key;
  }
  let key = null;
  try {
    key = readKey();
  } catch (e) {
    log('error', `ключ для launch-obs.ps1 не записался: ${e.message}`);
  }

  // --- Соединение ---
  let connected = false;
  let host = null;
  let connecting = null;
  let failure = null; // { kind, at }
  let refusedAt = 0;
  let disabledAt = 0; // скрипт видел OBS открытым, а связь в нём — выключенной
  // «Открылось» — ещё не связь: завис OBS — сокет он откроет, а поздоровается ли, неизвестно. Поэтому ставим её в open().
  obs.on('ConnectionClosed', () => { connected = false; });
  // OBS молчит: связь рвём и сразу считаем её потерянной — закрытия сокета от зависшего ждать полминуты.
  let closing = null;
  function drop() {
    connected = false;
    failure = { kind: 'unknown' };
    closing = closing || obs.disconnect().catch(() => {}).finally(() => { closing = null; });
    // Вежливое закрытие зависший OBS не подтвердит, и библиотека ждала бы его полминуты.
    if (obs.socket && obs.socket.terminate) obs.socket.terminate();
  }

  // Одна попытка. Зависший OBS соединение принимает, а здороваться не приходит — ждать не вечно.
  async function attempt(address) {
    let timer;
    let late = false;
    // Пока прежний сокет не закрылся, новый не открываем: библиотека копила бы попытки, а потом начала все разом — и ошибка
    // забытого сокета роняла панель.
    const connect = async () => {
      if (closing) await closing;
      if (!late) await obs.connect(`ws://${address}:${saved.port || port}`, saved.password || undefined);
    };
    try {
      await Promise.race([
        connect(),
        new Promise((_, reject) => {
          timer = setTimeout(() => {
            late = true;
            drop();
            reject(Object.assign(new Error('OBS не отвечает'), { slow: true }));
          }, connectMs);
        }),
      ]);
    } finally {
      clearTimeout(timer);
    }
  }

  async function open() {
    if (now() - refusedAt < REFUSED_PAUSE_MS) throw Object.assign(new Error('OBS просит пароль'), { obsState: 'password' });
    let slow = null;
    for (const address of [...new Set([host, ...hosts].filter(Boolean))]) {
      try {
        await attempt(address);
        connected = true;
        host = address;
        failure = null;
        disabledAt = 0;
        flow = { step: 'idle', at: now() };
        if (!saved.seen) save({ seen: true });
        return obs;
      } catch (e) {
        // Ответил и отказал — это точно OBS, другие адреса пробовать незачем.
        if (e.code === AUTH_FAILED || /authentication/i.test(e.message || '')) {
          refusedAt = now();
          failure = { kind: 'password' };
          throw Object.assign(new Error('OBS просит пароль'), { obsState: 'password' });
        }
        if (e.slow) slow = e;
      }
    }
    failure = { kind: slow ? 'unknown' : 'closed' };
    const { state } = view();
    throw Object.assign(new Error(slow ? 'OBS не отвечает' : 'OBS закрыт или в нём выключена связь'), { obsState: state });
  }

  // Второй connect() обрывает первый — все, кто просит связь одновременно, ждут одну попытку.
  function ensure() {
    if (connected && !connecting) return Promise.resolve(obs);
    connecting = connecting || open().finally(() => { connecting = null; });
    return connecting;
  }

  // --- «Подключить OBS» ---
  let flow = { step: 'idle', at: 0 };
  const go = (step) => { flow = { ...flow, step, at: now() }; };

  function currentStep() {
    const age = now() - flow.at;
    if (age > CLOSE_MS + FORGET_MS) return 'idle';
    if (flow.step === 'waiting' && age > WAIT_SCRIPT_MS) return 'silent';
    if (flow.step === 'close' && age > CLOSE_MS) return 'close_timeout';
    if (flow.step === 'opening' && age > OPENING_MS) return 'no_answer';
    if (flow.step === 'working' && age > OPENING_MS) return 'silent';
    return flow.step;
  }

  function start() {
    if (!key) throw Object.assign(new Error('папка panel-data недоступна — перезапусти ярлык «Запустить трансляцию»'), { status: 500 });
    flow = { step: 'waiting', at: now(), pressedAt: now() };
    refusedAt = 0;
  }

  // Доклад launch-obs.ps1. Возвращает код ответа.
  function report(body, givenKey) {
    const digest = (s) => crypto.createHash('sha256').update(String(s || '')).digest();
    if (!key || !crypto.timingSafeEqual(digest(givenKey), digest(key))) return 403;
    const active = flow.step === 'waiting' ? now() - flow.pressedAt < WANTED_MS : ['working', 'close'].includes(flow.step);
    if (!active) return 409;
    switch (body.step) {
      case 'begin': go('working'); return 200;
      case 'close': go('close'); disabledAt = now(); return 200;
      case 'close_timeout': case 'no_obs': case 'bad_config':
        go(body.step);
        log('warn', TEXT[body.step]);
        return 200;
      case 'link': {
        const p = Number(body.port);
        const password = typeof body.password === 'string' && body.password.length <= 256 ? body.password : '';
        if (!Number.isInteger(p) || p < 1 || p > 65535) return 400;
        disabledAt = 0;
        refusedAt = 0;
        // OBS открыт, а порт молчал — значит, дело не в том, что он закрыт (например, безопасный режим OBS).
        save({ password: password || null, port: p, seen: saved.seen && (connected || body.running !== true) });
        go(connected ? 'idle' : 'opening');
        log('info', `включена, OBS ${body.running === true ? 'уже открыт' : 'запускается'}`);
        ensure().catch(() => {});
        return 200;
      }
      default: return 400;
    }
  }

  // state: ready | closed | disabled | password | unknown. sure: false — порт молчит, а связь с
  // этим OBS ещё ни разу не работала: закрыт он или просто не пускает, без кнопки не узнать.
  function view() {
    const step = currentStep();
    const link = { step, text: TEXT[step] || null };
    if (connected) return { state: 'ready', sure: true, link: { step: 'idle', text: null } };
    const kind = failure ? failure.kind : 'closed';
    if (kind === 'closed' && disabledAt && now() - disabledAt < DISABLED_MS) return { state: 'disabled', sure: true, link };
    return { state: kind, sure: kind === 'password' || (kind === 'closed' && saved.seen), link };
  }

  return { ensure, drop, view, start, report, isConnected: () => connected };
}

// Доклад — до авторизации панели: логина у скрипта нет, вместо него ключ.
function mountObsLinkReport(app, link) {
  app.post('/api/obs/link/report', (req, res) => {
    if (req.headers.origin || !req.is('application/json')) return res.status(403).json({ error: 'не со скрипта' });
    const code = link.report(req.body || {}, req.headers['x-bondcast-key']);
    return res.status(code).json({ ok: code === 200 });
  });
}

function mountObsLink(app, link) {
  app.get('/api/obs/link', async (req, res) => {
    await link.ensure().catch(() => {});
    res.json(link.view());
  });
  app.post('/api/obs/link/start', (req, res) => {
    // JSON — потому что без разрешения панели чужой сайт его не отправит (см. own-page.js).
    if (!req.is('application/json')) return res.status(415).json({ error: 'непонятный запрос — обнови страницу панели' });
    try {
      link.start();
      return res.json({ ok: true });
    } catch (e) {
      return res.status(e.status || 500).json({ error: e.message });
    }
  });
}

module.exports = { createObsLink, mountObsLink, mountObsLinkReport };
