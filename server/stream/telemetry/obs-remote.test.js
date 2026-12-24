// Пульт OBS через сервер: что принимаем с телефона, чем отвечаем и почему подсмотренную команду не повторить.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { createObsRemote } = require('./obs-remote');
const { obsSignature } = require('./sign');
const { tempDir, listen, request, signed } = require('./test-util');

const NONCE = '0123456789abcdef0123456789abcdef';

async function setup(t, seen = { state: 'ready', scene: 'Игра' }) {
  const s = { asked: [], at: 1_000_000 };
  const store = createStore({ dir: tempDir(), freeBytes: async () => 1e12 });
  await store.init();
  const obsRemote = createObsRemote({ now: () => s.at, ask: async (action) => { s.asked.push(action); return seen; } });
  const server = createIngest({ store, obsRemote });
  const port = await listen(server);
  t.after(() => { server.closeAllConnections(); server.close(); });
  s.store = store;
  s.password = store.getPassword();
  s.send = (body, opts = {}) => request(port, signed(opts.password || s.password, opts.session || 'obs-remote', 0,
    typeof body === 'string' ? body : JSON.stringify({ nonce: crypto.randomBytes(16).toString('hex'), ...body }), { url: opts.url || '/v1/obs' }));
  return s;
}

test('состояние OBS приходит с подписью и билетом', async (t) => {
  const s = await setup(t);
  const res = await s.send({ nonce: NONCE, do: 'look' });
  assert.equal(res.status, 200);
  assert.equal(res.headers['x-bondcast-sign'], obsSignature(s.password, NONCE, res.text));
  assert.equal(res.data.scene, 'Игра');
  assert.ok(res.data.ticket);
});

test('команда выполняется по билету и только один раз', async (t) => {
  const s = await setup(t);
  const { data } = await s.send({ do: 'look' });
  const command = { do: 'stream', to: false, ticket: data.ticket };
  const done = await s.send(command);
  assert.equal(done.data.stale, undefined);
  // Билет уже потрачен: эфир второй раз не остановится.
  const again = await s.send(command);
  assert.equal(again.data.stale, true);
  assert.deepEqual(s.asked, [{ do: 'look' }, { do: 'stream', to: false }, { do: 'look' }]);
  // А следующая команда — с билетом из последнего ответа.
  await s.send({ do: 'scene', to: 'Перерыв', ticket: again.data.ticket });
  assert.deepEqual(s.asked.at(-1), { do: 'scene', to: 'Перерыв' });
});

test('перехваченную просьбу второй раз не принимаем', async (t) => {
  const s = await setup(t);
  const look = { nonce: NONCE, do: 'look' };
  assert.equal((await s.send(look)).status, 200);
  const again = await s.send(look);
  assert.deepEqual([again.status, again.text, s.asked.length], [409, '', 1]);
});

test('старый и чужой билет не годится', async (t) => {
  const s = await setup(t);
  const { data } = await s.send({ do: 'look' });
  s.at += 61_000;
  for (const ticket of [data.ticket, '', undefined, data.ticket.replace(/.$/, 'x'), `${s.at}.${'0'.repeat(16)}.${'0'.repeat(64)}`]) {
    assert.equal((await s.send({ do: 'record', to: true, ticket })).data.stale, true, String(ticket));
  }
  assert.ok(s.asked.every((a) => a.do === 'look'));
});

test('без верной подписи до OBS не дойти', async (t) => {
  const s = await setup(t);
  const res = await s.send({ do: 'look' }, { password: 'chuzhoj' });
  assert.deepEqual([res.status, res.text, s.asked.length], [401, '', 0]);
});

test('просим только то, что умеет пульт', async (t) => {
  const s = await setup(t);
  const bad = [
    'не json', 'null', '[]', { nonce: 'abc', do: 'look' }, { do: 'RemoveScene' }, { do: 'constructor' }, { do: 'scene' }, { do: 'scene', to: '' },
    { do: 'scene', to: 'я'.repeat(201) }, { do: 'stream', to: 'да' }, { do: 'look', junk: 'x'.repeat(3000) },
  ];
  for (const body of bad) assert.equal((await s.send(body)).status, 400, JSON.stringify(body).slice(0, 60));
  assert.equal((await s.send({ do: 'look' }, { session: 'efir-0001' })).status, 400);
  // Просьба не должна превратиться в файл эфира.
  assert.equal((await s.send({ do: 'look' }, { url: '/v1/telemetry' })).status, 400);
  assert.deepEqual([s.asked, s.store.list()], [[], []]);
});

test('панель не отвечает — телефон узнаёт об этом', async (t) => {
  const s = await setup(t, null);
  assert.equal((await s.send({ do: 'look' })).data.state, 'panel');
});

// То же число проверяет ObsServerProofTest в приложении: формулы на телефоне и на сервере обязаны совпадать.
test('подпись ответа посчитана как в описании', () => {
  assert.equal(obsSignature('пароль', NONCE, '{"state":"closed"}'), 'eb597d6267599075458daa69df766d29627557fd05135379825798c6a88acd11');
});
