// Награды Twitch (docs/memes.md, «Награды Bondcast»): телефон рассказывает о наградах и заказах и ждёт команд панели.
// Здесь — проверка и чистка рассказа, остальное — в long-poll.js.
const { createLongPoll, parseAll, parseResult, isCount, isText, isFlag, isObject } = require('./long-poll');

const ID_RE = /^[\w-]{1,64}$/;
const COLOR_RE = /^#[0-9a-f]{6}$/i;
const IMAGE_RE = /^https:\/\/static-cdn\.jtvnw\.net\/[\x21-\x7e]{1,500}$/;
const ACCESS = ['ready', 'login', 'logged_out'];
const ORDER_STATES = ['waiting', 'played', 'failed', 'refunding', 'refunded', 'closed'];
const MAX_REWARDS = 200;
const MAX_ORDERS = 100;
const MAX_RESULTS = 200;
const MAX_TITLE = 200;
const MAX_PROMPT = 500;
const MAX_NAME = 100;
const MIN_SIZE = 0.1; // MemePlace.MIN_SIZE на телефоне

const isId = (s) => typeof s === 'string' && ID_RE.test(s);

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

function parseMade({ reward }) {
  const made = reward === null || reward === undefined ? null : parseReward(reward);
  return made === undefined ? undefined : { reward: made };
}

function parseChannel(raw) {
  if (raw === null) return null;
  return isObject(raw) && isId(raw.id) && isText(raw.login, MAX_NAME) ? { id: raw.id, login: raw.login } : undefined;
}

// Общее место мемов в кадре. Прежние версии приложения его не присылают.
function parsePlace(raw) {
  if (raw === undefined || raw === null) return null;
  const isWithin = (n, min) => typeof n === 'number' && n >= min && n <= 1;
  return isObject(raw) && isWithin(raw.x, 0) && isWithin(raw.y, 0) && isWithin(raw.size, MIN_SIZE) ? { x: raw.x, y: raw.y, size: raw.size } : undefined;
}

const parseTold = (raw) => ({
  access: ACCESS.includes(raw.access) ? raw.access : undefined,
  channel: parseChannel(raw.channel),
  place: parsePlace(raw.place),
  rewards: raw.rewards === null ? null : parseAll(raw.rewards, MAX_REWARDS, parseReward),
  orders: parseAll(raw.orders, MAX_ORDERS, parseOrder),
  results: parseAll(raw.results, MAX_RESULTS, parseResult(parseMade)),
});

const createRewards = (options) => createLongPoll({ parseTold, ...options });

module.exports = { createRewards };
