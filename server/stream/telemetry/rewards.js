// Награды Twitch (docs/memes.md, «Награды Bondcast»): телефон рассказывает о наградах и заказах и ждёт команд панели.
// Здесь — проверка и чистка рассказа и передача дальше. Подпись запроса к этому времени проверена.
const NONCE_RE = /^[0-9a-f]{32}$/;
const ID_RE = /^[\w-]{1,64}$/;
const COLOR_RE = /^#[0-9a-f]{6}$/i;
const CODE_RE = /^[a-z_]{1,32}$/;
const IMAGE_RE = /^https:\/\/static-cdn\.jtvnw\.net\/[\x21-\x7e]{1,500}$/;
const ACCESS = ['ready', 'login', 'logged_out'];
const ORDER_STATES = ['waiting', 'played', 'failed', 'refunding', 'refunded', 'closed'];
const MAX_REWARDS = 200;
const MAX_ORDERS = 100;
const MAX_RESULTS = 200;
const MAX_TITLE = 200;
const MAX_PROMPT = 500;
const MAX_NAME = 100;
const MAX_NONCES = 20000;
const MAX_WAITING = 10; // соединений на всех — сотня, и нужны они прежде всего данным эфира
const WAIT_MS = 35 * 1000; // панель держит ответ до 25 с

const isCount = (n) => Number.isSafeInteger(n) && n >= 0;
const isText = (s, max) => typeof s === 'string' && s.length <= max;
const isId = (s) => typeof s === 'string' && ID_RE.test(s);
const isFlag = (b) => typeof b === 'boolean';
const isObject = (o) => o !== null && typeof o === 'object' && !Array.isArray(o);

// Всюду ниже undefined — непонятно.
function parseReward(r) {
  const fits = isObject(r) && isId(r.id) && isText(r.title, MAX_TITLE) && isText(r.prompt, MAX_PROMPT) && typeof r.color === 'string' && COLOR_RE.test(r.color)
    && [r.enabled, r.managed, r.input, r.paused].every(isFlag) && [r.cost, r.cooldownSec, r.maxPerStream, r.maxPerUser].every(isCount);
  if (!fits) return undefined;
  const { id, title, cost, enabled, managed, prompt, color, input, paused, cooldownSec, maxPerStream, maxPerUser } = r;
  // Картинку панель потом скачает сама: чужой адрес увёл бы её куда угодно.
  const image = typeof r.image === 'string' && IMAGE_RE.test(r.image) ? r.image : null;
  return { id, title, cost, enabled, managed, prompt, color, input, paused, cooldownSec, maxPerStream, maxPerUser, image };
}

function parseOrder(o) {
  const fits = isObject(o) && isId(o.id) && isId(o.rewardId) && isText(o.title, MAX_TITLE) && isText(o.user, MAX_NAME) && isCount(o.cost) && isCount(o.at)
    && ORDER_STATES.includes(o.state) && isFlag(o.auto) && isFlag(o.managed);
  if (!fits) return undefined;
  const { id, rewardId, title, user, cost, at, state, auto, managed } = o;
  return { id, rewardId, title, user, cost, at, state, auto, managed };
}

function parseResult(r) {
  if (!isObject(r) || typeof r.id !== 'string' || !NONCE_RE.test(r.id) || !isFlag(r.ok)) return undefined;
  if (!r.ok) return typeof r.code === 'string' && CODE_RE.test(r.code) ? { id: r.id, ok: false, code: r.code } : undefined;
  const reward = r.reward === null || r.reward === undefined ? null : parseReward(r.reward);
  return reward === undefined ? undefined : { id: r.id, ok: true, reward };
}

function parseAll(raw, max, parse) {
  if (!Array.isArray(raw) || raw.length > max) return undefined;
  const list = raw.map(parse);
  return list.includes(undefined) || new Set(list.map((x) => x.id)).size !== list.length ? undefined : list;
}

function parseChannel(raw) {
  if (raw === null) return null;
  return isObject(raw) && isId(raw.id) && isText(raw.login, MAX_NAME) ? { id: raw.id, login: raw.login } : undefined;
}

// { nonce, told } или null.
function parseTold(body) {
  let raw;
  try {
    raw = JSON.parse(body.toString('utf8'));
  } catch (e) {
    return null;
  }
  if (!isObject(raw) || typeof raw.nonce !== 'string' || !NONCE_RE.test(raw.nonce)) return null;
  const told = {
    device: typeof raw.device === 'string' && NONCE_RE.test(raw.device) ? raw.device : undefined,
    air: isFlag(raw.air) ? raw.air : undefined,
    access: ACCESS.includes(raw.access) ? raw.access : undefined,
    channel: parseChannel(raw.channel),
    rewards: raw.rewards === null ? null : parseAll(raw.rewards, MAX_REWARDS, parseReward),
    orders: parseAll(raw.orders, MAX_ORDERS, parseOrder),
    results: parseAll(raw.results, MAX_RESULTS, parseResult),
  };
  return Object.values(told).includes(undefined) ? null : { nonce: raw.nonce, told };
}

// ask(рассказ, signal) — ответ панели или null.
function createRewards({ ask, maxNonces = MAX_NONCES, maxWaiting = MAX_WAITING }) {
  const nonces = new Set();
  const waiting = new Map(); // телефон -> как снять его ожидание

  function isRepeated(nonce) {
    if (nonces.has(nonce)) return true;
    nonces.add(nonce);
    if (nonces.size > maxNonces) nonces.delete(nonces.values().next().value);
    return false;
  }

  // { nonce, body } или { status }.
  async function poll(body, res) {
    const seen = parseTold(body);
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

module.exports = { createRewards, WAIT_MS };
