// Награды канала Twitch (docs/memes.md, «Награды Bondcast»): создать, изменить, удалить, вернуть баллы, перенести старую.
// Команды выполняет телефон (rewards-phones.js), а без него — сама панель, если вошла в Twitch (rewards-desk.js).
const { createJsonFiles } = require('./json-file');
const phonesModule = require('./rewards-phones');
const transferModule = require('./rewards-transfer');
const { fetchImage } = require('./rewards-image');
const { createTwitchLogin } = require('./twitch-login');
const { createTwitchRewards } = require('./twitch-rewards');
const { createDesk } = require('./rewards-desk');
const { createVotes } = require('./twitch-votes');
const { MAX_REWARDS, NO_PHONE, readFields, refusal, problem, sameTitle } = require('./rewards-rules');

const TICK_MS = 1000;
const MAX_ORDERS = 100;
// Один заказ видят оба телефона, и каждый знает о нём своё. Верим тому, кто продвинулся дальше.
const ORDER_STEPS = ['waiting', 'failed', 'played', 'refunding', 'closed', 'refunded'];
const REFUNDABLE = ['waiting', 'played', 'failed'];
const NOT_YET = 'Ответа пока нет — проверьте через минуту, может быть, всё уже сделано';

function createRewards({ dir, memes, logger, now = Date.now, getImage = fetchImage, fetch = globalThis.fetch, times = {} }) {
  const log = (level, text) => logger.log('panel', level, `награды: ${text}`);
  const files = createJsonFiles({ dir, log });
  const phones = phonesModule.createPhones({
    files, log, now, times: { ...phonesModule.TIMES, ...times }, bound: () => memes.bound(), spoken: () => memes.spoken(), library: () => memes.version(),
    onSnapshot({ list }) {
      try {
        // мемы играют на канале телефона: награды другого канала растащили бы его файлы
        const phone = phones.real();
        if (list && [null, list.channel].includes(phone && phones.channelOf(phone))) memes.tellRewards(list.rewards);
      } catch (e) {
        log('error', `список для мемов не записался: ${e.message}`);
      }
      transfers.step();
    },
  });
  const transfers = transferModule.createTransfers({ dir, files, log, now, times: { ...transferModule.TIMES, ...times }, phones, memes, fetchImage: getImage });
  const login = createTwitchLogin({ files, log, now, fetch, second: times.second, onChange: () => desk.changed() });
  const desk = createDesk({ phones, login, twitch: createTwitchRewards({ login, fetch }), orders, log, now, second: times.second });
  const votes = createVotes({ login, fetch, log, now });
  let timer = null;

  function open() {
    phones.open();
    login.open();
    desk.open();
    transfers.open();
    timer = setInterval(() => {
      phones.wake();
      transfers.step();
    }, times.tick || TICK_MS);
    timer.unref();
  }

  function close() {
    clearInterval(timer);
    login.cancel();
    desk.close();
    phones.close();
  }

  // --- Просьбы телефону ---

  const word = { create: 'создать', update: 'изменить', delete: 'удалить', refund: 'вернуть баллы' };

  // Награда из результата или null. Отказ — ошибкой с понятными словами.
  function ask(channel, body) {
    const about = { body, channel, orders: body.orders };
    if (!phones.list().some((p) => phones.canTake(p, about))) {
      const phone = phones.main();
      if (!phone || !phones.isAlive(phone) || phone.access === 'ready') throw problem(NO_PHONE, 409);
      throw problem(refusal('login'), 409);
    }
    return new Promise((resolve, reject) => {
      phones.add({ ...about, ms: times.command || phonesModule.TIMES.command, done(result) {
        const said = result ? (result.ok ? 'готово' : `отказ: ${result.code}`) : 'телефон не ответил';
        log(result && result.ok ? 'info' : 'warn', `${word[body.do]} — ${said}`);
        if (!result) reject(problem(NOT_YET, 504));
        else if (!result.ok) reject(problem(refusal(result.code), 422));
        else resolve(result.reward);
      } });
    });
  }

  function need(id) {
    const { list } = phones.need();
    const reward = list.rewards.find((r) => r.id === id);
    if (!reward) throw problem(refusal('gone'), 422);
    if (!reward.managed) throw problem(refusal('not_ours'), 422);
    return list;
  }

  async function create(raw) {
    const fields = readFields({ prompt: '', color: '#9147FF', cooldownSec: 0, enabled: true, input: false, maxPerStream: 0, maxPerUser: 0, ...raw });
    if (fields.title === undefined || fields.cost === undefined) throw problem('Напишите название и цену награды');
    const { list } = phones.need();
    // Телефон на «создать» приводит к этим полям свою награду с тем же названием: без проверки он молча переписал бы чужие настройки.
    if (list.rewards.some((r) => sameTitle(r.title, fields.title))) throw problem(refusal('title_taken'), 422);
    if (list.rewards.length >= MAX_REWARDS) throw problem(refusal('no_room'), 422);
    const reward = await ask(list.channel, { do: 'create', ...fields });
    if (!reward) throw problem(refusal('twitch'), 422);
    phones.putReward(list.channel, reward);
    memes.addReward(reward);
    return { id: reward.id };
  }

  async function update({ id, ...raw }) {
    const fields = readFields(raw);
    if (!Object.keys(fields).length) throw problem('Менять нечего');
    const { channel } = need(id);
    const reward = await ask(channel, { do: 'update', reward: id, ...fields });
    if (reward) phones.putReward(channel, reward);
    return { ok: true };
  }

  async function remove({ id }) {
    const { channel } = need(id);
    await ask(channel, { do: 'delete', reward: id });
    phones.dropReward(channel, id);
    memes.forgetReward(id);
    return { ok: true };
  }

  async function refund({ orders: ids }) {
    if (!Array.isArray(ids) || !ids.length || ids.length > MAX_ORDERS) throw problem('Выберите, за что вернуть баллы');
    const known = orders();
    for (const id of ids) {
      const order = known.find((o) => o.id === id);
      if (!order) throw problem(refusal('gone'), 422);
      if (!canRefund(order)) throw problem(refusal(order.managed ? 'closed' : 'not_ours'), 422);
    }
    await ask(phones.channelOf(phones.main()), { do: 'refund', orders: [...new Set(ids)] });
    return { ok: true };
  }

  // --- Страница ---

  const canRefund = (o) => o.managed && REFUNDABLE.includes(o.state);

  function orders() {
    const phone = phones.main();
    const channel = phone && phones.channelOf(phone);
    if (!channel) return phone ? phone.orders : [];
    const seen = new Map();
    for (const o of phones.withChannel(channel).flatMap((p) => p.orders)) {
      const other = seen.get(o.id);
      if (!other || ORDER_STEPS.indexOf(o.state) > ORDER_STEPS.indexOf(other.state)) seen.set(o.id, o);
    }
    return [...seen.values()].sort((a, b) => b.at - a.at).slice(0, MAX_ORDERS);
  }

  function view() {
    transfers.opened();
    desk.look();
    const main = phones.main();
    const list = main && main.list && main.list.channel === phones.channelOf(main) ? main.list.rewards : null;
    const phone = phones.real();
    const panel = login.view();
    const isPanel = Boolean(main && main.device === phonesModule.PANEL);
    const state = !phone ? 'never' : phones.isAlive(phone) ? 'online' : 'offline';
    return {
      phone: { state, air: state === 'online' && phone.air, access: phone ? phone.access : null, channel: phone && phone.channel ? phone.channel.login : null, place: (phone && phone.place) || null },
      panel: { ...panel, why: panel.why || (isPanel && desk.trouble() ? refusal(desk.trouble()) : null) },
      isReady: Boolean(main && phones.isAlive(main) && main.access === 'ready' && main.channel && (list || !isPanel)),
      channel: main && main.channel ? main.channel.login : null,
      used: list ? list.length : 0,
      max: MAX_REWARDS,
      rewards: list,
      orders: orders().map((o) => ({ id: o.id, title: o.title, user: o.user, cost: o.cost, at: o.at, state: o.state, auto: o.auto, canRefund: canRefund(o) })),
      transfers: transfers.view(),
    };
  }

  return { open, close, view, create, update, remove, refund, transfers, login, votes, poll: phones.poll };
}

// Маршруты страницы: после авторизации панели и проверки «своя ли страница» (own-page.js).
function mountRewards(app, rewards) {
  const { transfers, login } = rewards;
  const actions = {
    create: rewards.create,
    update: rewards.update,
    delete: rewards.remove,
    refund: rewards.refund,
    transfer: ({ ids }) => transfers.start(ids),
    'transfer/cancel': ({ id }) => transfers.cancel(id),
    'transfer/retry': ({ id, title }) => transfers.retry(id, title),
    'twitch/login': login.start,
    'twitch/cancel': login.cancel,
    'twitch/logout': login.logout,
  };
  app.get('/api/rewards', (req, res) => res.set('Cache-Control', 'no-store').json(rewards.view()));
  for (const [name, run] of Object.entries(actions)) {
    app.post(`/api/rewards/${name}`, async (req, res) => {
      if (!req.is('application/json')) return res.status(415).json({ error: 'непонятный запрос — обновите страницу панели' });
      try {
        return res.json((await run(req.body)) || { ok: true });
      } catch (e) {
        return res.status(e.status || 500).json({ error: e.status ? e.message : 'Не получилось сохранить — проверьте место на диске компьютера' });
      }
    });
  }
  app.get('/api/rewards/transfer/:id/image', (req, res) => {
    const image = transfers.image(req.params.id);
    if (!image) return res.status(404).json({ error: 'Картинки нет' });
    return res.set({ 'Content-Type': image.type, 'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': "default-src 'none'; sandbox", 'Cache-Control': 'no-store' }).end(image.data);
  });
}

module.exports = { createRewards, mountRewards };
