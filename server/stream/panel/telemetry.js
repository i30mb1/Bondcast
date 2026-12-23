// Данные об эфире со стороны панели. Контейнер telemetry доступа к Docker не имеет (он
// открыт в интернет), поэтому всё, что видит сервер, — приём SRT, живые потоки, события
// srtla_rec — раз в секунду отдаёт ему панель. Обратно она проксирует браузеру чтение.
// Формат — docs/telemetry.md.
const crypto = require('crypto');
const dns = require('dns');
const http = require('http');
const { pipeline } = require('stream');

const TICK_MS = 1000;
const TIMEOUT_MS = 3000;
// Контейнера нет или он лежит — не дёргаем его каждую секунду.
const RETRY_MS = 10 * 1000;
// Статистика SRT пришла раньше, чем панель узнала, чей это издатель.
const SRT_WAIT_MS = 15 * 1000;
const LOOKUP_MS = 800;
const MAX_PENDING_EVENTS = 200;
const MAX_EVENTS_PER_MINUTE = 60;
const MAX_NAMES = 200;

// Имя остановленного контейнера Docker ищет пять секунд. Обычный поиск при этом занимает
// один из четырёх общих потоков Node, и панель встала бы вместе с ним — вплоть до опроса
// SRS. Свой резолвер ждёт меньше секунды и потоков не занимает.
const resolver = new dns.Resolver({ timeout: LOOKUP_MS, tries: 1 });
function lookup(host, options, done) {
  resolver.resolve4(host, (err, list) => {
    if (err) done(err);
    else if (options.all) done(null, list.map((address) => ({ address, family: 4 })));
    else done(null, list[0], 4);
  });
}

const streamHash = (name) => crypto.createHash('sha256').update(String(name), 'utf8').digest('hex').slice(0, 8);

// Адрес телефона в данные не берём — хватает порта, чтобы отличить одну сеть от другой.
const SRTLA_LINK = /\[[^\]\s]+:(\d{1,5})\] \[Group: [^\]]*\] (.+?)\s*$/;
const SRTLA_GROUP = /\] \[Group: [^\]]*\] (.+?)\s*$/;
const LINK_EVENTS = [
  [/^Connection registration$/, 'srtla_reg'],
  [/^Connection removed \(timed out\)/, 'srtla_timeout'],
  [/^Connection registration failed/, 'srtla_fail'],
  [/^Connection is recovering/, 'srtla_weak'],
  [/^Connection recovery completed/, 'srtla_ok'],
];
const GROUP_EVENTS = [
  [/^Group removed \(no connections\)/, 'srtla_gone'],
  [/^SRT socket send buffer full/, 'srtla_full'],
];

function parseSrtlaLine(line) {
  const link = SRTLA_LINK.exec(line);
  if (link) {
    const found = LINK_EVENTS.find(([re]) => re.test(link[2]));
    return found ? { e: found[1], p: Number(link[1]) } : null;
  }
  const group = SRTLA_GROUP.exec(line);
  const found = group && GROUP_EVENTS.find(([re]) => re.test(group[1]));
  return found ? { e: found[1] } : null;
}

function createTelemetry({ baseUrl, fetchStreams, log = () => {}, now = Date.now, tickMs = TICK_MS }) {
  const base = new URL(baseUrl);
  const target = { host: base.hostname, port: base.port, ...(base.hostname === 'localhost' ? {} : { lookup }) };
  let live = []; // последний известный список эфиров
  let pendingEvents = [];
  let eventMinute = 0;
  let eventCount = 0;
  let pendingSrt = new Map(); // издатель -> { at, recv, loss, ret, drop }
  const bytes = new Map(); // поток -> { at, recvBytes } для скорости за секунду
  const names = new Map(); // отпечаток -> имя, что видели с запуска панели
  let online = null;
  let downUntil = 0;
  let sending = false;

  function setOnline(value) {
    downUntil = value ? 0 : now() + RETRY_MS;
    if (value === online) return;
    // Первый ответ — не новость, а вот пропажу и возвращение в логе надо видеть.
    if (online !== null || !value) log(value ? 'info' : 'warn', value ? 'данные об эфире: сервис снова отвечает' : 'данные об эфире: сервис не отвечает — без него телефон дома не узнает сервер, эфир может не начаться');
    online = value;
  }

  function call(method, path, body, timeout = TIMEOUT_MS) {
    return new Promise((resolve, reject) => {
      const payload = body === undefined ? null : JSON.stringify(body);
      const req = http.request({
        ...target,
        method,
        path,
        timeout,
        headers: payload ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } : {},
      }, (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('error', reject);
        res.on('end', () => {
          try {
            resolve({ status: res.statusCode, data: JSON.parse(Buffer.concat(chunks).toString('utf8')) });
          } catch (e) {
            reject(e);
          }
        });
      });
      req.on('timeout', () => req.destroy(new Error('сервис данных не ответил')));
      req.on('error', reject);
      req.end(payload);
    });
  }

  // --- Что видит сервер ------------------------------------------------------------

  function noteStreams(streams) {
    live = streams;
    for (const s of streams) {
      const hash = streamHash(s.name);
      names.delete(hash); // свежие — в конец: при переполнении забываем самых давних
      names.set(hash, s.name);
    }
    while (names.size > MAX_NAMES) names.delete(names.keys().next().value);
  }

  // Строка «Transport Stats» из лога SRS, уже разобранная srt-health.js: числа за 10 с.
  function noteSrt(stats) {
    pendingSrt.set(stats.cid, { at: now(), recv: stats.recv, loss: stats.loss, ret: stats.retrans, drop: stats.drop });
  }

  function noteSrtlaLine(line) {
    const event = parseSrtlaLine(line);
    if (!event) return;
    // Порт бондинга открыт всем: чужие регистрации не должны заполнить диск.
    const minute = Math.floor(now() / 60000);
    if (minute !== eventMinute) [eventMinute, eventCount] = [minute, 0];
    if (pendingEvents.length < MAX_PENDING_EVENTS && eventCount++ < MAX_EVENTS_PER_MINUTE) pendingEvents.push({ k: 'e', t: now(), ...event });
  }

  // Скорость за секунду: recv_bytes у SRS накопленный, а его kbps — среднее за 30 с.
  function speed(s, t) {
    const before = bytes.get(s.name);
    if (s.recvBytes == null) return null;
    // SRS обновляет счётчик не каждую секунду — считаем от прошлого изменения, чтобы
    // вместо «ноль, вдвое больше, ноль» на графике была настоящая скорость.
    if (before && before.recvBytes === s.recvBytes && t - before.at < 5000) return before.kb;
    const kb = before && s.recvBytes >= before.recvBytes ? Math.round(((s.recvBytes - before.recvBytes) * 8) / (t - before.at)) : null;
    bytes.set(s.name, { at: t, recvBytes: s.recvBytes, kb });
    return kb;
  }

  function buildRows(streams, t) {
    const rows = pendingEvents;
    pendingEvents = [];
    if (streams.length) {
      rows.push({
        k: 'srv',
        t,
        live: streams.map((s) => {
          const row = { s: streamHash(s.name), kb: speed(s, t) };
          const srt = s.cid && pendingSrt.get(s.cid);
          if (srt) {
            pendingSrt.delete(s.cid);
            row.srt = { recv: srt.recv, loss: srt.loss, ret: srt.ret, drop: srt.drop };
          }
          return row;
        }),
      });
    }
    for (const [cid, srt] of pendingSrt) if (t - srt.at > SRT_WAIT_MS) pendingSrt.delete(cid);
    for (const name of bytes.keys()) if (!streams.some((s) => s.name === name)) bytes.delete(name);
    return rows;
  }

  async function tick() {
    // Никого в эфире — не опрашиваем ничего; разбудит noteStreams() из общего опроса панели.
    if (sending || now() < downUntil || (!live.length && !pendingEvents.length)) return;
    sending = true;
    try {
      if (live.length) {
        try {
          noteStreams(await fetchStreams());
        } catch (e) {
          live = [];
        }
      }
      const rows = buildRows(live, now());
      if (rows.length) await call('POST', '/server', { rows });
      setOnline(true);
    } catch (e) {
      setOnline(false);
    } finally {
      sending = false;
    }
  }

  const timer = setInterval(tick, tickMs);
  timer.unref();

  // --- Пароль для QR-кода ------------------------------------------------------------

  // null — сервиса нет: QR остаётся прежним, подключение от этого не страдает.
  async function getPassword() {
    if (now() < downUntil) return null; // только что проверяли — страницу подключения не держим
    try {
      const { data } = await call('GET', '/password', undefined, 1500);
      setOnline(true);
      return typeof data.password === 'string' && data.password ? data.password : null;
    } catch (e) {
      setOnline(false);
      return null;
    }
  }

  // --- Для карточки «Сейчас» (phone-feed.js) ---------------------------------------------

  // Список эфиров или null, если сервис молчит.
  async function overview() {
    if (now() < downUntil) return null;
    try {
      const { data } = await call('GET', '/overview', undefined, 5000);
      setOnline(true);
      return Array.isArray(data.sessions) ? data.sessions : null;
    } catch (e) {
      setOnline(false);
      return null;
    }
  }

  // Живой поток одного эфира с места from. Возвращает функцию «хватит»; onEnd — поток кончился сам.
  function follow(id, from, onPart, onEnd) {
    let done = false;
    let buffer = '';
    const finish = () => {
      if (done) return;
      done = true;
      onEnd();
    };
    const req = http.request({ ...target, method: 'GET', path: `/sessions/${encodeURIComponent(id)}/live?from=${encodeURIComponent(from)}` }, (res) => {
      res.setEncoding('utf8');
      res.on('data', (chunk) => {
        buffer += chunk;
        const events = buffer.split('\n\n');
        buffer = events.pop();
        for (const event of events) {
          const line = event.split('\n').find((l) => l.startsWith('data: '));
          if (!line || done) continue;
          try {
            onPart(JSON.parse(line.slice(6)));
          } catch (e) {
            // битая порция — придёт следующая
          }
        }
      });
      res.on('error', finish);
      res.on('close', finish);
    });
    req.on('error', finish);
    req.end();
    return () => {
      done = true;
      req.destroy();
    };
  }

  // --- Маршруты панели -----------------------------------------------------------------

  // Ответ сервиса как есть, потоком: там и SSE, и гигабайтное видео.
  function pipeThrough(req, res, path, extraHeaders = {}) {
    const headers = {};
    if (req.headers['last-event-id']) headers['Last-Event-ID'] = req.headers['last-event-id'];
    const up = http.request({ ...target, method: 'GET', path, headers }, (answer) => {
      const type = { 'Content-Type': answer.headers['content-type'] || 'application/octet-stream', 'Cache-Control': 'no-store' };
      if (answer.headers['content-length']) type['Content-Length'] = answer.headers['content-length'];
      res.writeHead(answer.statusCode, answer.statusCode === 200 ? { ...type, ...extraHeaders } : type);
      res.flushHeaders();
      pipeline(answer, res, () => {}); // обрыв с любой стороны закрывает обе
    });
    up.on('error', () => {
      if (res.headersSent) res.destroy();
      else res.status(502).json({ error: 'сервис данных не отвечает' });
    });
    res.on('close', () => up.destroy());
    up.end();
  }

  const seg = encodeURIComponent;
  const attachment = (name) => ({ 'Content-Disposition': `attachment; filename="${name}"` });
  const FILE_RE = /^[A-Za-z0-9_.-]{1,100}$/;

  function routes(app) {
    const relay = (method, path, body) => async (req, res) => {
      try {
        const answer = await call(method, path(req), body ? body(req) : undefined, 15000);
        res.status(answer.status).json(answer.data);
      } catch (e) {
        res.status(502).json({ error: 'сервис данных не отвечает' });
      }
    };

    app.get('/api/telemetry', async (req, res) => {
      try {
        const { data } = await call('GET', '/overview', undefined, 5000);
        setOnline(true);
        const named = (item) => ({ ...item, name: names.get(item.stream) || null });
        res.json({ online: true, ...data, sessions: data.sessions.map(named), videos: data.videos.map(named) });
      } catch (e) {
        setOnline(false);
        res.json({ online: false, sessions: [], videos: [] });
      }
    });
    app.get('/api/telemetry/password', async (req, res) => {
      const password = await getPassword();
      res.set('Cache-Control', 'no-store');
      if (password) res.json({ password });
      else res.status(502).json({ error: 'сервис данных не отвечает' });
    });
    app.post('/api/telemetry/record', relay('POST', () => '/record', (req) => ({ on: req.body && req.body.on })));

    const session = (req) => `/sessions/${seg(req.params.id)}`;
    app.get('/api/telemetry/sessions/:id', (req, res) => pipeThrough(req, res, session(req)));
    app.delete('/api/telemetry/sessions/:id', relay('DELETE', session));
    app.get('/api/telemetry/sessions/:id/live', (req, res) => pipeThrough(req, res, `${session(req)}/live?from=${seg(String(req.query.from || ''))}`));
    for (const [what, suffix] of [['raw', 'phone'], ['server', 'server']]) {
      app.get(`/api/telemetry/sessions/:id/${what}`, (req, res) => {
        if (!FILE_RE.test(req.params.id)) return res.status(404).json({ error: 'такого эфира нет' });
        return pipeThrough(req, res, `${session(req)}/${what}`, attachment(`bondcast-${req.params.id}-${suffix}.jsonl`));
      });
    }

    const video = (req) => `/videos/${seg(req.params.file)}`;
    app.get('/api/telemetry/videos/:file', (req, res) => {
      if (!FILE_RE.test(req.params.file)) return res.status(404).json({ error: 'файла нет' });
      return pipeThrough(req, res, video(req), attachment(req.params.file));
    });
    app.delete('/api/telemetry/videos/:file', relay('DELETE', video));
  }

  return { noteStreams, noteSrt, noteSrtlaLine, tick, getPassword, overview, follow, routes, close: () => clearInterval(timer) };
}

module.exports = { createTelemetry, parseSrtlaLine, streamHash };
