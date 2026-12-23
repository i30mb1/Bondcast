// Карточка «Сейчас» читает эфиры телефона у сервиса телеметрии: список и живой поток.
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const { createTelemetry } = require('./telemetry');

async function setup(t, handler) {
  const server = http.createServer(handler);
  await new Promise((r) => { server.listen(0, '127.0.0.1', r); });
  const telemetry = createTelemetry({ baseUrl: `http://127.0.0.1:${server.address().port}`, fetchStreams: async () => [] });
  t.after(() => { telemetry.close(); server.closeAllConnections(); server.close(); });
  return { telemetry, server };
}

test('живой поток: порция из двух кусков собирается, битая не мешает, конец замечен', async (t) => {
  let asked;
  const { telemetry } = await setup(t, async (req, res) => {
    asked = req.url;
    res.write('data: {"n":');
    await new Promise((r) => { setTimeout(r, 20); });
    res.write('1}\n\ndata: мусор\n\n: пинг\n\n');
    res.end('data: {"n":2}\n\n');
  });
  const parts = [];
  await new Promise((end) => { telemetry.follow('a:b', '10:20', (p) => parts.push(p.n), end); });
  assert.deepEqual(parts, [1, 2]);
  assert.equal(asked, '/sessions/a%3Ab/live?from=10%3A20');
});

test('хватит — значит хватит: после отписки ни порций, ни «конца»', async (t) => {
  const { telemetry } = await setup(t, (req, res) => { res.write('data: {"n":1}\n\n'); });
  let ended = 0;
  await new Promise((first) => { const stop = telemetry.follow('a', '0', () => { stop(); first(); }, () => { ended += 1; }); });
  await new Promise((r) => { setTimeout(r, 50); });
  assert.equal(ended, 0);
});

test('список эфиров; сервис лежит — null, а не ошибка', async (t) => {
  const { telemetry, server } = await setup(t, (req, res) => { res.setHeader('Content-Type', 'application/json'); res.end('{"sessions":[{"id":"a"}]}'); });
  assert.deepEqual(await telemetry.overview(), [{ id: 'a' }]);
  server.closeAllConnections();
  await new Promise((r) => { server.close(r); });
  assert.equal(await telemetry.overview(), null);
  assert.equal(await telemetry.overview(), null);
});
