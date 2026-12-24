// Телефон на том конце долгого опроса: ответ держим, пока сказать нечего, а команду отдаём сразу и повторяем, пока не придёт
// результат. Общее для наград (rewards-phones.js) и донатов (donations.js).
const crypto = require('crypto');

const TIMES = {
  hold: 25 * 1000, // дольше держать запрос нельзя: сотовые сети рвут молчащее соединение
  alive: 15 * 1000, // между двумя запросами телефон ещё «на связи»
  resend: 2 * 1000, // телефон спросил снова, а результата нет: ответ потерялся или команда ещё выполняется
};

/**
 * @param owner(команда) какому телефону она достанется сейчас; null — никому.
 * @param hasNews(телефон) пора ответить и без команд.
 * @param answer(телефон, команды) чем ответить. left(телефон) — запрос кончился.
 */
function createPhoneLine({ now, times, owner, hasNews, answer, left }) {
  const waiting = new Map(); // телефон -> как ответить на его запрос
  const commands = new Map();

  const workOf = (device) => [...commands.values()].filter((c) => owner(c) === device);
  const isTime = (device) => hasNews(device) || workOf(device).some((c) => !c.sentAt || now() - c.sentAt >= times.resend);

  // done(результат | null, …): null — телефон не ответил вовремя, третьим тогда — отдавали ли ему команду. Без ms команда ждёт
  // сколько надо.
  function add({ id = crypto.randomBytes(16).toString('hex'), ms = 0, device = null, ...command }) {
    commands.set(id, { ...command, id, device, sentAt: 0, until: ms ? now() + ms : Infinity });
    wake();
  }

  function wake() {
    for (const c of [...commands.values()]) {
      if (c.until <= now() && commands.delete(c.id)) c.done(null, null, c.sentAt > 0);
    }
    for (const [device, w] of [...waiting]) if (isTime(device)) w.reply();
  }

  function finish(results, ...more) {
    for (const { id, ...result } of results) {
      const c = commands.get(id);
      if (!c) continue;
      commands.delete(id);
      c.done(result, ...more);
    }
  }

  function reply(device) {
    const work = workOf(device);
    for (const c of work) c.sentAt = now();
    return answer(device, work.map((c) => ({ id: c.id, ...c.body })));
  }

  // { answer: Promise, leave }. Ответ null — телефон спросил заново, этот запрос ему уже не нужен.
  function wait(device) {
    drop(device);
    let resolve;
    const promise = new Promise((r) => { resolve = r; });
    const end = (make) => () => {
      if (waiting.get(device) !== w) return;
      left(device);
      const value = make();
      clearTimeout(timer);
      waiting.delete(device);
      resolve(value);
    };
    const w = { reply: end(() => reply(device)), drop: end(() => null) };
    const timer = setTimeout(w.reply, times.hold);
    waiting.set(device, w);
    wake();
    return { answer: promise, leave: w.drop };
  }

  const drop = (device) => { if (waiting.has(device)) waiting.get(device).drop(); };

  return {
    add, wake, finish, wait, drop, isWaiting: (device) => waiting.has(device), has: (id) => commands.has(id), forget: (id) => commands.delete(id),
    close: () => { for (const device of [...waiting.keys()]) drop(device); },
  };
}

module.exports = { createPhoneLine, TIMES };
