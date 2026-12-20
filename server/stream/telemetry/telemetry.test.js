const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const net = require('net');
const path = require('path');
const http = require('http');
const { createStore } = require('./store');
const { createIngest, MAX_BODY } = require('./ingest');
const { createApi } = require('./api');
const { createRecorder, cleanName } = require('./recorder');
const { createTimeline } = require('./timeline');
const { createFlvParser } = require('./flv');
const { standardHevc } = require('./hevc-tag');
const { createColumns, createServerColumns } = require('./columns');
const { generatePassword, signature, streamHash, PASSWORD_ALPHABET } = require('./sign');
const { tempDir, listen, request, signed } = require('./test-util');

const ID = 'efir-0001';
const line = (o) => `${JSON.stringify(o)}\n`;

async function setup(t, { limits, freeBytes = async () => 1e12, now, dir = tempDir(), ingest = {} } = {}) {
  const store = createStore({ dir, limits, freeBytes, ...(now ? { now } : {}) });
  await store.init();
  const server = createIngest({ store, ...(now ? { now } : {}), ...ingest });
  const port = await listen(server);
  t.after(() => { server.closeAllConnections(); server.close(); });
  const password = store.getPassword();
  const send = (id, offset, body, opts) => request(port, signed(password, id, offset, body, opts));
  const file = (id = ID) => fs.readFileSync(path.join(dir, 'sessions', `${id}.jsonl`), 'utf8');
  return { dir, store, server, port, password, send, file };
}

test('подпись совпадает с посчитанной по описанию вручную', () => {
  const crypto = require('crypto');
  const body = Buffer.from('{"k":"meta"}\n');
  const expected = crypto.createHmac('sha256', 'пароль').update(Buffer.concat([Buffer.from('v1\nefir-0001\n0\n1700000000000\n'), body])).digest('hex');
  assert.equal(signature('пароль', { session: ID, offset: '0', time: '1700000000000' }, body).toString('hex'), expected);
  assert.equal(streamHash('test'), '9f86d081');
});

test('пароль случайный, без похожих знаков и переживает перезапуск', async (t) => {
  assert.notEqual(generatePassword(), generatePassword());
  assert.match(generatePassword(), new RegExp(`^[${PASSWORD_ALPHABET}]{16}$`));
  assert.doesNotMatch(PASSWORD_ALPHABET, /[01oli]/);
  const { dir, password } = await setup(t);
  assert.equal(fs.readFileSync(path.join(dir, 'password.txt'), 'utf8'), password);
  assert.equal(createStore({ dir }).getPassword(), password);
});

test('куски ложатся подряд, повтор не дублируется, дырка возвращает размер', async (t) => {
  const { send, file } = await setup(t);
  const a = line({ k: 'meta', v: 1, t: 1000, app: '1.0' });
  const b = line({ k: 's', t: 2000, br: 3000 });
  assert.deepEqual((await send(ID, 0, a)).data, { size: a.length });
  assert.deepEqual((await send(ID, a.length, b)).data, { size: a.length + b.length });
  // Ответ потерялся, телефон шлёт то же самое.
  const again = await send(ID, 0, a);
  assert.equal(again.status, 200);
  assert.equal(again.data.size, a.length + b.length);
  const hole = await send(ID, 5000, b);
  assert.equal(hole.status, 409);
  assert.equal(hole.data.size, a.length + b.length);
  // Кусок, который лишь частично уже лежит, — тоже 409: дальше телефон режет сам.
  assert.equal((await send(ID, a.length, b + b)).status, 409);
  assert.equal(file(), a + b);
});

test('неизвестный эфир с середины: 409 с нулём и ни одного файла', async (t) => {
  const { send, dir } = await setup(t);
  const res = await send('novyj-efir', 100, 'x\n');
  assert.deepEqual([res.status, res.data], [409, { size: 0 }]);
  assert.deepEqual(fs.readdirSync(path.join(dir, 'sessions')), []);
});

test('чужая подпись: 401, ничего не записано и ничего не рассказано', async (t) => {
  const { port, dir, password } = await setup(t);
  const bad = await request(port, signed('не тот пароль', ID, 0, 'x\n'));
  assert.deepEqual([bad.status, bad.text], [401, '']);
  // Подписано верно, но подменили смещение, время или тело.
  for (const patch of [{ 'X-Bondcast-Offset': '1' }, { 'X-Bondcast-Time': '5' }, { 'X-Bondcast-Session': 'efir-0002' }]) {
    const req = signed(password, ID, 0, 'x\n');
    Object.assign(req.headers, patch);
    assert.equal((await request(port, req)).status, 401);
  }
  const req = signed(password, ID, 0, 'x\n');
  req.body = Buffer.from('y\n');
  assert.equal((await request(port, req)).status, 401);
  assert.deepEqual(fs.readdirSync(path.join(dir, 'sessions')), []);
});

test('мусор в заголовках — 400, путь из id не собрать', async (t) => {
  const { port, password, dir } = await setup(t);
  for (const id of ['../../etc/passwd', 'EFIR-0001', 'short', 'a'.repeat(41), 'efir.0001', 'efir/0001', '']) {
    const req = signed(password, id, 0, 'x\n');
    assert.equal((await request(port, req)).status, 400, id);
  }
  for (const offset of ['-1', '1.5', '0x10', '1e3', '', '9'.repeat(16)]) {
    assert.equal((await request(port, signed(password, ID, offset, 'x\n'))).status, 400, offset);
  }
  assert.equal((await request(port, { method: 'POST', url: '/v1/telemetry' })).status, 400);
  assert.equal((await request(port, signed(password, ID, 0, ''))).status, 400);
  assert.equal((await request(port, signed(password, 'ping-check', 0, 'x\n'))).status, 400);
  assert.deepEqual(fs.readdirSync(path.join(dir, 'sessions')), []);
});

test('посторонние адреса — пустой 404', async (t) => {
  const { port } = await setup(t);
  for (const [method, url] of [['GET', '/'], ['GET', '/v1/telemetry'], ['GET', '/overview'], ['GET', '/password'], ['POST', '/v1/telemetry/../x'], ['PUT', '/v1/ping']]) {
    const res = await request(port, { method, url });
    assert.deepEqual([res.status, res.text], [404, ''], url);
  }
});

test('проверка связи', async (t) => {
  const { port, password, dir } = await setup(t);
  const ok = await request(port, signed(password, 'ping-check', 0, '', { url: '/v1/ping' }));
  assert.deepEqual([ok.status, ok.data], [200, { ok: true }]);
  assert.equal((await request(port, signed('другой', 'ping-check', 0, '', { url: '/v1/ping' }))).status, 401);
  assert.deepEqual(fs.readdirSync(path.join(dir, 'sessions')), []);
});

test('предел куска: ровно 256 КБ проходит, больше — 413, и ответ доходит', async (t) => {
  const { send, port, password } = await setup(t);
  assert.equal((await send(ID, 0, 'x'.repeat(MAX_BODY))).status, 200);
  assert.equal((await send(ID, MAX_BODY, 'x'.repeat(MAX_BODY + 1))).status, 413);
  // Без Content-Length предел считается по мере приёма.
  const req = signed(password, ID, MAX_BODY, 'x'.repeat(MAX_BODY + 1));
  delete req.headers['Content-Length'];
  req.headers['Transfer-Encoding'] = 'chunked';
  assert.equal((await request(port, req)).status, 413);
});

test('предел одного эфира — 413, свободного места — 507', async (t) => {
  let free = 1e12;
  let clock = 1e12;
  const { send } = await setup(t, { limits: { session: 100, minFree: 1000 }, freeBytes: async () => free, now: () => (clock += 6000) });
  assert.equal((await send(ID, 0, 'x'.repeat(90))).status, 200);
  assert.equal((await send(ID, 90, 'x'.repeat(20))).status, 413);
  free = 1050;
  assert.equal((await send('efir-0002', 0, 'x'.repeat(60))).status, 507);
  // Уже принятое подтверждаем и без места: писать там нечего.
  assert.equal((await send(ID, 0, 'x'.repeat(90))).status, 200);
});

test('общий предел: старые эфиры уходят первыми, идущий остаётся', async (t) => {
  let clock = 1e12;
  const { send, store } = await setup(t, { limits: { total: 350 }, now: () => clock });
  const end = line({ k: 'e', t: 5, e: 'end' });
  const ended = 'x'.repeat(99 - end.length) + '\n' + end;
  for (const id of ['staryj-01', 'staryj-02']) {
    assert.equal((await send(id, 0, ended)).status, 200);
    clock += 1000;
  }
  assert.equal((await send('idushij-1', 0, 'x'.repeat(100))).status, 200);
  assert.equal((await send('novyj-001', 0, 'x'.repeat(100))).status, 200);
  assert.deepEqual(store.list().map((s) => s.id).sort(), ['idushij-1', 'novyj-001', 'staryj-02']);
  assert.equal((await send('novyj-002', 0, 'x'.repeat(100))).status, 200);
  // Остались только идущие — стирать нечего.
  assert.equal((await send('novyj-003', 0, 'x'.repeat(100))).status, 507);
  assert.deepEqual(store.list().map((s) => s.id).sort(), ['idushij-1', 'novyj-001', 'novyj-002']);
  assert.equal(store.usage().used, 300);
});

test('одновременные куски одного эфира не перемешиваются', async (t) => {
  const { send, file } = await setup(t);
  const chunks = Array.from({ length: 8 }, (_, i) => `${String(i).repeat(20000)}\n`);
  const whole = chunks.join('');
  // Каждый кусок шлём сразу трижды, вразнобой; кто не попал в очередь — повторяет, как телефон.
  const deliver = async (i) => {
    const offset = i * 20001;
    for (let n = 0; n < 200; n++) {
      const res = await send(ID, offset, chunks[i]);
      if (res.status === 200) return;
      assert.ok(res.status === 409 || res.status === 429, String(res.status));
      await new Promise((r) => setTimeout(r, 20));
    }
    assert.fail('кусок так и не принят');
  };
  await Promise.all([7, 3, 0, 5, 1, 6, 2, 4, 0, 1, 2, 3, 4, 5, 6, 7, 3, 2].map(deliver));
  assert.equal(file(), whole);
});

test('перезапуск: размер, сведения и недописанная строка на месте', async (t) => {
  const { send, dir, store } = await setup(t);
  const meta = line({ k: 'meta', t: 1000, app: '1.0.6', model: 'A024', stream: '9f86d081', extra: 'нет' });
  const half = '{"k":"e","t":9000,';
  await send(ID, 0, meta + half, { time: Date.now() - 7000 });
  // Падение контейнера: сведения могли не дописаться.
  for (const lost of [false, true]) {
    if (lost) fs.rmSync(path.join(dir, 'sessions', `${ID}.json`));
    const next = createStore({ dir, freeBytes: async () => 1e12 });
    await next.init();
    const [s] = next.list();
    assert.equal(s.model, 'A024');
    assert.equal(s.extra, undefined);
    assert.equal(s.size, Buffer.byteLength(meta + half));
    assert.equal(s.ended, false);
    if (!lost) assert.ok(Math.abs(s.clock - 7000) < 1500);
    if (lost) {
      const rest = '"e":"end"}\n';
      const offset = Buffer.byteLength(meta + half);
      assert.equal((await next.append({ id: ID, offset, sentAt: 0, receivedAt: 1, body: Buffer.from(rest), from: '' })).status, 200);
      assert.equal(next.get(ID).ended, true);
    }
  }
  assert.ok(store);
});

test('сдвиг часов — по самой быстрой доставке', async (t) => {
  let clock = 1e12;
  const { send, store } = await setup(t, { now: () => clock });
  const row = line({ k: 's', t: 1e12 - 5000 });
  let offset = 0;
  for (const delay of [900, 80, 3000]) {
    clock += 1000;
    await send(ID, offset, row, { time: clock - 5000 - delay });
    offset += row.length;
  }
  assert.equal(store.get(ID).clock, 5080);
});

test('старый эфир, досланный позже, не считается идущим', async (t) => {
  const at = 1e12;
  const { send, store } = await setup(t, { now: () => at });
  await send(ID, 0, line({ k: 's', t: at - 3600 * 1000 }), { time: at });
  assert.equal(store.get(ID).live, false);
  await send('fresh-session', 0, line({ k: 's', t: at - 2000 }), { time: at });
  assert.equal(store.get('fresh-session').live, true);
});

test('мусор внутри подписанного файла не роняет разбор', async (t) => {
  const { send, store } = await setup(t);
  const junk = ['не json', '[]', 'null', '42', '{"k":"s"}', '{"k":"s","t":"x"}', '{"k":"s","t":5,"links":"x"}', '{"k":"s","t":6,"links":[null,{"id":"a"},{"id":1,"kb":"1e9"}]}', '{"k":"e","t":7}', '\u0000\u0001', '{"k":"meta","model":{"a":1},"stream":[1]}'].join('\n');
  assert.equal((await send(ID, 0, `${junk}\n`)).status, 200);
  assert.equal((await send(ID, Buffer.byteLength(junk) + 1, Buffer.alloc(200000, 0xff))).status, 200);
  const api = createApi({ store, recorder: { state: () => ({}), list: async () => [] } });
  const port = await listen(api);
  t.after(() => api.close());
  const res = await request(port, { url: `/sessions/${ID}` });
  assert.equal(res.status, 200);
  assert.deepEqual(res.data.phone.t, [5, 6]);
  assert.deepEqual(res.data.phone.links[0].kb, [null, null]);
});

test('сырой мусор в сокет не роняет приём', async (t) => {
  const { port, send } = await setup(t);
  for (const junk of ['\x00\xff\x16\x03\x01garbage\r\n\r\n', 'GET / HTTP/9.9\r\n\r\n', `POST /v1/telemetry HTTP/1.1\r\nX: ${'a'.repeat(20000)}\r\n\r\n`, 'POST /v1/telemetry HTTP/1.1\r\nHost: x\r\nContent-Length: 50\r\n\r\nобрыв']) {
    await new Promise((resolve) => {
      const s = net.connect(port, '127.0.0.1', () => { s.write(junk, 'latin1'); setTimeout(() => s.destroy(), 50); });
      s.on('close', resolve);
      s.on('error', () => {});
    });
  }
  assert.equal((await send(ID, 0, 'x\n')).status, 200);
});

test('частота: чужие подписи упираются в 429, верная проходит', async (t) => {
  const { port, send } = await setup(t, { ingest: { rates: { failure: { rate: 0.01, burst: 3 }, session: { rate: 0.01, burst: 2 } } } });
  const codes = [];
  for (let i = 0; i < 5; i++) codes.push((await request(port, signed('мимо', ID, 0, 'x\n'))).status);
  assert.deepEqual(codes, [401, 401, 401, 429, 429]);
  assert.equal((await send(ID, 0, 'x\n')).status, 200);
  assert.equal((await send(ID, 2, 'x\n')).status, 200);
  assert.equal((await send(ID, 4, 'x\n')).status, 429);
});

test('молчащие соединения не закрывают дверь стримеру', async (t) => {
  const { port, send } = await setup(t, { ingest: { maxConnections: 5 } });
  const idle = [];
  for (let i = 0; i < 12; i++) idle.push(await new Promise((resolve) => { const s = net.connect(port, '127.0.0.1', () => resolve(s)); s.resume(); s.on('error', () => {}); }));
  assert.equal((await send(ID, 0, 'x\n')).status, 200);
  await new Promise((r) => setTimeout(r, 50));
  assert.ok(idle.filter((s) => !s.destroyed).length <= 5);
  idle.forEach((s) => s.destroy());
});

// --- Столбцы -----------------------------------------------------------------------

test('сети появляются и исчезают, столбцы остаются одной длины', () => {
  const c = createColumns();
  c.push({ k: 's', t: 1, ph: 'live', br: 1, links: [{ id: 1, n: 'WIFI', a: true, kb: 10 }] });
  c.push({ k: 's', t: 2, ph: 'retry', links: [{ id: 1, kb: 11, a: false }, { id: 2, n: 'CELL', kb: 5 }] });
  c.push({ k: 's', t: 3, links: [{ id: 2, kb: 6 }] });
  c.push({ k: 'неизвестное', t: 4 });
  c.push({ k: 'e', t: 4, e: 'abr', from: 3000, to: 2000, m: 'потери', secret: 'x' });
  const out = c.take();
  assert.deepEqual(out.links.map((l) => [l.n, l.no, l.kb, l.up]), [['WIFI', 1, [10, 11, null], [1, 0, null]], ['CELL', 1, [null, 5, 6], [null, 1, 1]]]);
  assert.deepEqual(out.ph, [1, 2, null]);
  assert.deepEqual(out.br, [1, null, null]);
  assert.deepEqual(out.events, [{ t: 4, e: 'abr', from: 3000, to: 2000, m: 'потери' }]);
});

test('вернувшаяся сеть продолжает свою линию, сколько бы раз ни пропадала', () => {
  const c = createColumns();
  const cell = { id: 2, n: 'CELLULAR', kb: 5 };
  let t = 0;
  for (let k = 0; k < 20; k++) {
    c.push({ k: 's', t: ++t, links: [cell, { id: 10 + k, n: 'WIFI', kb: k }] });
    c.push({ k: 's', t: ++t, links: [cell] });
    if (k === 9) assert.equal(c.take().links.length, 2); // порции живого эфира
  }
  const { links } = c.take();
  assert.deepEqual(links.map((l) => [l.n, l.no]), [['CELLULAR', 1], ['WIFI', 1]]);
  assert.deepEqual(links[1].kb.slice(-4), [18, null, 19, null]);
});

test('две сети одного вида не меняются местами, когда первая пропала', () => {
  const c = createColumns();
  c.push({ k: 's', t: 1, links: [{ id: 1, n: 'RELAY', kb: 100 }, { id: 2, n: 'RELAY', kb: 200 }] });
  c.take();
  c.push({ k: 's', t: 2, links: [{ id: 2, n: 'RELAY', kb: 201 }] });
  c.push({ k: 's', t: 3, links: [{ id: 2, n: 'RELAY', kb: 202 }, { id: 3, n: 'RELAY', kb: 101 }] });
  assert.deepEqual(c.take().links.map((l) => [l.no, l.kb]).sort(), [[1, [null, 101]], [2, [201, 202]]]);
});

test('очень длинный эфир сворачивается, худшие значения остаются', () => {
  const c = createColumns({ maxRows: 50 });
  for (let i = 1; i <= 1000; i++) c.push({ k: 's', t: i * 1000, ph: i === 500 ? 'retry' : 'live', br: i === 777 ? 100 : 4000, rtt: i === 333 ? 2500 : 40, links: [{ id: 1, kb: 1 }] });
  const out = c.take();
  assert.ok(out.t.length < 100);
  assert.equal(Math.max(...out.rtt), 2500);
  assert.equal(Math.min(...out.br), 100);
  assert.ok(out.ph.includes(2));
  assert.equal(out.links[0].kb.length, out.t.length);
});

test('строки сервера: только свой поток', () => {
  const c = createServerColumns('aaaaaaaa');
  c.push({ k: 'srv', t: 1, live: [{ s: 'aaaaaaaa', kb: 100, srt: { recv: 5, loss: 1, ret: 1, drop: 0 } }, { s: 'bbbbbbbb', kb: 7 }] });
  c.push({ k: 'srv', t: 2, live: [{ s: 'bbbbbbbb', kb: 8 }] });
  c.push({ k: 'e', t: 3, e: 'srtla_timeout', p: 54018 });
  const out = c.take();
  assert.deepEqual([out.t, out.kb, out.srt.recv], [[1], [100], [5]]);
  assert.deepEqual(out.events, [{ t: 3, e: 'srtla_timeout', src: 'server', p: 54018 }]);
});

// --- Внутренний слушатель ------------------------------------------------------------

async function setupApi(t) {
  const ctx = await setup(t);
  const recorder = createRecorder({ dir: ctx.dir, srsApi: 'http://127.0.0.1:1', srsHttp: 'http://127.0.0.1:1', freeSpace: async () => 1e12, options: { tickMs: 1e6 } });
  const api = createApi({ store: ctx.store, recorder });
  const apiPort = await listen(api);
  t.after(async () => { await recorder.close(); api.closeAllConnections(); api.close(); });
  return { ...ctx, recorder, apiPort };
}

test('данные эфира вместе с серверными и живое продолжение с курсора', async (t) => {
  const { send, apiPort } = await setupApi(t);
  const base = Date.now() - 3000;
  const post = (rows) => request(apiPort, { method: 'POST', url: '/server', body: JSON.stringify({ rows }) });
  const first = line({ k: 'meta', t: base, stream: 'aaaaaaaa' }) + line({ k: 's', t: base, br: 1 });
  await send(ID, 0, first);
  await post([{ k: 'srv', t: base + 100, live: [{ s: 'aaaaaaaa', kb: 50 }] }]);
  const { data } = await request(apiPort, { url: `/sessions/${ID}` });
  assert.deepEqual([data.phone.t, data.server.kb], [[base], [50]]);

  const got = [];
  const req = http.get({ host: '127.0.0.1', port: apiPort, path: `/sessions/${ID}/live?from=${data.cursor}`, agent: false }, (res) => {
    res.on('data', (c) => got.push(...c.toString().split('\n').filter((l) => l.startsWith('data: ')).map((l) => JSON.parse(l.slice(6)))));
  });
  req.on('error', () => {});
  await send(ID, first.length, line({ k: 's', t: base + 1000, br: 2 }) + '{"k":"s","t":');
  await post([{ k: 'srv', t: base + 1100, live: [{ s: 'aaaaaaaa', kb: 60 }] }]);
  await new Promise((r) => setTimeout(r, 2300));
  req.destroy();
  assert.deepEqual(got.flatMap((p) => p.phone.t), [base + 1000]);
  assert.deepEqual(got.flatMap((p) => p.server.kb), [60]);
});

test('удаление: идущий эфир нельзя, законченный можно', async (t) => {
  const { send, apiPort, dir } = await setupApi(t);
  await send(ID, 0, line({ k: 's', t: Date.now() }));
  assert.equal((await request(apiPort, { method: 'DELETE', url: `/sessions/${ID}` })).status, 409);
  await send('efir-0002', 0, line({ k: 's', t: Date.now() }) + line({ k: 'e', t: Date.now(), e: 'end' }));
  assert.equal((await request(apiPort, { method: 'DELETE', url: '/sessions/efir-0002' })).status, 200);
  assert.equal(fs.existsSync(path.join(dir, 'sessions', 'efir-0002.jsonl')), false);
  for (const url of ['/sessions/..%2F..%2Fpassword', '/videos/..%2Fpassword.txt', '/videos/nope.flv', '/sessions/net-takogo']) {
    assert.equal((await request(apiPort, { url })).status, 404, url);
  }
});

// --- Видео ---------------------------------------------------------------------------

function tag(type, ts, size = 20) {
  const b = Buffer.alloc(11 + size + 4);
  b[0] = type;
  b.writeUIntBE(size, 1, 3);
  b.writeUIntBE(ts & 0xffffff, 4, 3);
  b[7] = ts >>> 24;
  b.writeUInt32BE(11 + size, 11 + size);
  return b;
}
const FLV_HEAD = Buffer.from([0x46, 0x4c, 0x56, 1, 5, 0, 0, 0, 9, 0, 0, 0, 0]);

test('FLV режется на целые теги при любой нарезке', () => {
  const src = Buffer.concat([FLV_HEAD, tag(18, 0), tag(9, 0x01020304, 300), tag(8, 40)]);
  for (const step of [1, 7, 64, 1000]) {
    const out = [];
    const times = [];
    const feed = createFlvParser({ onHeader: (h) => out.push(Buffer.from(h)), onTag: ({ ts, data }) => { times.push(ts); out.push(Buffer.from(data)); } });
    for (let i = 0; i < src.length; i += step) feed(src.subarray(i, i + step));
    assert.deepEqual(Buffer.concat(out), src);
    assert.deepEqual(times, [0, 0x01020304, 40]);
  }
  assert.throws(() => createFlvParser({ onHeader() {}, onTag() {} })(Buffer.from('<html>не то</html>')));
});

async function setupRecorder(t, { options = {}, free = async () => 1e12, name = 'мой/поток', names = [name], tracks = { audio: true, video: true } } = {}) {
  const dir = tempDir();
  const viewers = [];
  let live = [name];
  const srs = http.createServer((req, res) => {
    if (req.url.startsWith('/api/')) res.end(JSON.stringify({ streams: [...live, `${name}_enh`].map((n) => ({ app: 'live', name: n, publish: { active: true }, audio: tracks.audio ? { codec: 'AAC' } : null, video: tracks.video ? { codec: 'HEVC' } : null })) }));
    else {
      assert.ok(names.some((n) => decodeURIComponent(req.url) === `/live/${n}.flv`), req.url);
      res.writeHead(200);
      res.write(FLV_HEAD);
      viewers.push(res);
    }
  });
  const base = `http://127.0.0.1:${await listen(srs)}`;
  const make = () => createRecorder({ dir, srsApi: base, srsHttp: base, freeSpace: free, options: { tickMs: 30, retryMs: 30, ...options } });
  const recorder = make();
  t.after(async () => { await recorder.close(); srs.closeAllConnections(); srs.close(); });
  const until = async (check) => { for (let i = 0; i < 200; i++) { if (await check()) return; await new Promise((r) => setTimeout(r, 10)); } assert.fail('не дождались'); };
  return { dir, recorder, make, viewers, until, tracks, setLive: (v) => { live = v; } };
}

test('запись: выключена сама по себе, переподключение — новый файл, состояние переживает перезапуск', async (t) => {
  const { recorder, make, viewers, until, dir } = await setupRecorder(t);
  await new Promise((r) => setTimeout(r, 80));
  assert.equal(viewers.length, 0);
  await recorder.setOn(true);
  await until(() => viewers.length === 1);
  const at = Date.now();
  viewers[0].write(Buffer.concat([tag(9, 60000), tag(8, 60010), tag(9, 61000), tag(9, 62000).subarray(0, 9)]));
  await until(async () => (await recorder.list())[0]?.durationMs === 1000);
  viewers[0].end();
  await until(() => viewers.length === 2);
  viewers[1].write(tag(9, 5));
  await until(async () => (await recorder.list()).length === 2);
  const done = (await recorder.list()).find((v) => !v.active);
  assert.match(done.file, /^_{9}-\d{4}-\d\d-\d\d_\d\d-\d\d-\d\d\.flv$/);
  // Последний кадр (61000) пришёл «сейчас», значит начало файла — секундой раньше.
  assert.ok(Math.abs(done.startedAt - (at - 1000)) < 300, String(done.startedAt - at));
  assert.equal(done.size, FLV_HEAD.length + 3 * 35, 'недописанный кадр в файл не попал');
  const times = [];
  createFlvParser({ onHeader() {}, onTag: ({ ts }) => times.push(ts) })(fs.readFileSync(path.join(dir, 'video', done.file)));
  assert.deepEqual(times, [0, 10, 1000], 'время в файле — от его начала');
  const other = make();
  assert.equal(other.state().on, true);
  await other.close();
  await recorder.setOn(false);
  assert.equal(recorder.state().active, 0);
  assert.equal(await recorder.remove(done.file), true);
  assert.equal(await recorder.remove('../password.txt'), false);
  assert.equal(fs.readdirSync(path.join(dir, 'video')).some((f) => f.replace(/\.\w+$/, '') === done.file.slice(0, -4)), false);
});

test('запись: два потока с одинаковым после очистки именем — два файла', async (t) => {
  const { recorder, viewers, until, setLive, dir } = await setupRecorder(t, { name: 'мама', names: ['мама', 'папа'] });
  setLive(['мама', 'папа']);
  await recorder.setOn(true);
  await until(() => viewers.length === 2);
  viewers.forEach((v) => v.write(tag(9, 40)));
  await until(async () => (await recorder.list()).filter((v) => v.size > 0 && v.active).length === 2);
  assert.equal(fs.readdirSync(path.join(dir, 'video')).filter((f) => f.endsWith('.flv')).length, 2);
});

test('запись: время в потоке скачет — файлы не плодятся', async (t) => {
  const { recorder, viewers, until } = await setupRecorder(t, { options: { retryMs: 300 } });
  await recorder.setOn(true);
  let seen = 0;
  const bad = setInterval(() => { for (; seen < viewers.length; seen++) viewers[seen].write(Buffer.concat([tag(8, 50_000_000), tag(9, 0), tag(9, 40)])); }, 2);
  t.after(() => clearInterval(bad));
  await until(() => viewers.length >= 2);
  await new Promise((r) => setTimeout(r, 700));
  assert.ok(viewers.length <= 5, `подключений ${viewers.length}`);
});

// Описание кодека: H.264 и AAC, как их отдаёт SRS.
const config = (type, ts) => { const b = tag(type, ts); b[11] = type === 9 ? 0x17 : 0xaf; return b; };

async function recordedTimes(recorder, dir) {
  await recorder.setOn(false);
  const times = [];
  const [{ file }] = await recorder.list();
  createFlvParser({ onHeader() {}, onTag: ({ ts }) => times.push(ts) })(fs.readFileSync(path.join(dir, 'video', file)));
  return times;
}

test('запись: пришли посреди эфира — время от первого кадра, а не от начала эфира', async (t) => {
  const { recorder, viewers, until, dir } = await setupRecorder(t);
  await recorder.setOn(true);
  await until(() => viewers.length === 1);
  viewers[0].write(Buffer.concat([config(9, 5000), config(8, 5000), tag(9, 9_000_000), tag(8, 9_000_010), tag(9, 9_001_000)]));
  await until(async () => (await recorder.list())[0]?.durationMs === 1000);
  assert.deepEqual(await recordedTimes(recorder, dir), [0, 0, 0, 10, 1000]);
});

test('запись: часы телефона перешли через ноль — файл тот же, время идёт дальше', async (t) => {
  const { recorder, viewers, until, dir } = await setupRecorder(t);
  await recorder.setOn(true);
  await until(() => viewers.length === 1);
  // Звук и картинка переходят через ноль не разом, а описание кодека у SRS ещё старое.
  viewers[0].write(Buffer.concat([tag(9, 95442718), config(9, 100), tag(9, 95443698), tag(8, 95443728), tag(9, 20), tag(8, 95443748), tag(8, 60), tag(9, 1000)]));
  await until(async () => (await recorder.list())[0]?.durationMs === 2000);
  assert.equal(viewers.length, 1);
  assert.deepEqual(await recordedTimes(recorder, dir), [0, 0, 980, 1010, 1020, 1030, 1060, 2000]);
});

test('HEVC в записи подписан по стандарту, остальное не меняется', () => {
  const hevc = (head, packet, shift) => { const b = tag(9, 70000, 8); b.set([head, packet, 0, 0, shift, 0xaa, 0xbb, 0xcc], 11); return b; };
  const body = (b) => standardHevc(9, b).subarray(11, -4).toString('latin1');
  assert.equal(body(hevc(0x1c, 0, 0)), '\x90hvc1\xaa\xbb\xcc');
  assert.equal(body(hevc(0x2c, 1, 0)), '\xa3hvc1\xaa\xbb\xcc');
  assert.equal(body(hevc(0x1c, 1, 40)), '\x91hvc1\x00\x00\x28\xaa\xbb\xcc');
  // Размеры тега сошлись: разбор идёт до конца.
  const seen = [];
  createFlvParser({ onHeader() {}, onTag: ({ ts, data }) => seen.push([ts, data.length, data.readUInt32BE(data.length - 4)]) })(Buffer.concat([FLV_HEAD, standardHevc(9, hevc(0x1c, 1, 40)), tag(8, 70010)]));
  assert.deepEqual(seen, [[70000, 26, 22], [70010, 35, 31]]);
  for (const [type, head] of [[9, 0x17], [9, 0x90], [8, 0x1c]]) { const b = tag(type, 1); b[11] = head; assert.equal(standardHevc(type, b), b); }
});

test('запись: нет звука или картинки — ждём, но не вечно', async (t) => {
  for (const tracks of [{ audio: false, video: true }, { audio: true, video: false }]) {
    const { recorder, viewers, until } = await setupRecorder(t, { tracks, options: { trackWaitMs: 250 } });
    await recorder.setOn(true);
    await new Promise((r) => setTimeout(r, 120));
    assert.equal(viewers.length, 0);
    await until(() => viewers.length === 1);
  }
});

test('запись ждёт картинку и начинается сразу как она появилась', async (t) => {
  const { recorder, viewers, until, tracks } = await setupRecorder(t, { tracks: { audio: true, video: false } });
  await recorder.setOn(true);
  await new Promise((r) => setTimeout(r, 150));
  assert.equal(viewers.length, 0);
  tracks.video = true;
  await until(() => viewers.length === 1);
});

const flagsOf = (dir, file) => fs.readFileSync(path.join(dir, 'video', file))[4];

// Случай 20.12.2026: картинка на сервер шла, а записи SRS отдавал один звук.
for (const [has, lacks, flag] of [[8, 9, 4], [9, 8, 1]]) {
  test(`запись без ${lacks === 9 ? 'картинки' : 'звука'} переподключается новым файлом`, async (t) => {
    const { recorder, viewers, until, dir } = await setupRecorder(t, { options: { trackLackMs: 150 } });
    await recorder.setOn(true);
    await until(() => viewers.length === 1);
    const at = Date.now();
    // Одного описания кодека мало: кадров за ним нет.
    viewers[0].write(Buffer.concat([config(lacks, 0), tag(has, 0), tag(has, 40)]));
    await until(() => viewers.length === 2);
    assert.ok(Date.now() - at >= 100, 'не раньше срока');
    viewers[1].write(Buffer.concat([tag(has, 80), tag(lacks, 90)]));
    await new Promise((r) => setTimeout(r, 500));
    assert.equal(viewers.length, 2, 'обе дорожки есть — файл больше не меняется');
    await recorder.setOn(false);
    const files = (await recorder.list()).map((v) => flagsOf(dir, v.file)).sort();
    assert.deepEqual(files, [flag, 5], 'в заголовке — то, что в файле есть на самом деле');
  });
}

test('запись: дорожка так и не пришла — файлы не плодятся', async (t) => {
  const { recorder, viewers, until } = await setupRecorder(t, { options: { trackLackMs: 60 } });
  await recorder.setOn(true);
  let ts = 0;
  const sound = setInterval(() => { ts += 10; viewers.forEach((v) => v.write(tag(8, ts))); }, 10);
  t.after(() => clearInterval(sound));
  await until(() => viewers.length >= 3);
  await new Promise((r) => setTimeout(r, 900));
  assert.ok(viewers.length <= 5, `подключений ${viewers.length}`);
});

test('запись: картинка была и прервалась — файл тот же', async (t) => {
  const { recorder, viewers, until } = await setupRecorder(t, { options: { trackLackMs: 60 } });
  await recorder.setOn(true);
  await until(() => viewers.length === 1);
  viewers[0].write(Buffer.concat([tag(9, 0), tag(8, 5)]));
  for (let ts = 10; ts < 400; ts += 20) { viewers[0].write(tag(8, ts)); await new Promise((r) => setTimeout(r, 20)); }
  assert.equal(viewers.length, 1);
});

test('место в записи: провал связи сдвигает всё, что после него', () => {
  const line = createTimeline();
  // Пачка из запаса: кадры за 2 секунды пришли разом, дальше — в своём темпе.
  for (let pos = 0; pos <= 2000; pos += 40) line.push(pos, 1e6);
  for (let pos = 2040; pos <= 20000; pos += 40) line.push(pos, 1e6 - 2000 + pos + (pos % 3) * 50);
  assert.equal(line.marks().length, 1);
  assert.equal(line.marks()[0][1], 1e6 - 2000);
  // 4 секунды пропали, а в записи склеились.
  for (let pos = 20040; pos <= 60000; pos += 40) line.push(pos, 1e6 + 2000 + pos);
  assert.deepEqual(line.marks().slice(1), [[20040, 1e6 + 2000]]);
});

test('запись: мало места — стоп, появилось — снова; предел файла — новый файл', async (t) => {
  const GB = 1024 ** 3;
  let free = 5 * GB;
  const { recorder, viewers, until } = await setupRecorder(t, { free: async () => free, options: { maxFile: 60 } });
  await recorder.setOn(true);
  await until(() => recorder.state().noSpace);
  assert.equal(viewers.length, 0);
  free = 10.5 * GB; // у самой границы не дёргаемся
  await new Promise((r) => setTimeout(r, 80));
  assert.equal(viewers.length, 0);
  free = 12 * GB;
  await until(() => viewers.length === 1);
  viewers[0].write(Buffer.concat([tag(9, 0), tag(9, 40)]));
  await until(() => viewers.length === 2);
  free = 1 * GB;
  viewers[1].write(tag(9, 80));
  await until(() => recorder.state().active === 0);
});

test('имя потока в имени файла', () => {
  assert.equal(cleanName('../a b'), '___a_b');
  assert.equal(cleanName('turbo-otter-1'), 'turbo-otter-1');
  assert.equal(cleanName(''), 'stream');
  assert.equal(cleanName('x'.repeat(200)).length, 40);
});
