// Пульт OBS с телефона (docs/telemetry.md, «Пульт OBS»). Телефон знает только этот сервер, а с OBS говорит панель:
// у неё уже есть связь и пароль. Поэтому на телефоне вводить нечего, и с улицы лишний порт открывать не надо.
//
// Подпись запроса к этому времени проверена. Здесь — чтобы подсмотренную в сети команду нельзя было повторить: «Стоп эфир»
// действует один раз. Билет для следующей команды даёт каждый ответ, часы телефона при этом не важны.
const crypto = require('crypto');
const http = require('http');

const NONCE_RE = /^[0-9a-f]{32}$/;
const TICKET_RE = /^(\d{1,15})\.([0-9a-f]{16})\.([0-9a-f]{64})$/;
const TICKET_MS = 60 * 1000;
const PANEL_MS = 9000; // панель ждёт сам OBS до 8 с (panel/obs-remote.js)
const MAX_NAME = 200;
const MAX_NONCES = 20000; // часов шесть открытого пульта

// Всё, что можно попросить. Остальной OBS — фильтры, источники, настройки — с телефона недоступен.
const ACTIONS = { look: null, scene: 'string', stream: 'boolean', record: 'boolean' };

function parseCommand(body) {
  let raw;
  try {
    raw = JSON.parse(body.toString('utf8'));
  } catch (e) {
    return null;
  }
  if (!raw || typeof raw !== 'object' || !NONCE_RE.test(raw.nonce || '') || !Object.hasOwn(ACTIONS, raw.do)) return null;
  const type = ACTIONS[raw.do];
  if (!type) return { nonce: raw.nonce, action: { do: raw.do } };
  if (typeof raw.to !== type || (type === 'string' && (!raw.to || raw.to.length > MAX_NAME))) return null;
  return { nonce: raw.nonce, ticket: String(raw.ticket || ''), action: { do: raw.do, to: raw.to } };
}

// Ключ свой у каждого запуска: после перезапуска список использованных пуст, но и прежние билеты уже не годятся.
function createTickets({ now, key = crypto.randomBytes(32) }) {
  const used = new Map(); // билет -> когда истечёт
  const seal = (at, salt) => crypto.createHmac('sha256', key).update(`${at}.${salt}`).digest('hex');
  return {
    give() {
      const at = now();
      const salt = crypto.randomBytes(8).toString('hex');
      return `${at}.${salt}.${seal(at, salt)}`;
    },
    take(ticket) {
      const m = TICKET_RE.exec(ticket);
      if (!m || !crypto.timingSafeEqual(Buffer.from(seal(m[1], m[2]), 'hex'), Buffer.from(m[3], 'hex'))) return false;
      const t = now();
      for (const [old, until] of used) if (until < t) used.delete(old);
      if (t - Number(m[1]) > TICKET_MS || used.has(ticket)) return false;
      used.set(ticket, Number(m[1]) + TICKET_MS);
      return true;
    },
  };
}

// Панель не пускает кого попало: её адрес виден всей домашней сети. Пароль данных знают только панель и этот сервис.
const panelKey = (password) => crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update('v1-panel-obs').digest('hex');

function askPanel(url, password, action) {
  return new Promise((resolve) => {
    const text = JSON.stringify(action);
    const req = http.request(url, {
      method: 'POST',
      timeout: PANEL_MS,
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text), 'X-Bondcast-Key': panelKey(password) },
    }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('error', () => resolve(null));
      res.on('end', () => {
        try {
          resolve(res.statusCode === 200 ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : null);
        } catch (e) {
          resolve(null);
        }
      });
    });
    req.on('timeout', () => req.destroy());
    req.on('error', () => resolve(null));
    req.end(text);
  });
}

// Возвращает { nonce, body }, { repeated: true } — такая просьба уже была, или null — просьба непонятная.
function createObsRemote({ ask, now = Date.now, maxNonces = MAX_NONCES }) {
  const tickets = createTickets({ now });
  // Иначе один подсмотренный «что в OBS?» можно было бы повторять без конца: узнавать сцены и дёргать OBS посреди эфира.
  const nonces = new Set();
  function isRepeated(nonce) {
    if (nonces.has(nonce)) return true;
    nonces.add(nonce);
    if (nonces.size > maxNonces) nonces.delete(nonces.values().next().value);
    return false;
  }
  return async function answer(body) {
    const command = parseCommand(body);
    if (!command) return null;
    if (isRepeated(command.nonce)) return { repeated: true };
    // Билет старый (экран долго лежал в кармане) — не выполняем, но отвечаем, как дела, и даём новый.
    const stale = command.action.do !== 'look' && !tickets.take(command.ticket);
    const seen = await ask(stale ? { do: 'look' } : command.action);
    return { nonce: command.nonce, body: JSON.stringify({ ...(seen || { state: 'panel' }), ...(stale ? { stale: true } : {}), ticket: tickets.give() }) };
  };
}

module.exports = { createObsRemote, askPanel, panelKey };
