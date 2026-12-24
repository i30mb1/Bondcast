// Подпись и заголовки приёма — ровно то, что описано в docs/telemetry.md.
const crypto = require('crypto');

// Id эфира становится именем файла, поэтому проверка строгая: ни точек, ни слешей.
const ID_RE = /^[a-z0-9-]{8,40}$/;
// Просьбы телефона, а не эфиры: в имя файла эти слова не попадают, поэтому и короче восьми знаков можно.
const REWARDS_ID = 'rewards';
const VOICE_ID = 'voice';
const DONATIONS_ID = 'donations';
const SHORT_IDS = [REWARDS_ID, VOICE_ID];
const NUMBER_RE = /^\d{1,15}$/;
const SIGN_RE = /^[0-9a-f]{64}$/;

// Без похожих знаков (0/o, 1/l/i): пароль иногда вводят руками с экрана.
const PASSWORD_ALPHABET = 'abcdefghjkmnpqrstuvwxyz23456789';
const PASSWORD_LENGTH = 16; // ≈79 бит: перехваченную подпись перебором не вскрыть

function generatePassword() {
  let out = '';
  for (let i = 0; i < PASSWORD_LENGTH; i++) out += PASSWORD_ALPHABET[crypto.randomInt(PASSWORD_ALPHABET.length)];
  return out;
}

function signature(password, { session, offset, time }, body) {
  return crypto
    .createHmac('sha256', Buffer.from(password, 'utf8'))
    .update(`v1\n${session}\n${offset}\n${time}\n`)
    .update(body)
    .digest();
}

// Ответ на вопрос телефона «ты мой сервер?»: доказывает, что пароль знаем и мы. Начало другое, чем
// у подписи запроса, — иначе её же можно было бы вернуть телефону как ответ.
function homeSignature(password, nonce, body) {
  return crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(`v1-home\n${nonce}\n${body}`).digest('hex');
}

// То же для ответа пульту OBS: подделать «эфир идёт» посторонний не сможет.
function obsSignature(password, nonce, body) {
  return crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(`v1-obs\n${nonce}\n${body}`).digest('hex');
}

// То же для списка мемов: файлы телефон сверяет уже по sha256 из него.
function memesSignature(password, nonce, body) {
  return crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(`v1-memes\n${nonce}\n${body}`).digest('hex');
}

// То же для команд о наградах: чужой не подсунет телефону «удали награду».
function rewardsSignature(password, nonce, body) {
  return crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(`v1-rewards\n${nonce}\n${body}`).digest('hex');
}

// То же для команд о донатах.
function donationsSignature(password, nonce, body) {
  return crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(`v1-donations\n${nonce}\n${body}`).digest('hex');
}

// То же для озвучки: подписан сам звук, чужой из динамика не заиграет.
function voiceSignature(password, nonce, sound) {
  return crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(`v1-voice\n${nonce}\n`).update(sound).digest('hex');
}

// null — заголовки неверны. Смещение и время остаются и строкой: подписана именно она.
function parseHeaders(headers) {
  const session = headers['x-bondcast-session'];
  const offset = headers['x-bondcast-offset'];
  const time = headers['x-bondcast-time'];
  const sign = headers['x-bondcast-sign'];
  if ((!SHORT_IDS.includes(session) && !ID_RE.test(session || '')) || !NUMBER_RE.test(offset || '') || !NUMBER_RE.test(time || '') || !SIGN_RE.test(sign || '')) return null;
  return { session, offset, time, sign };
}

// timingSafeEqual: время ответа не подсказывает, сколько первых байт подписи угадано.
function verify(password, parsed, body) {
  return crypto.timingSafeEqual(signature(password, parsed, body), Buffer.from(parsed.sign, 'hex'));
}

// Отпечаток имени потока: само имя — ключ к эфиру, в файлы оно не попадает.
function streamHash(name) {
  return crypto.createHash('sha256').update(String(name), 'utf8').digest('hex').slice(0, 8);
}

module.exports = {
  ID_RE, REWARDS_ID, VOICE_ID, DONATIONS_ID, PASSWORD_ALPHABET, generatePassword, signature, homeSignature, obsSignature, memesSignature, rewardsSignature, donationsSignature, voiceSignature,
  parseHeaders, verify, streamHash,
};
