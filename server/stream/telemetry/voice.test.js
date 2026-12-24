// Озвучка: что принимаем от телефона, чем отвечаем и что бывает, когда голоса нет.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const http = require('http');
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { createVoice, MAX_SOUND } = require('./voice');
const { voiceSignature } = require('./sign');
const { tempDir, listen, request, signed } = require('./test-util');

const hex = () => crypto.randomBytes(16).toString('hex');
const WAV = Buffer.concat([Buffer.from('RIFF'), crypto.randomBytes(5000)]);
const wav = (asked, res) => { res.writeHead(200, { 'Content-Type': 'audio/wav', 'Content-Length': WAV.length }); res.end(WAV); };
const code = (status) => (asked, res) => { res.writeHead(status); res.end(); };

// answer(просьба, res) — ответ голоса; его можно менять по ходу через s.answer.
async function setup(t, { answer = wav, ...options } = {}) {
  const s = { answer, asked: [], left: 0, lines: [] };
  const worker = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      s.asked.push({ url: req.url, ...JSON.parse(Buffer.concat(chunks)) });
      res.on('close', () => { if (!res.writableEnded) s.left += 1; });
      s.answer(s.asked.at(-1), res);
    });
  });
  const url = `http://127.0.0.1:${await listen(worker)}/say`;
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  s.password = store.getPassword();
  const server = createIngest({ store, log: (line) => s.lines.push(line), voice: createVoice({ url, ...options }) });
  s.port = await listen(server);
  s.store = store;
  s.worker = worker;
  t.after(() => { for (const w of [server, worker]) { w.closeAllConnections(); w.close(); } });
  s.message = (body, o = {}) => signed(o.password || s.password, o.session || 'voice', o.offset || 0, typeof body === 'string' ? body : JSON.stringify({ nonce: hex(), name: 'Макс', text: 'привет', ...body }), { url: o.url || '/v1/voice' });
  // Звук — не текст, поэтому запрос свой, а не из test-util.
  s.say = (body, o) => new Promise((resolve, reject) => {
    const { url: path, body: data, ...head } = s.message(body, o);
    const req = http.request({ host: '127.0.0.1', port: s.port, path, ...head, agent: false }, async (res) => {
      const chunks = [];
      for await (const c of res) chunks.push(c);
      resolve({ status: res.statusCode, headers: res.headers, sound: Buffer.concat(chunks) });
    });
    req.on('error', reject);
    req.end(data);
    if (o && o.req) o.req(req);
  });
  return s;
}
const until = async (done) => { for (let i = 0; i < 300 && !done(); i++) await new Promise((r) => { setTimeout(r, 5); }); assert.ok(done()); };

test('звук приходит с подписью, голосу — только имя и текст', async (t) => {
  const s = await setup(t);
  const nonce = hex();
  const got = await s.say({ nonce, лишнее: 1 });
  assert.equal(got.status, 200);
  assert.equal(got.headers['content-type'], 'audio/wav');
  assert.ok(got.sound.equals(WAV));
  assert.equal(got.headers['x-bondcast-sign'], voiceSignature(s.password, nonce, WAV));
  assert.deepEqual(s.asked, [{ url: '/say', name: 'Макс', text: 'привет' }]);
  assert.equal((await s.say({ nonce })).status, 409);
  assert.equal((await s.say({ name: 'я'.repeat(100), text: '😀'.repeat(250) })).status, 200);
});

test('непонятное до голоса не доходит', async (t) => {
  const s = await setup(t);
  const bad = ['не json', 'null', '[]', { nonce: 'x' }, { nonce: undefined }, { name: undefined }, { name: 5 }, { name: 'я'.repeat(101) }, { text: null }, { text: ['a'] }, { text: 'я'.repeat(501) }, { extra: 'я'.repeat(5000) }];
  for (const body of bad) assert.equal((await s.say(body)).status, 400, JSON.stringify(body).slice(0, 60));
  assert.equal((await s.say({}, { session: 'rewards' })).status, 400);
  assert.equal((await s.say({}, { offset: 1 })).status, 400);
  assert.equal((await s.say({}, { password: 'другой' })).status, 401);
  assert.equal((await s.say({}, { url: '/v1/telemetry' })).status, 400);
  assert.deepEqual([s.asked, s.store.list()], [[], []]);
});

test('голос молчит или занят — телефон узнаёт об этом кодом', async (t) => {
  const s = await setup(t, { waitMs: 100 });
  const answers = [[code(204), 204], [code(503), 503], [code(500), 503], [code(404), 503], [() => {}, 503], [(asked, res) => res.writeHead(200, { 'Content-Length': 100 }).write('RIFF', () => res.destroy()), 503],
    [(asked, res) => { res.writeHead(200); res.end(); }, 503], [(asked, res) => { res.writeHead(200); res.end(Buffer.alloc(MAX_SOUND + 1)); }, 503]];
  for (const [answer, status] of answers) {
    s.answer = answer;
    const got = await s.say({});
    assert.deepEqual([got.status, got.sound.length, got.headers['x-bondcast-sign']], [status, 0, undefined]);
  }
  s.answer = wav;
  assert.equal((await s.say({})).status, 200); // места после всех неудач свободны
});

test('голоса нет — отвечаем сразу и пять секунд его не ищем', async (t) => {
  let now = 1000;
  const s = await setup(t, { now: () => now });
  const { port } = s.worker.address();
  await new Promise((done) => { s.worker.close(done); });
  assert.equal((await s.say({})).status, 503);
  await new Promise((done) => { s.worker.listen(port, '127.0.0.1', done); });
  assert.equal((await s.say({})).status, 503);
  assert.equal(s.asked.length, 0);
  now += 5000;
  assert.equal((await s.say({})).status, 200);
});

test('голос оборвал связь — он на месте, следующую фразу спрашиваем сразу', async (t) => {
  const s = await setup(t, { answer: (asked, res) => res.destroy() });
  assert.equal((await s.say({})).status, 503);
  s.answer = wav;
  assert.equal((await s.say({})).status, 200);
});

test('имени контейнера нет в сети — ждём меньше двух секунд', async (t) => {
  const s = await setup(t);
  const voice = createVoice({ url: 'http://voice-worker.invalid:8790/say' });
  const begin = Date.now();
  const res = Object.assign(new (require('events'))(), { setTimeout() {} });
  assert.deepEqual(await voice.say(Buffer.from(JSON.stringify({ nonce: hex(), name: '', text: 'а' })), res), { status: 503 });
  assert.ok(Date.now() - begin < 2000);
  assert.equal(s.asked.length, 0);
});

test('больше двух сразу не читаем, ушедший телефон место освобождает', async (t) => {
  const waiting = [];
  const s = await setup(t, { answer: (asked, res) => waiting.push(res) });
  let req;
  s.say({}, { req: (r) => { req = r; } }).catch(() => {});
  const second = s.say({});
  await until(() => waiting.length === 2);
  assert.equal((await s.say({})).status, 429);
  req.destroy();
  await until(() => s.left === 1);
  const third = s.say({});
  await until(() => waiting.length === 3);
  waiting.forEach((res) => { if (!res.destroyed) wav(null, res); });
  assert.deepEqual([(await second).status, (await third).status], [200, 200]);
});

test('пока голос молчит, данные эфира принимаются, а сообщений нет в журнале', async (t) => {
  const s = await setup(t, { answer() {} });
  const texts = [s.say({ name: 'Секрет', text: 'тайна' }), s.say({})];
  texts.forEach((x) => x.catch(() => {}));
  await until(() => s.asked.length === 2);
  assert.equal((await request(s.port, s.message('{"k":"meta"}\n', { url: '/v1/telemetry', session: 'efir-0001' }))).status, 200);
  assert.doesNotMatch(s.lines.join('\n'), /Секрет|тайна/);
});

// То же число проверяет приложение: формулы на телефоне и на сервере обязаны совпадать.
test('подпись ответа посчитана как в описании', () => {
  const expected = crypto.createHmac('sha256', 'пароль').update(Buffer.concat([Buffer.from('v1-voice\n0123456789abcdef0123456789abcdef\n'), Buffer.from('RIFFзвук')])).digest('hex');
  assert.equal(voiceSignature('пароль', '0123456789abcdef0123456789abcdef', Buffer.from('RIFFзвук')), expected);
  assert.equal(expected, '6c0e5cad9a4b206bdddca38290bf0df28e8467155a8f5ee93992dd70dcb0418d');
});

test('телефон на связи — голос предупреждают, но не чаще раза в полминуты', async (t) => {
  let clock = 1e6;
  const asked = [];
  const worker = http.createServer((req, res) => { asked.push(req.url); req.resume(); res.writeHead(204); res.end(); });
  const voice = createVoice({ url: `http://127.0.0.1:${await listen(worker)}/say`, now: () => clock });
  t.after(() => { worker.closeAllConnections(); worker.close(); });
  await voice.soon();
  await voice.soon();
  assert.deepEqual(asked, ['/soon']);
  clock += 30_000;
  await voice.soon();
  assert.deepEqual(asked, ['/soon', '/soon']);
});

test('рассказ о наградах доходит, даже если голос молчит', async (t) => {
  const seen = [];
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  const rewards = { poll: async () => ({ nonce: 'n', body: '{}' }) };
  const server = createIngest({ store, rewards, voice: { soon: async () => { seen.push(1); throw new Error('нет голоса'); } } });
  const port = await listen(server);
  t.after(() => { server.closeAllConnections(); server.close(); });
  const got = await request(port, signed(store.getPassword(), 'rewards', 0, '{}', { url: '/v1/rewards' }));
  assert.deepEqual([got.status, seen], [200, [1]]);
});
