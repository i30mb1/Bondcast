const test = require('node:test');
const assert = require('node:assert/strict');
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { homeSignature } = require('./sign');
const { homeAddresses } = require('./home');
const { tempDir, listen, request, signed } = require('./test-util');

const NONCE = '0123456789abcdef0123456789abcdef';

async function setup(t, lanIps = '192.168.31.133') {
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  const server = createIngest({ store, lanIps });
  const port = await listen(server);
  t.after(() => { server.closeAllConnections(); server.close(); });
  const password = store.getPassword();
  const ask = (body = NONCE, opts = {}) =>
    request(port, signed(opts.password || password, opts.session || 'home-check', opts.offset || 0, body, { url: opts.url || '/v1/home' }));
  return { store, password, ask };
}

test('сервер доказывает, что знает пароль, и называет домашние адреса', async (t) => {
  const { password, ask } = await setup(t);
  const res = await ask();
  assert.equal(res.status, 200);
  assert.deepEqual(res.data, { home: ['192.168.31.133'] });
  assert.equal(res.headers['x-bondcast-sign'], homeSignature(password, NONCE, res.text));
  // На другое число — другая подпись: запомнить ответ и повторить его завтра нельзя.
  const other = await ask('f'.repeat(32));
  assert.notEqual(other.headers['x-bondcast-sign'], res.headers['x-bondcast-sign']);
});

// То же число проверяет HomeProofTest в приложении: формулы на телефоне и на сервере обязаны совпадать.
test('подпись ответа посчитана как в описании', () => {
  assert.equal(homeSignature('пароль', NONCE, '{"home":["192.168.31.133"]}'), '9de4462baf7c1e76dd1804b6808b7ed0d220bb121139a9e1722d60e0102990f8');
});

test('без верной подписи сервер о себе ничего не говорит', async (t) => {
  const { ask } = await setup(t);
  const res = await ask(NONCE, { password: 'chuzhoj' });
  assert.deepEqual([res.status, res.text, res.headers['x-bondcast-sign']], [401, '', undefined]);
});

test('подписывает только своё число и только на своём адресе', async (t) => {
  const { store, ask } = await setup(t);
  for (const bad of ['', 'abc', 'z'.repeat(32), `${NONCE}\n`]) assert.equal((await ask(bad)).status, 400, JSON.stringify(bad));
  assert.equal((await ask(NONCE, { session: 'efir-0001' })).status, 400);
  assert.equal((await ask(NONCE, { offset: 5 })).status, 400);
  // Вопрос не должен превратиться в файл эфира.
  assert.equal((await ask(NONCE, { url: '/v1/telemetry' })).status, 400);
  assert.deepEqual(store.list(), []);
});

test('в домашние адреса попадают только домашние', () => {
  assert.deepEqual(homeAddresses(' 192.168.1.5, 10.0.0.2,192.168.1.5,172.31.0.1 '), ['192.168.1.5', '10.0.0.2', '172.31.0.1']);
  assert.deepEqual(homeAddresses('8.8.8.8,172.32.0.1,fe80::1,localhost,192.168.1,192.168.1.999'), []);
  assert.deepEqual(homeAddresses(undefined), []);
  assert.equal(homeAddresses('10.0.0.1,10.0.0.2,10.0.0.3,10.0.0.4,10.0.0.5').length, 4);
});

test('адрес неизвестен — сервер всё равно подтверждает себя', async (t) => {
  const { password, ask } = await setup(t, '');
  const res = await ask();
  assert.deepEqual(res.data, { home: [] });
  assert.equal(res.headers['x-bondcast-sign'], homeSignature(password, NONCE, res.text));
});
