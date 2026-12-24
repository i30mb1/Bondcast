// Панель со своим входом в Twitch — ещё один «телефон» для rewards-phones.js: так же рассказывает о наградах и берёт команды.
// Настоящий телефон на связи — команды идут ему: у него журнал заказов. Не на связи — всё делает панель.
const { sameTitle } = require('./rewards-rules');
const { PANEL } = require('./rewards-phones');
const { refused } = require('./twitch-rewards');

const FRESH_MS = 10 * 1000;
const MAX_ORDERS = 100;
const ROUNDS = 5;
const PLAYED = ['played', 'closed'];

// orders() — все заказы, о которых рассказали телефоны.
function createDesk({ phones, login, twitch, orders, log, now, second = 1000 }) {
  let isOpen = false;
  let list = null;
  let ended = []; // заказы, которые закрыла панель: телефон об этом ещё не знает
  let results = [];
  let trouble = null; // почему Twitch не отдал награды
  let askedAt = -Infinity;
  let readAt = -Infinity; // когда Twitch отдал list
  let edits = 0;
  let loading = null;
  let leave = () => {};
  let isRunning = false;
  let owner = null; // чей это всё канал

  function isPhoneMain() {
    const main = phones.main();
    return Boolean(main && main.device !== PANEL && phones.isAlive(main) && main.access === 'ready');
  }

  async function load() {
    const channel = login.channel();
    askedAt = now();
    const before = edits;
    try {
      const fresh = await twitch.list();
      if (edits !== before) return await load(); // пока ждали, награду поменяли: ответ старше правки
      if (channel !== null && login.channel()?.id === channel.id) {
        list = fresh;
        readAt = now();
      }
      trouble = null;
    } catch (e) {
      trouble = e.code || 'twitch';
      throw e;
    }
  }
  const reload = () => { loading ||= load().finally(() => { loading = null; }); return loading; };

  // Страница открыта: пока телефон молчит, свежий список приносит панель.
  function look() {
    if (isPhoneMain()) trouble = null;
    else if (login.channel() && !loading && now() - askedAt >= FRESH_MS) reload().catch(() => {}).then(() => leave());
  }

  function edit(change) {
    edits += 1;
    if (list) list = change(list);
  }
  const put = (reward) => { edit((all) => [...all.filter((r) => r.id !== reward.id), reward]); return reward; };

  async function create(fields) {
    await reload();
    // такая у нас уже есть — значит, прошлый ответ потерялся
    const made = list.find((r) => r.managed && sameTitle(r.title, fields.title));
    return put(made ? await twitch.change(made.id, fields) : await twitch.create(fields));
  }

  async function finish(rewardId, ids, isRefund) {
    if (!ids.length) return;
    const states = await twitch.finish(rewardId, ids, isRefund);
    const known = new Map(orders().map((o) => [o.id, o]));
    const fresh = ids.filter((id) => known.has(id) && states.get(id) !== 'open').map((id) => ({ ...known.get(id), state: states.get(id), auto: false }));
    ended = [...ended.filter((o) => !states.has(o.id)), ...fresh].slice(-MAX_ORDERS);
    if ([...states.values()].includes('open')) throw refused('twitch');
    if (isRefund && [...states.values()].includes('closed')) throw refused('closed');
  }

  async function refund(ids) {
    const known = orders().filter((o) => ids.includes(o.id));
    if (known.length < ids.length) throw refused('gone');
    for (const rewardId of new Set(known.map((o) => o.rewardId))) await finish(rewardId, known.filter((o) => o.rewardId === rewardId).map((o) => o.id), true);
    return null;
  }

  async function remove(id) {
    await reload();
    const reward = list.find((r) => r.id === id);
    if (!reward) throw refused('gone');
    if (!reward.managed) throw refused('not_ours');
    // пока разбираем заказы, новых быть не должно: их баллы Twitch при удалении не вернёт
    if (reward.enabled) await twitch.change(id, { enabled: false });
    try {
      await empty(id);
      await twitch.remove(id);
    } catch (e) {
      if (reward.enabled) await twitch.change(id, { enabled: true }).catch(() => log('warn', 'награда осталась выключенной'));
      throw e;
    }
    edit((all) => all.filter((r) => r.id !== id));
    return null;
  }

  async function empty(id) {
    for (let i = 0; i < ROUNDS; i++) {
      await new Promise((done) => { setTimeout(done, second); }); // свежий заказ виден у Twitch не сразу
      const open = await twitch.openOrders(id);
      if (!open.length) return;
      const played = new Set(orders().filter((o) => PLAYED.includes(o.state)).map((o) => o.id).concat(open.filter(phones.wasPlayed)));
      await finish(id, open.filter((o) => !played.has(o)), true).catch((e) => { if (e.code !== 'closed') throw e; });
      await finish(id, open.filter((o) => played.has(o)), false);
    }
    throw refused('twitch');
  }

  const work = {
    reload: async () => { await reload(); return null; },
    create: ({ id, do: what, ...fields }) => create(fields),
    update: async ({ id, do: what, reward, ...fields }) => put(await twitch.change(reward, fields)),
    delete: ({ reward }) => remove(reward),
    refund: ({ orders: ids }) => refund(ids),
  };

  async function run(command) {
    try {
      if (login.channel()?.id !== owner) throw refused('login'); // за это время вошли в другой канал
      return { id: command.id, ok: true, reward: await work[command.do](command) };
    } catch (e) {
      if (!e.code || e.code !== 'login') log('warn', `Twitch: ${e.message}`);
      return { id: command.id, ok: false, code: typeof e.code === 'string' ? e.code : 'twitch' };
    }
  }

  async function loop() {
    if (isRunning) return;
    isRunning = true;
    try {
      while (isOpen) {
        const channel = login.channel();
        if ((channel && channel.id) !== owner) {
          owner = channel && channel.id;
          list = null;
          readAt = -Infinity;
          ended = [];
          trouble = null;
        }
        // Старым списком мемы разъехались бы по чужим наградам: рассказываем только что прочитанный, а при телефоне — никакой.
        const isFresh = () => list !== null && now() - readAt < FRESH_MS;
        if (isPhoneMain()) list = null;
        else if (channel && !isFresh()) await reload().catch(() => {});
        if (login.channel()?.id !== channel?.id) continue;
        const said = phones.poll({ device: PANEL, air: false, access: channel ? 'ready' : 'logged_out', channel, rewards: isFresh() ? list : null, orders: ended, results });
        results = [];
        if (!channel) {
          said.leave();
          phones.forget(PANEL);
          return;
        }
        leave = said.leave;
        const answer = await said.answer;
        for (const command of answer ? answer.commands : []) results.push(await run(command));
      }
    } catch (e) {
      log('error', `награды в панели остановились: ${e.message}`);
    } finally {
      isRunning = false;
    }
    // вошли, пока прощались с прежним входом
    if (isOpen && login.channel()) setTimeout(loop, second).unref();
  }

  return {
    look,
    open() { isOpen = true; if (login.channel()) loop(); else phones.forget(PANEL); },
    close() { isOpen = false; leave(); },
    changed() { if (isRunning) leave(); else if (isOpen) loop(); },
    trouble: () => trouble,
  };
}

module.exports = { createDesk };
