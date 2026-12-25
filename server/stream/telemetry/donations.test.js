// Донаты: что принимаем от телефона и чем отвечаем. Сам долгий опрос общий с наградами и проверен в rewards.test.js.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const http = require('http');
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { askPanel, panelKey } = require('./memes');
const { createDonations } = require('./donations');
const { donationsSignature } = require('./sign');
const { tempDir, listen, request, signed } = require('./test-util');

const hex = () => crypto.randomBytes(16).toString('hex');
const DONATION = { id: 7, name: 'Лена', amount: '500 ₽', text: 'Привет!', isVoice: false, at: 1000, state: 'shown' };
const SNAPSHOT = { login: 'live', enabled: true, voice: true, volume: 80, donations: [DONATION] };
const TOLD = { device: 'd'.repeat(32), air: false, version: 'a'.repeat(32), snapshot: SNAPSHOT, results: [] };
const ANSWER = { state: 'ready', known: 'a'.repeat(32), commands: [] };

async function setup(t, { old = false } = {}) {
  const s = { asked: [], keys: [], logs: [] };
  const panel = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      s.asked.push(JSON.parse(Buffer.concat(chunks)));
      s.keys.push(req.headers['x-bondcast-key']);
      res.end(JSON.stringify(ANSWER));
    });
  });
  const url = `http://127.0.0.1:${await listen(panel)}`;
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  s.password = store.getPassword();
  const donations = createDonations({ ask: (told, signal) => askPanel(url, s.password, told, { label: 'v1-panel-donations', signal }) });
  const server = createIngest({ store, log: (text) => s.logs.push(text), ...(old ? {} : { donations }) });
  const port = await listen(server);
  s.store = store;
  t.after(() => { for (const w of [server, panel]) { w.closeAllConnections(); w.close(); } });
  s.poll = (body, o = {}) => request(port, signed(s.password, o.session || 'donations', o.offset || 0, JSON.stringify({ nonce: hex(), ...TOLD, ...body }), { url: o.url || '/v1/donations' }));
  return s;
}

test('ответ подписан, панели — только проверенные поля', async (t) => {
  const s = await setup(t);
  const nonce = hex();
  const results = [{ id: hex(), ok: true, x: 1 }, { id: hex(), ok: false, code: 'gone' }];
  const res = await s.poll({ nonce, лишнее: 1, snapshot: { ...SNAPSHOT, лишнее: 1, donations: [{ ...DONATION, лишнее: 1 }] }, results });
  assert.equal(res.headers['x-bondcast-sign'], donationsSignature(s.password, nonce, res.text));
  assert.deepEqual(res.data, ANSWER);
  assert.deepEqual(s.asked[0], { ...TOLD, results: [{ id: results[0].id, ok: true }, results[1]] });
  assert.equal(s.keys[0], panelKey(s.password, 'v1-panel-donations'));
  assert.equal((await s.poll({ nonce })).status, 409);
  assert.equal((await s.poll({ snapshot: null })).status, 200);
});

test('место карточки доходит до панели, прежний телефон о нём не рассказывает', async (t) => {
  const s = await setup(t);
  assert.equal((await s.poll({ snapshot: { ...SNAPSHOT, place: { x: 0, y: 0.9, лишнее: 1 } } })).status, 200);
  assert.deepEqual(s.asked[0].snapshot, { ...SNAPSHOT, place: { x: 0, y: 0.9 } });
  await s.poll({});
  assert.equal('place' in s.asked[1].snapshot, false);
  for (const place of [null, 5, [0, 1], {}, { x: 0.5 }, { x: '0.5', y: 0.5 }, { x: -0.1, y: 0.5 }, { x: 0.5, y: 1.1 }]) assert.equal((await s.poll({ snapshot: { ...SNAPSHOT, place } })).status, 400, JSON.stringify(place));
  assert.equal(s.asked.length, 2);
});

test('непонятное до панели не доходит, в журнал донаты не попадают', async (t) => {
  const s = await setup(t);
  const snapshot = (more) => ({ snapshot: { ...SNAPSHOT, ...more } });
  const donation = (more) => snapshot({ donations: [{ ...DONATION, ...more }] });
  const many = Array.from({ length: 101 }, (_, id) => ({ ...DONATION, id }));
  const bad = [{ device: 'x' }, { air: 1 }, { version: '5' }, { version: undefined }, { snapshot: undefined }, { snapshot: [] }, snapshot({ login: 'admin' }), snapshot({ volume: 101 }), snapshot({ enabled: 'да' }),
    snapshot({ donations: null }), snapshot({ donations: many }), snapshot({ donations: [DONATION, DONATION] }), donation({ id: '7' }), donation({ id: 2 ** 60 }), donation({ name: 5 }), donation({ text: 'я'.repeat(401) }),
    donation({ state: 'x' }), donation({ at: -1 }), { results: null }, { results: [{ id: 'x', ok: true }] }];
  for (const body of bad) assert.equal((await s.poll(body)).status, 400, JSON.stringify(body).slice(0, 80));
  assert.equal((await s.poll({}, { session: 'rewards' })).status, 400);
  assert.equal((await s.poll({}, { offset: 1 })).status, 400);
  assert.equal((await s.poll({}, { url: '/v1/telemetry' })).status, 400);
  assert.deepEqual([s.asked, s.store.list(), s.logs], [[], [], []]);
});

test('сотня донатов самой большой длины помещается в запрос', async (t) => {
  const s = await setup(t);
  const donations = Array.from({ length: 100 }, (_, i) => ({ ...DONATION, id: 2 ** 50 + i, name: '\u20ac'.repeat(25), text: '\u20ac'.repeat(200), at: Date.now() }));
  assert.equal((await s.poll({ snapshot: { ...SNAPSHOT, donations } })).status, 200);
});

test('сервер прежней версии отвечает 404', async (t) => {
  const s = await setup(t, { old: true });
  assert.equal((await s.poll({})).status, 404);
});

test('подпись ответа посчитана как в описании', () => {
  const nonce = '0123456789abcdef0123456789abcdef';
  const expected = crypto.createHmac('sha256', 'пароль').update(`v1-donations\n${nonce}\n{"state":"panel"}`).digest('hex');
  assert.equal(donationsSignature('пароль', nonce, '{"state":"panel"}'), expected);
});
