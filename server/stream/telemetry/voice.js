// Озвучка сообщений (docs/voice.md): телефон присылает имя и текст, контейнер voice-worker возвращает звук. Он стоит не у
// всех, и без него здесь ничего не ждёт: телефон сразу узнаёт, что голоса нет, и читает своим.
// Имён и текста нет ни в журнале, ни на диске. Подпись запроса к этому времени проверена.
const dns = require('dns');
const { openJson, parse, createRepeats } = require('./memes');

const MAX_ASK = 8 * 1024;
const MAX_NAME = 100;
const MAX_TEXT = 500;
const MAX_SOUND = 8 * 1024 * 1024; // полторы минуты; фразы длиннее половины минуты голос не делает
const MAX_AT_ONCE = 2;
const WAIT_MS = 8 * 1000; // на всё вместе: голос до пяти секунд ждёт прошлую фразу и до двух читает эту
const ABSENT_MS = 5 * 1000; // не нашёлся — пять секунд не ищем
const IDLE_MS = 15 * 1000;
const LOOKUP_MS = 800;
const SOON_MS = 30 * 1000;
const SOON_WAIT_MS = 3 * 1000;
const NOT_FOUND = ['queryA', 'connect']; // не нашли имя или не соединились; оборвалось позже — контейнер на месте

// Имени без контейнера Docker ищет пять секунд, и обычный поиск держал бы один из четырёх общих потоков Node — тех самых,
// что пишут на диск данные эфира. Свой резолвер потоков не занимает (так же в panel/telemetry.js).
const resolver = new dns.Resolver({ timeout: LOOKUP_MS, tries: 1 });
function lookup(host, options, done) {
  resolver.resolve4(host, (err, list) => {
    if (err) done(err);
    else if (options.all) done(null, list.map((address) => ({ address, family: 4 })));
    else done(null, list[0], 4);
  });
}

// null — звук длиннее предела или оборвался.
async function readSound(from) {
  const chunks = [];
  let size = 0;
  try {
    for await (const chunk of from) {
      size += chunk.length;
      if (size > MAX_SOUND) return null;
      chunks.push(chunk);
    }
  } catch (e) {
    return null;
  }
  return size ? Buffer.concat(chunks) : null;
}

function createVoice({ url, waitMs = WAIT_MS, absentMs = ABSENT_MS, now = Date.now }) {
  const isRepeated = createRepeats();
  let active = 0;
  let absentUntil = 0;
  let soonAt = -Infinity;

  // { nonce, sound } или { status }.
  async function say(body, res) {
    const raw = parse(body, MAX_ASK);
    const fits = (s, max) => typeof s === 'string' && s.length <= max;
    if (!raw || !fits(raw.name, MAX_NAME) || !fits(raw.text, MAX_TEXT)) return { status: 400 };
    if (isRepeated(raw.nonce)) return { status: 409 };
    if (active >= MAX_AT_ONCE) return { status: 429 };
    if (now() < absentUntil) return { status: 503 };
    active += 1;
    const stop = new AbortController();
    const gone = () => stop.abort();
    const failed = (e) => { if (NOT_FOUND.includes(e.syscall)) absentUntil = now() + absentMs; };
    const timer = setTimeout(gone, waitMs);
    res.on('close', gone); // телефон отвалился — место свободно
    res.setTimeout(IDLE_MS, () => res.destroy());
    try {
      const from = await openJson(url, { name: raw.name, text: raw.text }, { signal: stop.signal, lookup, agent: false, failed });
      if (!from) return { status: 503 };
      if (from.statusCode !== 200) {
        from.destroy();
        return { status: from.statusCode === 204 ? 204 : 503 };
      }
      const sound = await readSound(from);
      return sound ? { nonce: raw.nonce, sound } : { status: 503 };
    } finally {
      clearTimeout(timer);
      res.off('close', gone);
      active -= 1;
    }
  }

  // Телефон на связи — скоро могут попросить прочесть. Остывший голос думает до пяти секунд, поэтому пусть греется заранее.
  async function soon() {
    if (now() - soonAt < SOON_MS || now() < absentUntil) return;
    soonAt = now();
    const failed = (e) => { if (NOT_FOUND.includes(e.syscall)) absentUntil = now() + absentMs; };
    const from = await openJson(new URL('/soon', url).href, {}, { signal: AbortSignal.timeout(SOON_WAIT_MS), lookup, agent: false, failed });
    if (from) from.destroy();
  }

  return { say, soon };
}

module.exports = { createVoice, MAX_SOUND };
