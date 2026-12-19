const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('http');
const { createTelemetry, parseSrtlaLine, streamHash } = require('./telemetry');

const listen = (server) => new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server.address().port)));

// Поддельный контейнер telemetry: запоминает, что ему прислали.
async function setup(t, { streams = [], answer } = {}) {
  const got = [];
  const server = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const text = Buffer.concat(chunks).toString();
      got.push({ method: req.method, url: req.url, body: text ? JSON.parse(text) : null });
      const reply = answer ? answer(req) : { ok: true };
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(reply));
    });
  });
  const port = await listen(server);
  const state = { streams, t: 1e12 };
  const logs = [];
  const telemetry = createTelemetry({
    baseUrl: `http://127.0.0.1:${port}`,
    fetchStreams: async () => state.streams,
    now: () => state.t,
    log: (level, message) => logs.push(`${level} ${message}`),
    tickMs: 1e6,
  });
  t.after(() => { telemetry.close(); server.closeAllConnections(); server.close(); });
  return { telemetry, state, got, logs, server };
}

test('события srtla_rec — из настоящих строк его лога', () => {
  const at = '[2026-12-19 11:44:44.993] [info] ';
  assert.deepEqual(parseSrtlaLine(`${at}[172.18.0.1:54018] [Group: 0x560c29d30380] Connection registration`), { e: 'srtla_reg', p: 54018 });
  assert.deepEqual(parseSrtlaLine(`${at}[172.18.0.1:54018] [Group: 0x560c29d30380] Connection removed (timed out)`), { e: 'srtla_timeout', p: 54018 });
  assert.deepEqual(parseSrtlaLine(`${at}[10.0.0.5:1] [Group: 0x1] Connection registration failed: Max group conns reached`), { e: 'srtla_fail', p: 1 });
  assert.deepEqual(parseSrtlaLine(`${at}[Group: 0x560c29d30380] Group removed (no connections)`), { e: 'srtla_gone' });
  assert.equal(parseSrtlaLine(`${at}[1.2.3.4:5] [Group: 0x1] Connection stats: BW: 1.00 kbits/s`), null);
  assert.equal(parseSrtlaLine(`${at}srtla_rec is now running`), null);
});

test('отпечаток — как в описании формата', () => {
  assert.equal(streamHash('test'), '9f86d081');
});

test('нет эфира — ничего не шлём и SRS не спрашиваем', async (t) => {
  const { telemetry, got } = await setup(t);
  await telemetry.tick();
  assert.equal(got.length, 0);
});

test('раз в секунду: отпечаток вместо имени, скорость за секунду, статистика SRT один раз', async (t) => {
  const { telemetry, state, got } = await setup(t, { streams: [{ name: 'test', cid: 'abc', recvBytes: 0 }] });
  telemetry.noteStreams(state.streams);
  await telemetry.tick();
  telemetry.noteSrt({ cid: 'abc', recv: 4000, loss: 12, retrans: 10, drop: 2 });
  telemetry.noteSrt({ cid: 'чужой', recv: 1, loss: 0, retrans: 0, drop: 0 });
  telemetry.noteSrtlaLine('[x] [info] [9.9.9.9:77] [Group: 0x1] Connection removed (timed out)');
  state.t += 1000;
  state.streams = [{ name: 'test', cid: 'abc', recvBytes: 500000 }];
  await telemetry.tick();
  state.t += 1000; // счётчик SRS ещё не обновился
  await telemetry.tick();
  const rows = got.map((g) => g.body.rows);
  assert.deepEqual(rows[0], [{ k: 'srv', t: 1e12, live: [{ s: '9f86d081', kb: null }] }]);
  assert.deepEqual(rows[1], [
    { k: 'e', t: 1e12, e: 'srtla_timeout', p: 77 },
    { k: 'srv', t: 1e12 + 1000, live: [{ s: '9f86d081', kb: 4000, srt: { recv: 4000, loss: 12, ret: 10, drop: 2 } }] },
  ]);
  assert.deepEqual(rows[2][0].live, [{ s: '9f86d081', kb: 4000 }]);
  assert.doesNotMatch(JSON.stringify(got), /"test"|9\.9\.9\.9/);
});

test('чужие регистрации на открытом порту не заполняют диск', async (t) => {
  const { telemetry, state, got } = await setup(t);
  for (let s = 0; s < 120; s++) {
    for (let i = 0; i < 10; i++) telemetry.noteSrtlaLine(`[x] [info] [9.9.9.9:${i}] [Group: 0x1] Connection registration`);
    state.t += 1000;
    await telemetry.tick();
  }
  const rows = got.flatMap((g) => g.body.rows).length;
  assert.ok(rows >= 60 && rows <= 180, `строк ${rows}`);
});

test('сервис лежит: одна строка в логе, пауза, пароля нет, а панель живёт', async (t) => {
  const { telemetry, state, logs, server } = await setup(t, { streams: [{ name: 'a', recvBytes: 1 }] });
  server.close();
  server.closeAllConnections();
  telemetry.noteStreams(state.streams);
  await telemetry.tick();
  await telemetry.tick();
  assert.equal(await telemetry.getPassword(), null);
  assert.equal(logs.length, 1);
  assert.match(logs[0], /^warn/);
});

test('пароль для QR', async (t) => {
  const { telemetry } = await setup(t, { answer: () => ({ password: 'abcd2345' }) });
  assert.equal(await telemetry.getPassword(), 'abcd2345');
});

test('сервис лежит — код для телефона не ждёт его каждый раз', async (t) => {
  let calls = 0;
  const { telemetry, state } = await setup(t, { answer: () => { calls += 1; return calls > 1 ? { password: 'abcd2345' } : undefined; } });
  assert.equal(await telemetry.getPassword(), null);
  assert.equal(await telemetry.getPassword(), null);
  assert.equal(calls, 1);
  state.t += 11000;
  assert.equal(await telemetry.getPassword(), 'abcd2345');
});
