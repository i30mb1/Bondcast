// Поля награды по правилам Twitch и слова, которыми отвечаем человеку.
const MAX_REWARDS = 50;
const MAX_TITLE = 45;
const MAX_PROMPT = 200;
const MAX_NUMBER = 2 ** 31 - 1; // больше не помнит телефон
const MAX_COOLDOWN = 7 * 24 * 60 * 60;
const COLOR_RE = /^#[0-9a-f]{6}$/i;
const NO_PHONE = 'Войдите в Twitch здесь или откройте Bondcast на телефоне';

// Коды отказа телефона — docs/memes.md, «Команды».
const REFUSALS = {
  login: 'Войдите в Twitch заново',
  no_points: 'Баллов канала пока нет: Twitch даёт их компаньонам и партнёрам',
  not_ours: 'Эту награду создали не в Bondcast — поменять её можно только на сайте Twitch',
  gone: 'На Twitch этого уже нет — обновите страницу',
  title_taken: 'Награда с таким названием уже есть',
  no_room: 'На Twitch уже 50 наград — удалите ненужную',
  rejected: 'Twitch не пропустил название или описание — поменяйте текст',
  closed: 'Заказ уже закрыт, вернуть баллы нельзя',
  twitch: 'Twitch не отвечает — попробуйте ещё раз',
  bad: 'Twitch не принял такие настройки награды',
};
const refusal = (code) => (Object.hasOwn(REFUSALS, code) ? REFUSALS[code] : REFUSALS.twitch);

const problem = (message, status = 400) => Object.assign(new Error(message), { status });

const isNumber = (from, to) => (n) => Number.isSafeInteger(n) && n >= from && n <= to;
const length = (s) => [...s].length; // эмодзи — один знак, а не два
const isFlag = (b) => typeof b === 'boolean';
const FIELDS = {
  title: [(s) => typeof s === 'string' && s.trim() !== '' && length(s.trim()) <= MAX_TITLE, `Название — от 1 до ${MAX_TITLE} знаков`],
  cost: [isNumber(1, MAX_NUMBER), 'Цена — целое число от 1'],
  prompt: [(s) => typeof s === 'string' && length(s) <= MAX_PROMPT, `Описание — не длиннее ${MAX_PROMPT} знаков`],
  color: [(s) => typeof s === 'string' && COLOR_RE.test(s), 'Такого цвета нет'],
  enabled: [isFlag, 'Непонятно, включать ли награду'],
  input: [isFlag, 'Непонятно, нужен ли текст от зрителя'],
  cooldownSec: [isNumber(0, MAX_COOLDOWN), 'Пауза между заказами — не больше недели'],
  maxPerStream: [isNumber(0, MAX_NUMBER), 'Непонятно, сколько раз за эфир'],
  maxPerUser: [isNumber(0, MAX_NUMBER), 'Непонятно, сколько раз одному зрителю'],
};

// Только известные поля, которые есть в raw.
function readFields(raw) {
  const fields = {};
  for (const [name, [fits, why]] of Object.entries(FIELDS)) {
    if (raw[name] === undefined) continue;
    if (!fits(raw[name])) throw problem(why);
    fields[name] = name === 'title' ? raw[name].trim() : raw[name];
  }
  return fields;
}

const sameTitle = (a, b) => a.trim().toLowerCase() === b.trim().toLowerCase();

module.exports = { MAX_REWARDS, NO_PHONE, FIELDS, readFields, refusal, problem, sameTitle };
