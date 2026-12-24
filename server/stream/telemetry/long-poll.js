// Долгий опрос панели телефоном: рассказал о себе и ждёт команд. Общее для наград (rewards.js) и донатов (donations.js):
// повторы, одно ожидание на телефон, прощание с тем, кто отвалился. Подпись запроса к этому времени проверена.
const { createRepeats } = require('./memes');

const NONCE_RE = /^[0-9a-f]{32}$/;
const CODE_RE = /^[a-z_]{1,32}$/;
const MAX_WAITING = 10; // соединений на всех — сотня, и нужны они прежде всего данным эфира
const WAIT_MS = 35 * 1000; // панель держит ответ до 25 с

const isCount = (n) => Number.isSafeInteger(n) && n >= 0;
const isText = (s, max) => typeof s === 'string' && s.length <= max;
const isFlag = (b) => typeof b === 'boolean';
const isObject = (o) => o !== null && typeof o === 'object' && !Array.isArray(o);
const isHex = (s) => typeof s === 'string' && NONCE_RE.test(s);

// Всюду ниже undefined — непонятно.
function parseAll(raw, max, parse) {
  if (!Array.isArray(raw) || raw.length > max) return undefined;
  const list = raw.map(parse);
  return list.includes(undefined) || new Set(list.map((x) => x.id)).size !== list.length ? undefined : list;
}

// more(результат) — что ещё в удачном ответе на команду.
const parseResult = (more = () => ({})) => (r) => {
  if (!isObject(r) || !isHex(r.id) || !isFlag(r.ok)) return undefined;
  if (!r.ok) return typeof r.code === 'string' && CODE_RE.test(r.code) ? { id: r.id, ok: false, code: r.code } : undefined;
  const extra = more(r);
  return extra && { id: r.id, ok: true, ...extra };
};

// parseTold(просьба) — рассказ из известных полей, undefined в любом — отказ. ask(рассказ, signal) — ответ панели или null.
function createLongPoll({ parseTold, ask, maxNonces, maxWaiting = MAX_WAITING }) {
  const isRepeated = createRepeats(maxNonces);
  const waiting = new Map(); // телефон -> как снять его ожидание

  // { nonce, told } или null.
  function parse(body) {
    let raw;
    try {
      raw = JSON.parse(body.toString('utf8'));
    } catch (e) {
      return null;
    }
    if (!isObject(raw) || !isHex(raw.nonce)) return null;
    const told = { device: isHex(raw.device) ? raw.device : undefined, air: isFlag(raw.air) ? raw.air : undefined, ...parseTold(raw) };
    return Object.values(told).includes(undefined) ? null : { nonce: raw.nonce, told };
  }

  // { nonce, body } или { status }.
  async function poll(body, res) {
    const seen = parse(body);
    if (!seen) return { status: 400 };
    if (isRepeated(seen.nonce)) return { status: 409 };
    const { device } = seen.told;
    const stop = new AbortController();
    if (waiting.has(device)) waiting.get(device).abort();
    else if (waiting.size >= maxWaiting) waiting.values().next().value.abort();
    waiting.set(device, stop);
    const gone = () => stop.abort();
    res.on('close', gone); // телефон отвалился — панели ждать за него незачем
    try {
      const answer = await ask(seen.told, stop.signal);
      return stop.signal.aborted ? { status: 409 } : { nonce: seen.nonce, body: JSON.stringify(answer || { state: 'panel' }) };
    } finally {
      res.off('close', gone);
      if (waiting.get(device) === stop) waiting.delete(device);
    }
  }

  return { poll };
}

module.exports = { createLongPoll, parseAll, parseResult, isCount, isText, isFlag, isObject, isHex, WAIT_MS };
