// Награды: что принимаем от телефона, чем отвечаем и как долгий запрос доживает до ответа панели.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const http = require('http');
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { askPanel, panelKey } = require('./memes');
const { createRewards } = require('./rewards');
const { rewardsSignature } = require('./sign');
const { tempDir, listen, request, signed } = require('./test-util');

const hex = () => crypto.randomBytes(16).toString('hex');
const DEVICE = 'd'.repeat(32);
const REWARD = {
  id: 'r-1', title: 'Вжух', cost: 100, enabled: true, managed: false, prompt: '', color: '#9147FF', input: false, paused: false, cooldownSec: 0, maxPerStream: 0, maxPerUser: 0, image: 'https://static-cdn.jtvnw.net/custom-reward-images/1/a-4.png',
};
const ORDER = { id: 'o-1', rewardId: 'r-1', title: 'Вжух', user: 'зритель', cost: 100, at: 1, state: 'played', auto: false, managed: true };
const TOLD = { device: DEVICE, air: false, access: 'ready', channel: { id: '123', login: 'name' }, rewards: [REWARD], orders: [ORDER], results: [], place: { x: 0.5, y: 0.09, size: 0.45 } };
const ANSWER = { state: 'ready', commands: [], bound: [], played: [] };

// answer(рассказ, res) — ответ панели; без него она отвечает сразу.
async function setup(t, { answer = (told, res) => res.end(JSON.stringify(ANSWER)), maxWaiting } = {}) {
  const s = { asked: [], keys: [], left: 0 };
  const panel = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const told = JSON.parse(Buffer.concat(chunks));
      s.asked.push(told);
      s.keys.push(req.headers['x-bondcast-key']);
      res.on('close', () => { if (!res.writableEnded) s.left += 1; });
      answer(told, res);
    });
  });
  const url = `http://127.0.0.1:${await listen(panel)}`;
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  s.password = store.getPassword();
  const server = createIngest({ store, rewards: createRewards({ ask: (told, signal) => askPanel(url, s.password, told, { label: 'v1-panel-rewards', signal }), maxWaiting }) });
  s.port = await listen(server);
  s.store = store;
  t.after(() => { for (const w of [server, panel]) { w.closeAllConnections(); w.close(); } });
  s.message = (body, o = {}) => signed(o.password || s.password, o.session || 'rewards', o.offset || 0, typeof body === 'string' ? body : JSON.stringify({ nonce: hex(), ...TOLD, ...body }), { url: o.url || '/v1/rewards' });
  s.poll = (body, o) => request(s.port, s.message(body, o));
  return s;
}
const until = async (done) => { for (let i = 0; i < 300 && !done(); i++) await new Promise((r) => { setTimeout(r, 5); }); assert.ok(done()); };

test('ответ подписан, панели — только проверенные поля', async (t) => {
  const s = await setup(t);
  const nonce = hex();
  const command = hex();
  const res = await s.poll({ nonce, лишнее: 1, rewards: [{ ...REWARD, лишнее: 1 }], orders: [{ ...ORDER, лишнее: 1 }], channel: { id: '123', login: 'name', token: 'x' }, results: [{ id: command, ok: true, reward: null, x: 1 }, { id: hex(), ok: false, code: 'gone' }] });
  assert.equal(res.status, 200);
  assert.equal(res.headers['x-bondcast-sign'], rewardsSignature(s.password, nonce, res.text));
  assert.deepEqual(res.data, ANSWER);
  assert.deepEqual({ ...s.asked[0], results: s.asked[0].results.slice(0, 1) }, { ...TOLD, results: [{ id: command, ok: true, reward: null }] });
  assert.equal(s.keys[0], panelKey(s.password, 'v1-panel-rewards'));
  assert.equal((await s.poll({ nonce })).status, 409);
  assert.equal((await s.poll({ access: 'logged_out', channel: null, rewards: null, orders: [] })).status, 200);
});

test('общее место мемов: нет у прежних версий, чужое не проходит', async (t) => {
  const s = await setup(t);
  assert.equal((await s.poll({ place: undefined })).status, 200);
  assert.equal((await s.poll({ place: null })).status, 200);
  assert.equal((await s.poll({ place: { x: 0, y: 1, size: 1, лишнее: 1 } })).status, 200);
  assert.equal((await s.poll({ place: { x: 1, y: 0, size: 0.10000000149011612 } })).status, 200); // Float телефона
  assert.deepEqual(s.asked.map((a) => a.place), [null, null, { x: 0, y: 1, size: 1 }, { x: 1, y: 0, size: 0.10000000149011612 }]);
});

test('картинку принимаем только с адреса Twitch', async (t) => {
  const s = await setup(t);
  const bad = ['http://static-cdn.jtvnw.net/a.png', 'https://static-cdn.jtvnw.net.evil.example/a.png', 'https://static-cdn.jtvnw.net@evil.example/a.png', 'https://static-cdn.jtvnw.net:81/a', 'file:///etc/passwd', 'https://static-cdn.jtvnw.net/a b', 5, undefined];
  for (const image of bad) assert.equal((await s.poll({ rewards: [{ ...REWARD, image }] })).status, 200);
  assert.deepEqual(s.asked.map((a) => a.rewards[0].image), bad.map(() => null));
});

test('непонятное до панели не доходит', async (t) => {
  const s = await setup(t);
  const reward = (r) => ({ rewards: [{ ...REWARD, ...r }] });
  const order = (o) => ({ orders: [{ ...ORDER, ...o }] });
  const result = (r) => ({ results: [{ id: hex(), ok: true, reward: null, ...r }] });
  const bad = ['не json', 'null', '[]', { nonce: 'x' }, { device: '../x' }, { air: 1 }, { access: 'admin' }, { channel: {} }, { channel: undefined }, { rewards: undefined }, { rewards: {} }, { rewards: [null] },
    { rewards: [REWARD, REWARD] }, reward({ id: '../x' }), reward({ title: 5 }), reward({ cost: -1 }), reward({ cost: '1' }), reward({ enabled: 1 }), reward({ color: 'red' }), reward({ prompt: 'я'.repeat(501) }),
    { orders: undefined }, order({ state: 'x' }), order({ at: null }), order({ user: {} }), { orders: Array.from({ length: 101 }, (_, i) => ({ ...ORDER, id: `o${i}` })) },
    ...[5, [], {}, { x: 0.5, y: 0.5 }, { x: '0', y: 0, size: 1 }, { x: -0.1, y: 0, size: 1 }, { x: 0, y: 1.1, size: 1 }, { x: 0, y: 0, size: 0.09 }, { x: 0, y: null, size: 1 }].map((place) => ({ place })),
    { results: null }, result({ id: 'x' }), result({ ok: 'да' }), result({ ok: false }), result({ ok: false, code: '<b>' }), result({ reward: {} })];
  for (const body of bad) assert.equal((await s.poll(body)).status, 400, JSON.stringify(body).slice(0, 80));
  assert.equal((await s.poll({}, { session: 'memes-list' })).status, 400);
  assert.equal((await s.poll({}, { offset: 1 })).status, 400);
  assert.equal((await s.poll({}, { password: 'другой' })).status, 401);
  assert.equal((await s.poll({}, { url: '/v1/telemetry' })).status, 400);
  assert.deepEqual([s.asked, s.store.list()], [[], []]);
});

test('панель молчит — телефон узнаёт об этом', async (t) => {
  const s = await setup(t, { answer: (told, res) => { res.writeHead(500); res.end(); } });
  assert.deepEqual((await s.poll({})).data, { state: 'panel' });
});

test('телефон отвалился — ожидание у панели снято', async (t) => {
  const s = await setup(t, { answer() {} });
  const { url, body, ...o } = s.message({});
  const req = http.request({ host: '127.0.0.1', port: s.port, path: url, ...o, agent: false });
  req.on('error', () => {});
  req.end(body);
  await until(() => s.asked.length === 1);
  assert.equal(s.left, 0);
  req.destroy();
  await until(() => s.left === 1);
});

test('ждёт один запрос от телефона, лишние телефоны вытесняют старых', async (t) => {
  const s = await setup(t, { answer() {}, maxWaiting: 2 });
  const first = s.poll({});
  await until(() => s.asked.length === 1);
  const second = s.poll({});
  assert.equal((await first).status, 409);
  await until(() => s.asked.length === 2);
  s.poll({ device: 'a'.repeat(32) }).catch(() => {});
  await until(() => s.asked.length === 3);
  s.poll({ device: 'b'.repeat(32) }).catch(() => {});
  assert.equal((await second).status, 409);
});

test('пока телефоны ждут, данные эфира принимаются', async (t) => {
  const s = await setup(t, { answer() {} });
  for (let i = 0; i < 10; i++) s.poll({ device: String(i).repeat(32) }).catch(() => {});
  await until(() => s.asked.length === 10);
  assert.equal((await s.poll('{"k":"meta"}\n', { url: '/v1/telemetry', session: 'efir-0001' })).status, 200);
});

// То же число проверяет приложение: формулы на телефоне и на сервере обязаны совпадать.
test('подпись ответа посчитана как в описании', () => {
  const expected = crypto.createHmac('sha256', 'пароль').update('v1-rewards\n0123456789abcdef0123456789abcdef\n{"state":"panel"}').digest('hex');
  assert.equal(rewardsSignature('пароль', '0123456789abcdef0123456789abcdef', '{"state":"panel"}'), expected);
  assert.equal(expected, '33c54a62d2610b642f626fcb78b3a8d0d77fb4bff495818b051ea5b3d00ac671');
});
