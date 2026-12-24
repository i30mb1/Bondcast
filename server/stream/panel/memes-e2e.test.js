// Путь мема насквозь: файл в панель → настоящий ffmpeg → telemetry → телефон. Телефон здесь считает подпись и разбирает
// пачку сам, по docs/memes.md, а не кодом сервера: разошлись — сломается у людей.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');
const express = require('express');
const { createMemes, mountMemes } = require('./memes');
const { createConverter } = require('./memes-convert');
const { createMemesUpload, mountMemesUpload } = require('./memes-upload');
const { mountMemesRemote } = require('./memes-remote');
const { ownPageOnly } = require('./own-page');
const { createStore } = require('../telemetry/store');
const { createIngest } = require('../telemetry/ingest');
const telemetry = require('../telemetry/memes');

const ffmpeg = process.env.FFMPEG || 'ffmpeg';
const ffprobe = process.env.FFPROBE || 'ffprobe';
const skip = [ffmpeg, ffprobe].every((bin) => spawnSync(bin, ['-version']).status === 0) ? false : 'нет ffmpeg';

const REWARDS = [{ id: '92af127c-7326-4483-a52b-b0da0be61c01', title: 'Вжух «ёлка» 🔥', cost: 100, enabled: true }, { id: 'r2', title: 'Танец', cost: 500, enabled: false }];
// Порт выбираем сами: Windows может выдать и такой, на который fetch не ходит (6000, 10080…).
const listen = async (server, port = 0) => {
  for (;;) {
    const at = port || 20000 + Math.floor(Math.random() * 40000);
    const isFree = await new Promise((resolve, reject) => {
      const failed = (e) => { if (port || !['EADDRINUSE', 'EACCES'].includes(e.code)) reject(e); else resolve(false); };
      server.once('error', failed);
      server.listen(at, '127.0.0.1', () => { server.off('error', failed); resolve(true); });
    });
    if (isFree) return at;
  }
};
const hmac = (password, ...parts) => parts.reduce((h, p) => h.update(p), crypto.createHmac('sha256', password)).digest('hex');

async function stand(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'memes-e2e-'));
  const store = createStore({ dir: path.join(dir, 'telemetry'), freeBytes: async () => 1e12 });
  await store.init();
  const password = store.getPassword();

  const memes = createMemes({ dir: path.join(dir, 'panel'), convert: createConverter({ ffmpeg, ffprobe }), logger: { log() {} } });
  memes.open();
  const app = express();
  app.use(express.json());
  mountMemesRemote(app, { memes, getPassword: async () => password });
  app.use((req, res) => (req.headers.authorization ? req.next() : res.status(401).end())); // как server.js: остальное — после входа
  app.use('/api', ownPageOnly);
  mountMemes(app, memes);
  mountMemesUpload(app, createMemesUpload({ memes, logger: { log() {} } }));
  const panel = http.createServer(app);
  const panelUrl = `http://127.0.0.1:${await listen(panel)}/api/memes`;

  const ingest = createIngest({
    store,
    memes: telemetry.createMemes({
      askList: (ask) => telemetry.askPanel(`${panelUrl}/remote/list`, password, ask),
      openFile: (ask) => telemetry.openPanel(`${panelUrl}/remote/file`, password, ask),
    }),
  });
  const port = await listen(ingest);
  t.after(() => { for (const s of [panel, ingest]) { s.closeAllConnections(); s.close(); } fs.rmSync(dir, { recursive: true, force: true }); });

  // Телефон.
  const nonce = () => crypto.randomBytes(16).toString('hex');
  async function ask(url, session, offset, body, key = password) {
    const text = JSON.stringify(body);
    const time = String(Date.now());
    const res = await fetch(`http://127.0.0.1:${port}${url}`, {
      method: 'POST',
      body: text,
      headers: {
        'Content-Type': 'application/json', 'X-Bondcast-Session': session, 'X-Bondcast-Offset': String(offset), 'X-Bondcast-Time': time,
        'X-Bondcast-Sign': hmac(key, `v1\n${session}\n${offset}\n${time}\n`, text),
      },
    });
    return { status: res.status, sign: res.headers.get('x-bondcast-sign'), length: res.headers.get('content-length'), bytes: Buffer.from(await res.arrayBuffer()) };
  }
  return {
    dir, panelUrl, memes, ask, nonce,
    async list(rewards, have = 0) {
      const own = nonce();
      const res = await ask('/v1/memes', 'memes-list', 0, { nonce: own, rewards, have });
      assert.equal(res.status, 200);
      assert.equal(res.sign, hmac(password, `v1-memes\n${own}\n`, res.bytes));
      return JSON.parse(res.bytes);
    },
    file: (sha256, offset = 0, own = nonce()) => ask('/v1/memes/file', 'memes-file', offset, { nonce: own, sha256 }),
    async upload(name, args) {
      const file = path.join(dir, `source${path.extname(name)}`);
      const made = spawnSync(ffmpeg, ['-loglevel', 'error', '-y', ...args, file], { encoding: 'utf8' });
      assert.equal(made.status, 0, made.stderr);
      const res = await fetch(`${panelUrl}/files?${new URLSearchParams({ name })}`, { method: 'POST', headers: { authorization: 'x', 'content-type': 'application/octet-stream' }, body: fs.readFileSync(file) });
      assert.equal(res.status, 200, await res.text());
    },
    async prepared() {
      while (memes.view().busy) await new Promise((r) => { setTimeout(r, 50); });
    },
  };
}

// Строгий разбор, как у телефона (FramePack.kt).
function readPack(b) {
  assert.deepEqual([b.toString('latin1', 0, 4), b[4], b[5]], ['BCFP', 1, 0]);
  const [width, height, steps, frames] = [b.readUInt16BE(6), b.readUInt16BE(8), b.readUInt32BE(10), b.readUInt32BE(14)];
  assert.ok(width >= 1 && width <= 640 && height >= 1 && height <= 640 && steps >= 1 && steps <= 400 && frames >= 1 && frames <= steps);
  let last = 0;
  for (let i = 0; i < steps; i++) {
    const [end, frame] = [b.readUInt32BE(18 + i * 8), b.readUInt32BE(22 + i * 8)];
    assert.ok(end > last && frame < frames);
    last = end;
  }
  let at = 18 + 8 * (steps + frames);
  for (let i = 0; i < frames; i++) {
    const [offset, length] = [b.readUInt32BE(18 + 8 * (steps + i)), b.readUInt32BE(22 + 8 * (steps + i))];
    assert.equal(offset, at);
    assert.deepEqual([b.toString('latin1', offset, offset + 4), b.toString('latin1', offset + 8, offset + 12)], ['RIFF', 'WEBP']);
    at += length;
  }
  assert.equal(at, b.length);
  return { width, height, roundMs: last };
}

test('мем доходит от файла человека до телефона', { skip }, async (t) => {
  const s = await stand(t);
  assert.equal((await fetch(s.panelUrl)).status, 401);
  assert.deepEqual((await s.list(null)).memes, []);
  await s.upload('вжух - ёлка.gif', ['-f', 'lavfi', '-i', 'testsrc2=s=320x180:r=10:d=1']);
  await s.upload('вжух - ёлка.mp3', ['-f', 'lavfi', '-i', 'sine=f=440:d=1.5']);
  await s.upload('Танец.mp4', ['-f', 'lavfi', '-i', 'testsrc2=s=1280x720:r=30:d=2', '-f', 'lavfi', '-i', 'sine=f=300:d=2', '-pix_fmt', 'yuv420p']);
  await s.prepared();

  const seen = await s.list(REWARDS);
  assert.equal(seen.state, 'ready');
  assert.deepEqual(seen.memes.map((m) => [m.reward, m.title, m.gainDb]).sort(), [['92af127c-7326-4483-a52b-b0da0be61c01', 'Вжух «ёлка» 🔥', 0], ['r2', 'Танец', 0]]);
  for (const meme of seen.memes) {
    const got = {};
    for (const what of ['sound', 'frames']) {
      const { sha256, size } = meme[what];
      const [head, tail] = [await s.file(sha256), await s.file(sha256, 1000)];
      assert.deepEqual([head.status, tail.status, head.bytes.length, Number(tail.length)], [200, 200, size, size - 1000]);
      got[what] = Buffer.concat([head.bytes.subarray(0, 1000), tail.bytes]);
      assert.equal(crypto.createHash('sha256').update(got[what]).digest('hex'), sha256);
    }
    const wav = got.sound;
    assert.deepEqual([wav.toString('latin1', 0, 4), wav.toString('latin1', 8, 16)], ['RIFF', 'WAVEfmt ']);
    assert.deepEqual([wav.readUInt16LE(20), wav.readUInt16LE(22), wav.readUInt32LE(24), wav.readUInt16LE(34), wav.toString('latin1', 36, 40)], [1, 1, 48000, 16, 'data']);
    assert.equal(meme.durationMs, Math.round(wav.readUInt32LE(40) / 96));
    const pack = readPack(got.frames);
    assert.deepEqual([pack.width, pack.height], meme.reward === 'r2' ? [640, 360] : [320, 180]);
  }
  assert.equal(s.memes.view().status.text, 'Телефон забрал 2 из 2');

  const { sha256, size } = seen.memes[0].sound;
  const own = s.nonce();
  assert.equal((await s.file(sha256, size, own)).status, 200);
  assert.equal((await s.file(sha256, size, own)).status, 409);
  assert.equal((await s.file(sha256, size + 1)).status, 416);
  assert.equal((await s.file('0'.repeat(64))).status, 410);
  assert.equal((await s.ask('/v1/memes', 'memes-list', 0, { nonce: s.nonce(), rewards: null, have: 0 }, 'чужой')).status, 401);
  for (const session of ['memes-list', 'memes-file']) assert.equal((await s.ask('/v1/telemetry', session, 0, { nonce: s.nonce() })).status, 400);
});
