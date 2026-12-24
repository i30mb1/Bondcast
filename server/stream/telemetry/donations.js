// Донаты (docs/donations.md, «Панель»): телефон рассказывает, какие донаты пришли и как они сыграли, и ждёт команд панели.
// Имён и сообщений нет ни в журнале, ни на диске.
const { createLongPoll, parseAll, parseResult, isCount, isText, isFlag, isObject, isHex } = require('./long-poll');

const LOGINS = ['live', 'connecting', 'login', 'logged_out'];
const STATES = ['waiting', 'playing', 'shown', 'heard', 'not_shown'];
const MAX_DONATIONS = 100;
const MAX_RESULTS = 50;
const MAX_NAME = 100;
const MAX_AMOUNT = 60;
const MAX_TEXT = 400;

function parseDonation(d) {
  const fits = isObject(d) && isCount(d.id) && isText(d.name, MAX_NAME) && isText(d.amount, MAX_AMOUNT) && isText(d.text, MAX_TEXT)
    && isFlag(d.isVoice) && isCount(d.at) && STATES.includes(d.state);
  if (!fits) return undefined;
  const { id, name, amount, text, isVoice, at, state } = d;
  return { id, name, amount, text, isVoice, at, state };
}

// null — у панели, по мнению телефона, этот снимок уже есть.
function parseSnapshot(raw) {
  if (raw === null) return null;
  const donations = isObject(raw) ? parseAll(raw.donations, MAX_DONATIONS, parseDonation) : undefined;
  if (!donations || !LOGINS.includes(raw.login) || !isFlag(raw.enabled) || !isFlag(raw.voice) || !isCount(raw.volume) || raw.volume > 100) return undefined;
  return { login: raw.login, enabled: raw.enabled, voice: raw.voice, volume: raw.volume, donations };
}

const parseTold = (raw) => ({
  version: isHex(raw.version) ? raw.version : undefined,
  snapshot: parseSnapshot(raw.snapshot),
  results: parseAll(raw.results, MAX_RESULTS, parseResult()),
});

const createDonations = (options) => createLongPoll({ parseTold, ...options });

module.exports = { createDonations };
