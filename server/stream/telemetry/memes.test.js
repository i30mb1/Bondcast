// Мемы за баллы: что принимаем с телефона, чем отвечаем и как отдаём файл от панели.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const http = require('http');
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { createMemes, askPanel, openPanel } = require('./memes');
const { memesSignature } = require('./sign');
const { tempDir, listen, request, signed } = require('./test-util');

const SHA = 'a'.repeat(64);
const REWARD = { id: 'r-1', title: 'Вжух', cost: 100, enabled: true };
const LIST = { state: 'ready', version: SHA, memes: [] };
const nonce = () => crypto.randomBytes(16).toString('hex');

async function setup(t, { list = LIST, file, idleMs } = {}) {
  const s = { asked: [] };
  const panel = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const ask = JSON.parse(Buffer.concat(chunks));
      s.asked.push(ask);
      if (req.url === '/list') { res.writeHead(list ? 200 : 500); return res.end(JSON.stringify(list)); }
      return file(ask, res);
    });
  });
  const url = `http://127.0.0.1:${await listen(panel)}`;
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  s.password = store.getPassword();
  const memes = createMemes({ askList: (a) => askPanel(`${url}/list`, s.password, a), openFile: (a) => openPanel(`${url}/file`, s.password, a), idleMs });
  const server = createIngest({ store, memes });
  s.port = await listen(server);
  t.after(() => { for (const w of [server, panel]) { w.closeAllConnections(); w.close(); } });
  s.store = store;
  s.list = (body, o = {}) => request(s.port, signed(o.password || s.password, o.session || 'memes-list', o.offset || 0, typeof body === 'string' ? body : JSON.stringify({ nonce: nonce(), rewards: null, have: 0, ...body }), { url: o.url || '/v1/memes' }));
  s.fileAsk = (offset, body, session = 'memes-file') => signed(s.password, session, offset, JSON.stringify({ nonce: nonce(), sha256: SHA, ...body }), { url: '/v1/memes/file' });
  s.file = (...args) => request(s.port, s.fileAsk(...args));
  return s;
}

test('список приходит с подписью, панели — только проверенные поля', async (t) => {
  const s = await setup(t);
  const own = nonce();
  const res = await s.list({ nonce: own, rewards: [{ ...REWARD, лишнее: 1 }], have: 3 });
  assert.equal(res.status, 200);
  assert.equal(res.headers['x-bondcast-sign'], memesSignature(s.password, own, res.text));
  assert.deepEqual(res.data, LIST);
  assert.deepEqual(s.asked, [{ rewards: [REWARD], have: 3 }]);
  assert.equal((await s.list({ nonce: own })).status, 409);
});

test('награда без файла, которая читает вслух, доходит до телефона как есть', async (t) => {
  const list = { ...LIST, memes: [{ reward: 'r-1', title: 'Озвучить текст', durationMs: 0, gainDb: 0, sound: null, frames: null, speak: true }] };
  const s = await setup(t, { list });
  assert.deepEqual((await s.list({})).data, list);
});

test('непонятное до панели не доходит', async (t) => {
  const s = await setup(t);
  const many = Array.from({ length: 201 }, (_, i) => ({ ...REWARD, id: `r${i}` }));
  const bad = ['не json', 'null', { nonce: 'x' }, { have: -1 }, { have: '3' }, { rewards: undefined }, { rewards: {} }, { rewards: [null] }, { rewards: [{ ...REWARD, id: '../x' }] },
    { rewards: [{ ...REWARD, title: 5 }] }, { rewards: [{ ...REWARD, title: 'я'.repeat(201) }] }, { rewards: [{ ...REWARD, cost: '1' }] }, { rewards: [REWARD, REWARD] }, { rewards: many }, { junk: 'x'.repeat(65 * 1024) }];
  for (const body of bad) assert.equal((await s.list(body)).status, 400, JSON.stringify(body).slice(0, 60));
  assert.equal((await s.list({}, { session: 'memes-file' })).status, 400);
  assert.equal((await s.list({}, { offset: 1 })).status, 400);
  assert.equal((await s.list({}, { password: 'другой' })).status, 401);
  for (const session of ['memes-list', 'memes-file']) assert.equal((await s.list({}, { session, url: '/v1/telemetry' })).status, 400);
  assert.deepEqual([s.asked, s.store.list()], [[], []]);
});

test('панель молчит — телефон узнаёт об этом', async (t) => {
  const s = await setup(t, { list: null });
  assert.deepEqual((await s.list({})).data, { state: 'panel' });
});

test('файл — с нужного места и с длиной', async (t) => {
  const s = await setup(t, { file: ({ offset }, res) => { const b = Buffer.from('содержимое').subarray(offset); res.writeHead(200, { 'Content-Length': b.length }); res.end(b); } });
  const res = await s.file(2);
  assert.deepEqual([res.status, res.text, res.headers['content-length']], [200, 'одержимое', '18']);
  assert.deepEqual(s.asked, [{ sha256: SHA, offset: 2 }]);
  const own = nonce();
  assert.equal((await s.file(0, { nonce: own })).status, 200);
  assert.equal((await s.file(0, { nonce: own })).status, 409);
  assert.equal((await s.file(0, { sha256: '../x' })).status, 400);
  assert.equal((await s.file(0, {}, 'memes-list')).status, 400);
});

test('отказы панели: файла нет, смещение не то, сломалась', async (t) => {
  let status;
  const s = await setup(t, { file: (ask, res) => { res.writeHead(status); res.end(); } });
  for (const [from, to] of [[410, 410], [416, 416], [403, 503], [500, 503]]) {
    status = from;
    assert.equal((await s.file(0)).status, to);
  }
});

test('больше двух файлов сразу не отдаём, пропавший телефон место не держит', async (t) => {
  const s = await setup(t, { idleMs: 300, file: (ask, res) => { res.writeHead(200, { 'Content-Length': 50e6 }); res.write(Buffer.alloc(1000)); } });
  const stuck = () => new Promise((resolve) => {
    const { url, ...ask } = s.fileAsk(0);
    const req = http.request({ host: '127.0.0.1', port: s.port, path: url, method: 'POST', headers: ask.headers, agent: false }, (res) => { res.on('error', () => {}); resolve(); });
    req.on('error', () => {});
    req.end(ask.body);
  });
  await Promise.all([stuck(), stuck()]);
  assert.equal((await s.file(0)).status, 429);
  await new Promise((r) => { setTimeout(r, 700); });
  await stuck(); // место снова есть
});

// То же число проверяет приложение: формулы на телефоне и на сервере обязаны совпадать.
test('подпись списка посчитана как в описании', () => {
  assert.equal(memesSignature('пароль', '0123456789abcdef0123456789abcdef', '{"state":"panel"}'), '600cedec5203effc35e80998b59d07bd26ddf90cc3e357c284eb9f26d0b3aea4');
});
