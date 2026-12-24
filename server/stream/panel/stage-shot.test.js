// Кадр эфира: чей и когда снимаем, что храним и кому отдаём. Поток и ffmpeg — настоящие, если ffmpeg есть.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');
const express = require('express');
const { createAir } = require('./air');
const { createMemory } = require('./memory');
const { createMemes, mountMemes } = require('./memes');
const { createStageShot, createCapture, mountStageShot, createKeyframe, jpegSize, TIMES } = require('./stage-shot');
const { ownPageOnly } = require('./own-page');

const ffmpeg = process.env.FFMPEG || 'ffmpeg';
const encoders = spawnSync(ffmpeg, ['-hide_banner', '-encoders'], { encoding: 'utf8' }).stdout || '';
const without = (codec) => (encoders.includes(codec) ? false : `нет ffmpeg с ${codec}`);

// Столько от JPEG, сколько читает панель.
const jpeg = (mark, width = 960, height = 540) => Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0, 4, 0, 0, 0xff, 0xc0, 0, 11, 8, height >> 8, height & 255, width >> 8, width & 255, 1, mark, 0, 0]);
const tempDir = (t) => { const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'stage-shot-')); t.after(() => fs.rmSync(dir, { recursive: true, force: true })); return dir; };
const settled = () => new Promise((r) => { setImmediate(r); });

function stand(t, { names = { name: 'phone', friend: 'drug' }, dir = tempDir(t) } = {}) {
  const s = { t: 1e12, dir, file: path.join(dir, 'stage-frame.jpg'), asked: [], said: [], streams: [], answer: async () => ({ data: jpeg(1), isBlank: false }) };
  const air = createAir({ now: () => s.t });
  const memory = createMemory(path.join(dir, 'now.json'));
  s.stage = createStageShot({ file: s.file, air, memory, now: () => s.t, logger: { log: (...a) => s.said.push(a[2]) }, capture: (name) => { s.asked.push(name); return s.answer(name); } });
  s.stage.open();
  if (names) s.stage.noteNames(names);
  // Идёт время: раз в две секунды панель спрашивает SRS, кто в эфире.
  s.pass = async (ms) => {
    for (let left = ms; left > 0; left -= 2000) {
      s.t += Math.min(left, 2000);
      air.note(s.streams.map((name) => ({ name })));
      s.stage.tick();
      await settled();
    }
  };
  return s;
}

test('первый кадр — через 15 секунд, дальше раз в пять минут, новый эфир — сначала', async (t) => {
  const s = stand(t);
  await s.pass(20000);
  assert.equal(s.stage.view(), null);
  s.streams = ['phone'];
  await s.pass(14000);
  assert.deepEqual(s.asked, []);
  await s.pass(4000);
  assert.deepEqual(s.asked, ['phone']);
  assert.deepEqual([s.stage.view().width, s.stage.view().height, s.stage.view().live], [960, 540, true]);
  await s.pass(TIMES.every - 6000);
  assert.equal(s.asked.length, 1);
  await s.pass(8000);
  assert.equal(s.asked.length, 2);
  s.streams = [];
  await s.pass(4000);
  assert.equal(s.stage.view().live, false);
  await s.pass(11 * 60 * 1000);
  s.streams = ['phone'];
  await s.pass(20000);
  assert.equal(s.asked.length, 3);
});

test('эфир друга и улучшенную копию не снимаем, два браузера знают разные имена', async (t) => {
  const s = stand(t, { names: null });
  s.streams = ['drug'];
  await s.pass(30000);
  assert.deepEqual(s.asked, []); // страницу ещё не открывали: чей это эфир, неизвестно
  s.stage.noteNames({ name: 'phone', friend: 'drug' });
  s.stage.noteNames({ name: 'планшет', friend: 'drug-2' });
  await s.pass(30000);
  assert.deepEqual([s.asked, s.stage.view()], [[], null]);
  await s.stage.refresh();
  assert.deepEqual(s.asked, []);
  s.streams = ['drug', 'phone', 'drug-2'];
  await s.pass(30000);
  assert.deepEqual(s.asked, ['phone']);
  // Имена помнит и после перезапуска, до того как откроют страницу.
  const again = stand(t, { names: null, dir: s.dir });
  again.streams = ['drug-2'];
  await again.pass(30000);
  assert.deepEqual(again.asked, []);
  assert.equal(again.stage.view().live, false);
  again.streams = ['my-larix'];
  await again.pass(30000);
  assert.deepEqual(again.asked, ['my-larix']); // чужой кодер со своим именем — это не друг
});

test('друга опознали, пока снимали, — кадр не остаётся', async (t) => {
  const s = stand(t, { names: { name: 'phone', friend: '' } });
  s.answer = async () => { s.stage.noteNames({ name: 'phone', friend: 'x' }); return { data: jpeg(1), isBlank: false }; };
  s.streams = ['x'];
  await s.pass(20000);
  assert.deepEqual([s.asked, s.stage.view(), fs.existsSync(s.file)], [['x'], null, false]);
});

test('чёрный кадр и ошибка прежний не портят, в журнале — одна строка', async (t) => {
  const s = stand(t);
  s.streams = ['phone'];
  await s.pass(20000);
  const good = s.stage.view();
  s.answer = async () => ({ data: jpeg(2), isBlank: true });
  await s.pass(TIMES.every + 5 * TIMES.retry);
  s.answer = async () => { throw new Error('картинка не пришла вовремя'); };
  await s.pass(5 * TIMES.retry);
  assert.ok(s.asked.length > 8 && s.asked.length < 14, String(s.asked.length));
  assert.equal(s.said.length, 1);
  assert.deepEqual([s.stage.view(), fs.readFileSync(s.file)], [good, jpeg(1)]);
  s.answer = async () => ({ data: jpeg(3, 960, 1706), isBlank: false });
  await s.pass(TIMES.retry + 2000);
  assert.equal(s.stage.view().height, 1706);
  assert.deepEqual(fs.readFileSync(s.file), jpeg(3, 960, 1706));
  assert.deepEqual(fs.readdirSync(s.dir).filter((f) => f.endsWith('.tmp')), []);
  // Перезапуск: кадр и его время на месте.
  const { at, width, height } = s.stage.view();
  assert.deepEqual(stand(t, { dir: s.dir }).stage.view(), { at, width, height, live: false });
  fs.writeFileSync(s.file, 'мусор');
  assert.equal(stand(t, { dir: s.dir }).stage.view(), null);
});

test('просят несколько страниц — работа одна и не чаще раза в пять секунд', async (t) => {
  const s = stand(t);
  assert.equal(await s.stage.refresh(), null);
  s.streams = ['phone'];
  await s.pass(2000);
  let done;
  s.answer = () => new Promise((resolve) => { done = resolve; });
  const all = [s.stage.refresh(), s.stage.refresh(), s.stage.refresh()];
  await settled();
  done({ data: jpeg(1), isBlank: false });
  assert.deepEqual((await Promise.all(all)).map((f) => f.live), [true, true, true]);
  await s.stage.refresh();
  assert.equal(s.asked.length, 1);
  await s.pass(6000);
  s.answer = async () => { throw new Error('x'); };
  assert.equal((await s.stage.refresh()).width, 960);
  assert.equal(s.asked.length, 2);
});

test('адреса: только после входа, без кэша, карточка «Сейчас» работает', async (t) => {
  const s = stand(t, { names: null });
  const memes = createMemes({ dir: path.join(s.dir, 'memes'), convert: null, logger: { log() {} }, frame: () => s.stage.view() });
  memes.open();
  const app = express();
  app.use(express.json());
  app.use((req, res, next) => (req.headers.authorization ? next() : res.status(401).end()));
  app.use('/api', ownPageOnly);
  mountMemes(app, memes);
  mountStageShot(app, s.stage);
  app.get('/api/now', (req, res) => res.json({ ok: true }));
  const web = await new Promise((resolve) => { const w = http.createServer(app).listen(0, '127.0.0.1', () => resolve(w)); });
  t.after(() => { web.closeAllConnections(); web.close(); });
  const ask = (url, o = {}) => fetch(`http://127.0.0.1:${web.address().port}${url}`, { ...o, headers: { authorization: 'x', ...o.headers } });
  assert.equal((await ask('/api/memes/frame')).status, 404);
  assert.equal((await (await ask('/api/memes')).json()).frame, null);
  assert.deepEqual(await (await ask('/api/now?name=phone&friend=drug')).json(), { ok: true });
  s.streams = ['phone'];
  await s.pass(2000);
  const { frame } = await (await ask('/api/memes/frame', { method: 'POST' })).json();
  assert.deepEqual(frame, { at: s.t, width: 960, height: 540, live: true });
  assert.deepEqual((await (await ask('/api/memes')).json()).frame, frame);
  const res = await ask('/api/memes/frame');
  assert.deepEqual([res.status, ...['content-type', 'cache-control', 'x-content-type-options', 'cross-origin-resource-policy'].map((h) => res.headers.get(h))], [200, 'image/jpeg', 'no-store', 'nosniff', 'same-origin']);
  assert.deepEqual(Buffer.from(await res.arrayBuffer()), jpeg(1));
  assert.equal((await fetch(`http://127.0.0.1:${web.address().port}/api/memes/frame`)).status, 401);
  assert.equal((await ask('/api/memes/frame', { method: 'POST', headers: { origin: 'https://evil.example' } })).status, 403);
});

// --- Настоящий ffmpeg ---

// Как отдаёт SRS: HEVC под старым номером кодека, перед роликом — звук и обычный кадр.
function likeSrs(flv) {
  const out = [flv.subarray(0, 13)];
  for (let at = 13; at + 11 <= flv.length;) {
    const length = flv.readUIntBE(at + 1, 3);
    const head = Buffer.from(flv.subarray(at, at + 11));
    let body = flv.subarray(at + 11, at + 11 + length);
    at += 11 + length + 4;
    if (head[0] === 9 && body[0] & 0x80) {
      const [type, packet] = [body[0] & 0x70, body[0] & 0x0f];
      if (![0, 1, 3].includes(packet)) continue;
      body = Buffer.concat([Buffer.from([type | 12, packet ? 1 : 0]), packet === 1 ? body.subarray(5, 8) : Buffer.alloc(3), body.subarray(packet === 1 ? 8 : 5)]);
    }
    head.writeUIntBE(body.length, 1, 3);
    const size = Buffer.alloc(4);
    size.writeUInt32BE(11 + body.length);
    out.push(head, body, size);
  }
  return Buffer.concat(out);
}

function film(t, source, codec) {
  const file = path.join(tempDir(t), 'film.flv');
  const made = spawnSync(ffmpeg, ['-loglevel', 'error', '-f', 'lavfi', '-i', source, '-f', 'lavfi', '-i', 'sine', '-t', '2', '-c:v', codec, '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-g', '30', '-c:a', 'aac', '-f', 'flv', file], { encoding: 'utf8' });
  assert.equal(made.status, 0, made.stderr);
  return likeSrs(fs.readFileSync(file));
}

// Эфир не кончается: соединение держим, пока его не закроют.
async function server(t, flv, times) {
  const s = { left: 0 };
  const web = http.createServer((req, res) => {
    s.url = req.url;
    res.on('close', () => { s.left += 1; });
    if (flv === null) res.writeHead(404).end();
    else for (let at = 0; at < flv.length; at += 1000) res.write(flv.subarray(at, at + 1000));
  });
  await new Promise((resolve) => { web.listen(0, '127.0.0.1', resolve); });
  t.after(() => { web.closeAllConnections(); web.close(); });
  s.capture = createCapture({ ffmpeg, base: `http://127.0.0.1:${web.address().port}/live`, times: { ...TIMES, stream: 1000, ...times } });
  return s;
}

for (const [codec, source, height] of [['libx264', 'testsrc2=s=1280x720:r=30', 540], ['libx265', 'testsrc2=s=1280x720:r=30', 540], ['libx264', 'testsrc2=s=360x640:r=30', 1706]]) {
  test(`кадр из потока: ${codec}, ${source}`, { skip: without(codec) }, async (t) => {
    const s = await server(t, film(t, source, codec));
    const { data, isBlank } = await s.capture('мой эфир');
    assert.deepEqual([jpegSize(data), isBlank], [{ width: 960, height }, false]);
    assert.equal(s.url, `/live/${encodeURIComponent('мой эфир')}.flv`);
    for (let i = 0; i < 100 && !s.left; i++) await new Promise((r) => { setTimeout(r, 10); });
    assert.equal(s.left, 1); // SRS не держит лишнего зрителя
  });
}

test('чёрное и одноцветное — не кадр, тёмная улица с фонарями — кадр', { skip: without('libx264') }, async (t) => {
  const isBlank = async (source) => (await (await server(t, film(t, source, 'libx264'))).capture('x')).isBlank;
  assert.equal(await isBlank('color=black:s=1280x720:r=30'), true);
  assert.equal(await isBlank('color=gray:s=1280x720:r=30'), true);
  assert.equal(await isBlank('color=0x101014:s=1280x720:r=30,drawbox=x=100:y=100:w=500:h=300:color=0x907040:t=fill'), false);
});

test('потока нет, он пуст, кончился или это не видео — ошибка, а не ожидание', async (t) => {
  await assert.rejects((await server(t, null)).capture('x'), /ответил 404/);
  await assert.rejects((await server(t, Buffer.alloc(0))).capture('x'), /не пришла вовремя/);
  await assert.rejects((await server(t, Buffer.from('<html>никакого видео тут нет</html>'))).capture('x'), /не видео/);
  assert.throws(() => { const push = createKeyframe(); push(Buffer.concat([Buffer.from('FLV'), Buffer.alloc(10), Buffer.from([9, 255, 255, 255]), Buffer.alloc(20)])); }, /повреждён/);
});

test('битая картинка и зависший ffmpeg — ошибка', { skip: without('mjpeg') }, async (t) => {
  const tag = (...bytes) => Buffer.from([9, 0, 0, bytes.length, 0, 0, 0, 0, 0, 0, 0, ...bytes, 0, 0, 0, 0]);
  const broken = Buffer.concat([Buffer.from('FLV'), Buffer.alloc(10), tag(0x17, 0, 0, 0, 0, 1, 2, 3), tag(0x17, 1, 0, 0, 0, 1, 2, 3)]);
  await assert.rejects((await server(t, broken)).capture('x'), /ffmpeg: /);
  await assert.rejects((await server(t, broken, { picture: 1 })).capture('x'), /не успел/);
});
