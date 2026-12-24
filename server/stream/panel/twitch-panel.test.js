// Панель со своим входом в Twitch: награды меняются без телефона, а с телефоном команды идут ему.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { createMemes } = require('./memes');
const { createRewards } = require('./rewards');
const { createFakeTwitch } = require('./twitch-fake');

const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });
const until = async (done, what = 'не дождались') => { for (let i = 0; i < 400; i++) { if (await done()) return; await sleep(5); } assert.fail(what); };
const TIMES = { tick: 10, hold: 100, alive: 200, taken: 300, resend: 40, command: 2000, reload: 20, reloadLimit: 500, opened: 1e6, pause: 20, help: 250, second: 2 };
const PHONE = 'a'.repeat(32);

function stand(t, tw = createFakeTwitch()) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'twitch-panel-'));
  const s = { tw, dir, lines: [], skew: 0 };
  const logger = { log: (...a) => s.lines.push(a.join(' ')) };
  s.start = () => {
    const memes = createMemes({ dir, convert: async () => ({}), logger });
    memes.open();
    s.memes = memes;
    s.rewards = createRewards({ dir, memes, logger, getImage: async () => null, fetch: tw.fetch, now: () => Date.now() + s.skew, times: TIMES });
    s.rewards.open();
  };
  s.start();
  s.view = () => s.rewards.view();
  s.saved = () => JSON.parse(fs.readFileSync(path.join(dir, 'twitch.json'), 'utf8'));
  s.enter = async () => { await s.rewards.login.start(); tw.isApproved = true; await until(() => s.view().panel.state === 'ready' && s.view().rewards, 'не вошли'); };
  // Телефон: рассказывает и возвращает полученные команды; ничего не выполняет.
  s.tell = (more = {}) => s.rewards.poll({ device: PHONE, air: false, access: 'ready', channel: { id: '1', login: 'strimer' }, rewards: [], orders: [], results: [], ...more });
  s.bind = (name, reward) => s.memes.add({ sha: crypto.createHash('sha256').update(name).digest('hex'), size: 3, kind: 'mp3', name, reward });
  s.phoneState = () => s.view().phone.state;
  t.after(async () => { s.rewards.close(); await sleep(20); fs.rmSync(dir, { recursive: true, force: true }); });
  return s;
}
const order = (id, state, rewardId = 'own') => ({ id, rewardId, title: 'Вжух', user: 'зритель', cost: 100, at: 1000, state, auto: false, managed: true });

test('вход по коду: код показан, после разрешения видны награды, ключей на странице нет', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'own', title: 'Вжух', cost: 100, is_enabled: true, isOwn: true }, { id: 'old', title: 'Старая', cost: 5, is_enabled: true }];
  assert.equal(s.view().panel.state, 'out');
  await s.rewards.login.start();
  const { panel } = s.view();
  assert.deepEqual([panel.state, panel.code, panel.uri], ['code', 'ABCDWXYZ', 'https://www.twitch.tv/activate?device-code=ABCDWXYZ']);
  await sleep(20);
  assert.equal(s.view().panel.state, 'code');
  s.tw.isApproved = true;
  await until(() => s.view().rewards);
  const view = s.view();
  assert.deepEqual([view.isReady, view.channel, view.phone.state, view.panel.code], [true, 'strimer', 'never', null]);
  assert.deepEqual(view.rewards.map((r) => [r.id, r.managed]), [['own', true], ['old', false]]);
  const { access, refresh } = s.saved();
  for (const secret of [access, refresh]) assert.ok(!JSON.stringify(view).includes(`"${secret}"`) && !s.lines.join().includes(secret));
});

test('без телефона: создать, изменить, удалить', async (t) => {
  const s = stand(t);
  await s.enter();
  const { id } = await s.rewards.create({ title: 'Бум', cost: 300, cooldownSec: 60 });
  const made = s.tw.rewards[0];
  assert.deepEqual([made.title, made.global_cooldown_seconds, made.is_max_per_stream_enabled, made.max_per_stream, made.should_redemptions_skip_request_queue], ['Бум', 60, false, undefined, false]);
  await assert.rejects(s.rewards.create({ title: 'бум', cost: 1 }), /уже есть/);
  await s.rewards.update({ id, cost: 500 });
  assert.deepEqual([s.tw.rewards[0].cost, s.tw.rewards[0].is_global_cooldown_enabled, s.view().rewards[0].cost], [500, true, 500]);
  assert.ok(s.memes.view().rewards.some((r) => r.id === id));
  s.tw.orders = [{ id: 'o1', reward: id, status: 'UNFULFILLED' }];
  await s.rewards.remove({ id });
  assert.deepEqual([s.tw.rewards, s.tw.orders[0].status, s.view().rewards], [[], 'CANCELED', []]);
});

test('удаление: сыгранное закрыто, несыгранное возвращено; не вышло — награда снова включена', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'own', title: 'Вжух', cost: 100, is_enabled: true, isOwn: true }];
  s.tell({ orders: [order('p', 'played'), order('w', 'waiting')] }).leave();
  await sleep(250);
  await s.enter();
  s.tw.orders = [{ id: 'p', reward: 'own', status: 'UNFULFILLED' }, { id: 'w', reward: 'own', status: 'UNFULFILLED' }];
  const { fetch } = s.tw;
  const failing = s.rewards.remove({ id: 'own' });
  s.tw.orders.push({ id: 'x', reward: 'own', status: 'UNFULFILLED' });
  await failing;
  assert.deepEqual(s.tw.orders.map((o) => o.status), ['FULFILLED', 'CANCELED', 'CANCELED']);
  assert.equal(s.tw.rewards.length, 0);
  assert.equal(s.tw.fetch, fetch);
});

test('возврат без телефона: баллы вернулись, на странице это видно, второй раз нельзя', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'own', title: 'Вжух', cost: 100, is_enabled: true, isOwn: true }];
  s.tw.orders = [{ id: 'p', reward: 'own', status: 'UNFULFILLED' }, { id: 'z', reward: 'own', status: 'FULFILLED' }];
  s.tell({ orders: [order('p', 'played'), order('z', 'played')] }).leave();
  await sleep(250);
  await s.enter();
  await s.rewards.refund({ orders: ['p'] });
  assert.equal(s.tw.orders[0].status, 'CANCELED');
  assert.equal(s.view().orders.find((o) => o.id === 'p').state, 'refunded');
  await assert.rejects(s.rewards.refund({ orders: ['p'] }), /уже закрыт/);
  await assert.rejects(s.rewards.refund({ orders: ['z'] }), /уже закрыт/);
  assert.equal(s.view().orders.find((o) => o.id === 'z').state, 'closed');
});

test('телефон на связи — команда ему, панель не вмешивается', async (t) => {
  const s = stand(t);
  await s.enter();
  const before = s.tw.log.length;
  await s.tell({ rewards: [] }).answer; // первым делом телефон узнаёт, какая библиотека
  const first = s.tell({ rewards: [] });
  const making = s.rewards.create({ title: 'Бум', cost: 300 });
  const { commands } = await first.answer;
  assert.deepEqual(commands.map((c) => [c.do, c.title]), [['create', 'Бум']]);
  const made = { ...order('r'), id: 'r9', title: 'Бум', cost: 300, enabled: true, managed: true };
  s.tell({ rewards: [made], results: [{ id: commands[0].id, ok: true, reward: made }] });
  assert.deepEqual(await making, { id: 'r9' });
  assert.equal(s.tw.rewards.length, 0);
  assert.equal(s.tw.log.length, before);
  assert.deepEqual([s.view().phone.state, s.view().phone.channel], ['online', 'strimer']);
});

test('перенос старой награды доходит до конца без телефона', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'old', title: 'Старая', cost: 5, is_enabled: true }];
  await s.enter();
  await s.rewards.transfers.start(['old']);
  s.tw.rewards = [];
  await until(() => { s.skew += 200; return s.view().transfers[0].step === 'done'; }, 'не перенеслась');
  assert.deepEqual(s.tw.rewards.map((r) => [r.title, r.cost, r.is_enabled, r.isOwn]), [['Старая', 5, true, true]]);
});

test('ключ устарел: обновляется один раз на всех и переживает перезапуск', async (t) => {
  const s = stand(t);
  await s.enter();
  const old = s.saved();
  s.skew = 5 * 60 * 60 * 1000;
  const tokens = await Promise.all([s.rewards.login.token(), s.rewards.login.token(), s.rewards.login.token()]);
  assert.equal(new Set(tokens).size, 1);
  assert.notEqual(tokens[0], old.access);
  assert.equal(s.saved().access, tokens[0]);
  s.rewards.close();
  await sleep(120);
  s.start();
  await until(() => s.view().isReady && s.view().rewards);
  assert.equal(s.view().panel.channel, 'strimer');
});

test('Twitch закрыл вход — просим войти, нет сети — вход остаётся', async (t) => {
  const s = stand(t);
  await s.enter();
  s.tw.isDown = true;
  s.skew = 5 * 60 * 60 * 1000;
  await assert.rejects(s.rewards.create({ title: 'Бум', cost: 1 }), /Twitch не отвечает/);
  assert.equal(s.view().panel.state, 'ready');
  s.tw.isDown = false;
  s.tw.live.clear();
  await assert.rejects(s.rewards.create({ title: 'Бум', cost: 1 }), /Войдите|ещё раз|ответ/i);
  await until(() => s.view().panel.state === 'out');
  assert.deepEqual([s.view().panel.why, s.view().isReady, s.saved()], ['Twitch просит войти заново', false, null]);
});

test('выход: доступ отозван, снимок телефона на месте; отменённый вход не срабатывает', async (t) => {
  const s = stand(t);
  s.tell({ rewards: [{ ...order('r'), id: 'r1', title: 'С телефона' }] }).leave();
  await sleep(250);
  await s.enter();
  assert.deepEqual(s.view().rewards, []);
  const { access } = s.saved();
  s.rewards.login.logout();
  await until(() => s.tw.revoked.includes(access));
  await until(() => s.view().rewards && s.view().rewards[0]?.title === 'С телефона');
  assert.deepEqual([s.view().panel.state, s.view().isReady, s.view().phone.state], ['out', false, 'offline']);
  s.tw.isApproved = false;
  await s.rewards.login.start();
  s.rewards.login.cancel();
  s.tw.isApproved = true;
  await sleep(30);
  assert.equal(s.view().panel.state, 'out');
});

const boundTo = (s, name) => (s.memes.view().rewards.find((r) => r.meme && r.meme.files.some((f) => f.name === name)) || {}).id;
const shown = (id, title) => ({ ...order('r'), id, title, enabled: true, managed: true });

test('телефон завёл награду и ушёл: мем остаётся на ней, а не едет на похожую', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'a', title: 'Вжух', cost: 1, is_enabled: true, isOwn: true }];
  await s.enter();
  s.tw.rewards.push({ id: 'b', title: 'Вжух 2', cost: 1, is_enabled: true, isOwn: true });
  s.tell({ rewards: [shown('a', 'Вжух'), shown('b', 'Вжух 2')] });
  await s.bind('вжух2.mp3', 'b');
  s.skew += 60_000;
  await sleep(400);
  assert.equal(s.phoneState(), 'offline');
  assert.equal(boundTo(s, 'вжух2.mp3'), 'b');
});

test('в панели другой канал: мемы телефона на его награды не переезжают', async (t) => {
  const s = stand(t, createFakeTwitch({ userId: '2', login: 'vtoroy' }));
  s.tw.rewards = [{ id: 'x', title: 'Вжух', cost: 1, is_enabled: true, isOwn: true }];
  s.tell({ rewards: [shown('a', 'Танец')] }).leave();
  await s.bind('вжух.mp3', 'a');
  s.skew += 60_000;
  await sleep(250);
  await s.enter();
  await sleep(150);
  assert.equal(boundTo(s, 'вжух.mp3'), 'a');
  assert.deepEqual([s.view().channel, s.view().phone.channel], ['vtoroy', 'strimer']);
});

test('сбой Twitch не висит на странице, когда работает телефон; без списка наград менять нечего', async (t) => {
  const s = stand(t);
  s.tw.isPoor = true;
  await s.rewards.login.start();
  s.tw.isApproved = true;
  await until(() => s.view().panel.why);
  assert.match(s.view().panel.why, /Баллов канала пока нет/);
  assert.equal(s.view().isReady, false);
  s.tell({ rewards: [shown('a', 'Танец')] });
  assert.deepEqual([s.view().panel.why, s.view().isReady], [null, true]);
});

test('ответ Twitch, запрошенный до правки, её не откатывает', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'own', title: 'Вжух', cost: 100, is_enabled: true, isOwn: true }];
  await s.enter();
  s.tw.slow = 40;
  s.skew += 11_000;
  s.view();
  await s.rewards.update({ id: 'own', cost: 777 });
  await sleep(200);
  assert.equal(s.view().rewards[0].cost, 777);
});

test('удаление помнит сыгранные, которых нет в последнем рассказе телефона', async (t) => {
  const s = stand(t);
  s.tw.rewards = [{ id: 'own', title: 'Вжух', cost: 100, is_enabled: true, isOwn: true }];
  s.tell({ orders: [order('p', 'played')] }).leave();
  s.tell({ orders: [] }).leave();
  await sleep(250);
  await s.enter();
  s.tw.orders = [{ id: 'p', reward: 'own', status: 'UNFULFILLED' }];
  await s.rewards.remove({ id: 'own' });
  assert.equal(s.tw.orders[0].status, 'FULFILLED');
});

test('чужая ссылка вместо сайта Twitch на страницу не попадёт', async (t) => {
  const tw = createFakeTwitch();
  const { fetch } = tw;
  tw.fetch = async (url, o) => (url.endsWith('/device') ? { ok: true, status: 200, json: async () => ({ user_code: 'X', device_code: 'd', verification_uri: 'javascript:alert(1)' }) } : fetch(url, o));
  const s = stand(t, tw);
  await assert.rejects(s.rewards.login.start(), /Twitch не отвечает/);
  assert.equal(s.view().panel.uri, null);
});
