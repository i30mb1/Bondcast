// Телефоны, у которых есть вход в Twitch (docs/memes.md, «Награды Bondcast»): что каждый рассказал о наградах и заказах,
// кому отдать команду и чем ответить на его долгий запрос.
const crypto = require('crypto');
const { NO_PHONE, refusal, problem } = require('./rewards-rules');

const TIMES = {
  hold: 25 * 1000, // дольше держать запрос нельзя: сотовые сети рвут молчащее соединение
  alive: 15 * 1000, // между двумя запросами телефон ещё «на связи»
  taken: 60 * 1000, // взял команду и пропал — столько ждём его, прежде чем отдать другому
  resend: 2 * 1000, // телефон спросил снова, а результата нет: ответ потерялся или команда ещё выполняется
  command: 20 * 1000,
};
const MAX_PHONES = 10;
const MAX_PLAYED = 500; // столько же помнит журнал телефона
const PLAYED = ['played', 'closed'];
const FINISHED = ['played', 'closed', 'refunded'];
const PANEL = 'panel'; // так себя зовёт сама панель, когда вошла в Twitch (rewards-desk.js)

function createPhones({ files, log, now, times, bound, library, onSnapshot }) {
  const phones = new Map();
  const waiting = new Map(); // телефон -> как ответить на его запрос
  const commands = new Map();
  let played = []; // { id, device, channel }, новые в конце: телефон из эфира уже спит, а другой спрашивает, что вернуть
  let mainId = null;
  let saved = '';

  function open() {
    const known = files.read('phones.json');
    if (!known) return;
    for (const p of known.phones) phones.set(p.device, { ...p, isSeen: false });
    ({ played, main: mainId } = known);
  }

  function save() {
    const keep = (p) => ({ device: p.device, air: false, access: p.access, channel: p.channel, list: p.list, orders: p.orders });
    const state = { main: mainId, played, phones: [...phones.values()].map(keep) };
    const text = JSON.stringify(state);
    if (text === saved) return;
    // Это только снимок: телефон пришлёт его снова, ронять из-за полного диска нечего.
    try {
      files.write('phones.json', { ...state, phones: state.phones.map((p) => ({ ...p, at: phones.get(p.device).at })) });
      saved = text;
    } catch (e) {
      log('error', `снимок наград не записался: ${e.message}`);
    }
  }

  const isAlive = (p) => (p.device === PANEL && p.isSeen) || waiting.has(p.device) || (p.isSeen && now() - p.at < times.alive);
  const channelOf = (p) => (p.channel && p.channel.id) || (p.list && p.list.channel) || null;
  const rank = (p) => (p.access === 'ready' ? 4 : 0) + (p.device === PANEL ? 0 : 2) + (p.air ? 1 : 0);
  const latest = (all) => all.sort((a, b) => b.at - a.at)[0] || null;

  // Тот, что в эфире, иначе последний на связи. Прежнего без причины не меняем: два телефона спрашивают по очереди, и
  // «последний» прыгал бы между ними.
  function main() {
    const alive = [...phones.values()].filter(isAlive);
    if (!alive.length) return phones.get(mainId) || latest([...phones.values()]);
    const best = Math.max(...alive.map(rank));
    const list = alive.filter((p) => rank(p) === best).sort((a, b) => b.at - a.at);
    const chosen = list.find((p) => p.device === mainId) || list[0];
    mainId = chosen.device;
    return chosen;
  }

  // Настоящий телефон, даже когда вместо него работает панель: мемы играет он.
  function real() {
    const chosen = main();
    if (chosen && chosen.device !== PANEL) return chosen;
    const all = [...phones.values()].filter((p) => p.device !== PANEL);
    return latest(all.filter(isAlive)) || latest(all);
  }

  const wasPlayed = (id) => played.some((x) => x.id === id);

  function forget(device) {
    if (!phones.delete(device)) return;
    if (mainId === device) mainId = null;
    save();
  }

  // Телефон на связи и список наград его: менять что-то вслепую нельзя.
  function need() {
    const phone = main();
    if (!phone || !isAlive(phone)) throw problem(NO_PHONE, 409);
    if (phone.access !== 'ready' || !phone.channel) throw problem(refusal('login'), 409);
    if (!phone.list || phone.list.channel !== phone.channel.id) throw problem('Список наград ещё не пришёл с Twitch — подождите немного', 409);
    return phone;
  }

  // --- Команды ---

  const canTake = (p, c) => isAlive(p) && p.access === 'ready' && p.channel !== null && p.channel.id === c.channel
    && (!c.orders || p.device === PANEL || c.orders.every((id) => p.orders.some((o) => o.id === id)));

  function owner(c) {
    const holder = phones.get(c.device);
    if (holder && canTake(holder, c)) return holder;
    if (holder && c.sentAt && now() - holder.at < times.taken) return null;
    const first = main();
    const next = [...phones.values()].filter((p) => canTake(p, c)).sort((a, b) => (b === first) - (a === first) || rank(b) - rank(a) || b.at - a.at)[0];
    if (!next) return null;
    Object.assign(c, { device: next.device, sentAt: 0 });
    return next;
  }

  const workOf = (p) => [...commands.values()].filter((c) => owner(c) === p);
  const isLibraryNew = (p) => ![null, p.library].includes(library());
  const hasNews = (p) => isLibraryNew(p) || workOf(p).some((c) => !c.sentAt || now() - c.sentAt >= times.resend);

  // done(результат | null, рассказ): null — телефон не взял команду или не ответил вовремя. Без ms команда ждёт сколько надо.
  function add({ id = crypto.randomBytes(16).toString('hex'), body, channel, orders = null, ms = 0, done }) {
    commands.set(id, { id, body, channel, orders, done, until: ms ? now() + ms : Infinity, device: null, sentAt: 0 });
    wake();
  }

  function wake() {
    for (const c of [...commands.values()]) {
      if (c.until <= now() && commands.delete(c.id)) c.done(null, null);
    }
    for (const [device, w] of [...waiting]) if (hasNews(phones.get(device))) w.reply();
  }

  // --- Запрос телефона ---

  function playedFor(p) {
    const own = new Set(p.orders.filter((o) => FINISHED.includes(o.state)).map((o) => o.id));
    return played.filter((x) => x.device !== p.device && x.channel === channelOf(p) && !own.has(x.id)).map((x) => x.id);
  }

  function answer(p) {
    const work = workOf(p);
    for (const c of work) c.sentAt = now();
    p.library = library();
    return { state: 'ready', commands: work.map((c) => ({ id: c.id, ...c.body })), bound: bound(), library: p.library, played: playedFor(p) };
  }

  function remember(ask) {
    const old = phones.get(ask.device);
    const isKnown = ask.access === 'ready' && ask.channel !== null && ask.rewards !== null;
    const p = {
      device: ask.device, air: ask.air, access: ask.access, channel: ask.channel, orders: ask.orders, at: now(), isSeen: true,
      library: old ? old.library : undefined,
      list: isKnown ? { channel: ask.channel.id, rewards: ask.rewards } : (old && old.list) || null,
    };
    phones.set(p.device, p);
    const known = new Set(played.map((x) => x.id));
    const fresh = ask.orders.filter((o) => PLAYED.includes(o.state) && !known.has(o.id)).sort((a, b) => a.at - b.at);
    played = [...played, ...fresh.map((o) => ({ id: o.id, device: p.device, channel: channelOf(p) }))].slice(-MAX_PLAYED);
    if (phones.size > MAX_PHONES) {
      const oldest = [...phones.values()].filter((x) => x !== p && !waiting.has(x.device)).sort((a, b) => a.at - b.at)[0];
      if (oldest) phones.delete(oldest.device);
    }
    return { phone: p, list: isKnown ? p.list : null };
  }

  // { answer: Promise, leave }. Ответ null — телефон спросил заново, этот запрос ему уже не нужен.
  function poll(ask) {
    if (waiting.has(ask.device)) waiting.get(ask.device).drop();
    const { phone, list } = remember(ask);
    onSnapshot({ list: phone === main() ? list : null });
    for (const { id, ...result } of ask.results) {
      const c = commands.get(id);
      if (!c) continue;
      commands.delete(id);
      c.done(result, list);
    }
    save();
    let finish;
    const promise = new Promise((resolve) => { finish = resolve; });
    const end = (make) => () => {
      if (waiting.get(phone.device) !== w) return;
      phone.at = now();
      const value = make();
      clearTimeout(timer);
      waiting.delete(phone.device);
      finish(value);
    };
    const w = { reply: end(() => answer(phone)), drop: end(() => null) };
    const timer = setTimeout(w.reply, times.hold);
    waiting.set(phone.device, w);
    wake();
    return { answer: promise, leave: w.drop };
  }

  // Телефон ещё не прислал новый список, а награда уже поменялась.
  function patch(channel, change) {
    for (const p of phones.values()) if (p.list && p.list.channel === channel) p.list = { channel, rewards: change(p.list.rewards) };
    save();
  }
  const putReward = (channel, reward) => patch(channel, (all) => (all.some((r) => r.id === reward.id) ? all.map((r) => (r.id === reward.id ? reward : r)) : [...all, reward]));
  const dropReward = (channel, id) => patch(channel, (all) => all.filter((r) => r.id !== id));

  const withChannel = (channel) => [...phones.values()].filter((p) => channelOf(p) === channel);

  function close() {
    for (const w of [...waiting.values()]) w.drop();
  }

  return {
    open, close, poll, main, real, forget, wasPlayed, need, isAlive, canTake, add, wake, putReward, dropReward, withChannel, channelOf,
    has: (id) => commands.has(id), drop: (id) => commands.delete(id), list: () => [...phones.values()],
  };
}

module.exports = { createPhones, TIMES, PANEL };
