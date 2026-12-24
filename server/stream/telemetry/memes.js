// Мемы за баллы (docs/memes.md): телефон спрашивает список и забирает файлы. Лежат они у панели, а телефон знает только
// этот сервер, поэтому здесь — проверка просьбы и передача дальше. Подпись запроса к этому времени проверена.
const crypto = require('crypto');
const http = require('http');
const { pipeline } = require('stream');

const NONCE_RE = /^[0-9a-f]{32}$/;
const SHA_RE = /^[0-9a-f]{64}$/;
const ID_RE = /^[\w-]{1,64}$/;
const MAX_LIST = 64 * 1024;
const MAX_FILE_ASK = 1024;
const MAX_REWARDS = 200;
const MAX_TITLE = 200;
const MAX_NONCES = 20000;
const MAX_AT_ONCE = 2;
const PANEL_MS = 9000;
const IDLE_MS = 15 * 1000; // телефон пропал из сети без прощания — место освобождаем, иначе он сам к себе не пробьётся

function parse(body, limit) {
  if (body.length > limit) return null;
  try {
    const raw = JSON.parse(body.toString('utf8'));
    return raw && typeof raw === 'object' && typeof raw.nonce === 'string' && NONCE_RE.test(raw.nonce) ? raw : null;
  } catch (e) {
    return null;
  }
}

const isCount = (n) => Number.isSafeInteger(n) && n >= 0;

// undefined — непонятно, null — телефон списка не знает.
function parseRewards(raw) {
  if (raw === null) return null;
  if (!Array.isArray(raw) || raw.length > MAX_REWARDS) return undefined;
  const fits = (r) => r && typeof r === 'object' && typeof r.id === 'string' && ID_RE.test(r.id) && typeof r.title === 'string' && r.title.length <= MAX_TITLE
    && isCount(r.cost) && typeof r.enabled === 'boolean';
  if (!raw.every(fits) || new Set(raw.map((r) => r.id)).size !== raw.length) return undefined;
  return raw.map(({ id, title, cost, enabled }) => ({ id, title, cost, enabled }));
}

const panelKey = (password, label = 'v1-panel-memes') => crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(label).digest('hex');

// Просьба соседнему контейнеру: ответ потоком или null, если он молчит.
// null — не ответили; почему, узнаёт failed(ошибка).
function openJson(url, ask, { headers, failed = () => {}, ...options } = {}) {
  return new Promise((resolve) => {
    const text = JSON.stringify(ask);
    const req = http.request(url, {
      method: 'POST',
      ...options,
      headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text), ...headers },
    }, resolve);
    req.on('timeout', () => req.destroy());
    req.on('error', (e) => { failed(e); resolve(null); });
    req.end(text);
  });
}

const openPanel = (url, password, ask, { label, idleMs = PANEL_MS, signal } = {}) => openJson(url, ask, {
  timeout: idleMs, signal, headers: { 'X-Bondcast-Key': panelKey(password, label) },
});

async function askPanel(url, password, ask, options) {
  const res = await openPanel(url, password, ask, options);
  if (!res) return null;
  try {
    const chunks = [];
    for await (const chunk of res) chunks.push(chunk);
    return res.statusCode === 200 ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : null;
  } catch (e) {
    return null;
  }
}

// Память на просьбы: подсмотренную в сети второй раз не выполняем.
function createRepeats(max = MAX_NONCES) {
  const nonces = new Set();
  return (nonce) => {
    if (nonces.has(nonce)) return true;
    nonces.add(nonce);
    if (nonces.size > max) nonces.delete(nonces.values().next().value);
    return false;
  };
}

// askList(просьба) — ответ панели или null; openFile(просьба) — её ответ потоком или null.
function createMemes({ askList, openFile, idleMs = IDLE_MS, maxNonces = MAX_NONCES }) {
  const isRepeated = createRepeats(maxNonces);
  let active = 0;

  // { nonce, body } или { status }.
  async function list(body) {
    const raw = parse(body, MAX_LIST);
    const rewards = raw ? parseRewards(raw.rewards) : undefined;
    if (rewards === undefined || !isCount(raw.have)) return { status: 400 };
    if (isRepeated(raw.nonce)) return { status: 409 };
    const seen = await askList({ rewards, have: raw.have });
    return { nonce: raw.nonce, body: JSON.stringify(seen || { state: 'panel' }) };
  }

  // Код отказа или null — файл ушёл (или уходит) в res сам.
  async function file(body, offset, res) {
    const raw = parse(body, MAX_FILE_ASK);
    if (!raw || typeof raw.sha256 !== 'string' || !SHA_RE.test(raw.sha256)) return 400;
    if (isRepeated(raw.nonce)) return 409;
    if (active >= MAX_AT_ONCE) return 429;
    active += 1;
    try {
      const from = await openFile({ sha256: raw.sha256, offset });
      if (!from) return 503;
      if (from.statusCode !== 200 || res.destroyed) {
        from.destroy();
        return [410, 416].includes(from.statusCode) ? from.statusCode : 503;
      }
      res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Content-Length': from.headers['content-length'], 'Cache-Control': 'no-store' });
      from.setTimeout(0); // дальше ждём телефон, а он бывает медленным
      res.setTimeout(idleMs, () => res.destroy());
      await new Promise((resolve) => { pipeline(from, res, resolve); });
      return null;
    } finally {
      active -= 1;
    }
  }

  return { list, file };
}

module.exports = { createMemes, askPanel, openPanel, openJson, parse, createRepeats, panelKey };
