// Пульт OBS с телефона: от подписанного запроса на сервер до самого OBS (поддельного, но на настоящем WebSocket).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const express = require('express');
const { WebSocketServer } = require('ws');
const { encode, decode } = require('@msgpack/msgpack'); // так с OBS говорит библиотека панели
const { default: OBSWebSocket } = require('obs-websocket-js');
const { createObsLink } = require('./obs-link');
const { createObsCall } = require('./obs-call');
const { createObsRemote, mountObsRemote, panelKey } = require('./obs-remote');
const server = require('../telemetry/obs-remote');

const PASSWORD = 'k7m2pqrs';
const logger = { log() {} };

async function fakeObs() {
  const s = { calls: [], scene: 'Игра', streaming: false, recording: false, silent: false, account: true, tail: false };
  const wss = new WebSocketServer({ port: 0, host: '127.0.0.1', handleProtocols: (set) => [...set][0] });
  await new Promise((resolve) => wss.once('listening', resolve));
  const answers = {
    GetSceneList: () => ({ currentProgramSceneName: s.scene, scenes: [{ sceneName: 'Перерыв' }, { sceneName: 'Игра' }] }),
    GetStreamStatus: () => ({ outputActive: s.streaming, outputTimecode: '00:00:01.000', outputBytes: 1000 }),
    GetRecordStatus: () => ({ outputActive: s.recording, outputTimecode: '00:00:00.000' }),
    GetStats: () => ({ cpuUsage: 1.5, activeFps: 60, renderSkippedFrames: 1, renderTotalFrames: 2, outputSkippedFrames: 3, outputTotalFrames: 4 }),
    SetCurrentProgramScene: ({ sceneName }) => { s.scene = sceneName; return {}; },
    // Настоящий OBS отвечает «ладно» сразу, а эфир начинается позже — или не начинается, если нет аккаунта
    StartStream: () => { if (s.streaming) return null; if (s.account) setTimeout(() => { s.streaming = true; }, 60); return {}; },
    StopStream: () => { if (!s.tail) s.streaming = false; return {}; },
    StartRecord: () => { s.recording = true; return {}; },
  };
  wss.on('connection', (ws) => {
    ws.send(encode({ op: 0, d: { obsWebSocketVersion: '5.5.0', rpcVersion: 1 } }));
    ws.on('message', (raw) => {
      const { op, d } = decode(raw);
      if (op === 1) return ws.send(encode({ op: 2, d: { negotiatedRpcVersion: 1 } }));
      if (op !== 6 || s.silent) return undefined;
      s.calls.push(d.requestType);
      const data = answers[d.requestType](d.requestData || {});
      return ws.send(encode({ op: 7, d: { requestType: d.requestType, requestId: d.requestId, requestStatus: data ? { result: true, code: 100 } : { result: false, code: 500, comment: 'уже идёт' }, responseData: data || undefined } }));
    });
  });
  return { s, wss, port: wss.address().port };
}

async function stand(t, { obsPort, limitMs, usualMs, getPassword = async () => PASSWORD } = {}) {
  const fake = await fakeObs();
  const obs = new OBSWebSocket();
  const link = createObsLink({ obs, logger, dataDir: fs.mkdtempSync(path.join(os.tmpdir(), 'obs-remote-')), hosts: ['127.0.0.1'], port: obsPort || fake.port, connectMs: usualMs });
  const app = express();
  app.use(express.json());
  mountObsRemote(app, { handle: createObsRemote({ obsCall: createObsCall({ obs, link, usualMs }), link, logger, limitMs, doneMs: 300, checkMs: 20 }), getPassword });
  const web = await new Promise((resolve) => { const w = http.createServer(app).listen(0, '127.0.0.1', () => resolve(w)); });
  const url = `http://127.0.0.1:${web.address().port}/api/obs/remote`;
  t.after(async () => {
    await obs.disconnect().catch(() => {});
    for (const c of fake.wss.clients) c.terminate();
    fake.wss.close();
    web.closeAllConnections();
    web.close();
  });
  return { ...fake, link, url, ask: (action, password = PASSWORD) => server.askPanel(url, password, action) };
}

test('ключ для панели на обеих сторонах один', () => assert.equal(panelKey(PASSWORD), server.panelKey(PASSWORD)));

test('телефон видит сцены, эфир и запись', async (t) => {
  const { ask } = await stand(t);
  assert.deepEqual(await ask({ do: 'look' }), {
    state: 'ready',
    scenes: ['Игра', 'Перерыв'],
    scene: 'Игра',
    stream: { on: false, time: '00:00:01.000', bytes: 1000 },
    record: { on: false, time: '00:00:00.000' },
    stats: { cpu: 1.5, fps: 60, lagged: 1, rendered: 2, dropped: 3, sent: 4 },
  });
});

test('команды доходят до OBS, а ответ — уже с новым состоянием', async (t) => {
  const { ask, s } = await stand(t);
  assert.equal((await ask({ do: 'scene', to: 'Перерыв' })).scene, 'Перерыв');
  assert.equal((await ask({ do: 'stream', to: true })).stream.on, true);
  assert.equal((await ask({ do: 'record', to: true })).record.on, true);
  // Второй раз «начать» OBS не берёт — показываем, что эфир и так идёт.
  const again = await ask({ do: 'stream', to: true });
  assert.deepEqual([again.failed, again.stream.on], [undefined, true]);
  assert.equal((await ask({ do: 'stream', to: false })).stream.on, false);
  assert.ok(s.calls.includes('StopStream'));
});

test('OBS команду принял, а эфир не начал — говорим об этом', async (t) => {
  const { ask, s } = await stand(t);
  s.account = false;
  const res = await ask({ do: 'stream', to: true });
  assert.deepEqual([res.failed, res.stream.on], [true, false]);
});

test('эфир с задержкой заканчивается не сразу, и это не отказ', async (t) => {
  const { ask, s } = await stand(t);
  Object.assign(s, { streaming: true, tail: true });
  const seen = await ask({ do: 'stream', to: false });
  assert.equal(seen.failed, undefined);
  assert.equal(seen.stream.on, true);
});

test('заминка с паролем команду не теряет', async (t) => {
  let password = PASSWORD;
  const { ask } = await stand(t, { getPassword: async () => password });
  await ask({ do: 'look' });
  password = null;
  assert.equal((await ask({ do: 'scene', to: 'Перерыв' })).scene, 'Перерыв');
});

test('OBS замер и ожил — панель цела, и связь с ним одна', async (t) => {
  const { ask, wss } = await stand(t, { usualMs: 80 });
  await ask({ do: 'look' });
  const freeze = (ws) => ws._socket.pause();
  wss.clients.forEach(freeze);
  wss.on('connection', freeze);
  for (let i = 0; i < 6; i++) assert.equal((await ask({ do: 'look' })).state, 'unknown');
  wss.off('connection', freeze);
  wss.clients.forEach((ws) => ws._socket.resume());
  assert.equal((await ask({ do: 'look' })).state, 'ready');
  await new Promise((resolve) => { setTimeout(resolve, 50); });
  assert.equal(wss.clients.size, 1);
});

test('чужой ключ, браузер и лишние просьбы до OBS не доходят', async (t) => {
  const { ask, url, s } = await stand(t);
  assert.equal(await ask({ do: 'look' }, 'другой'), null);
  const headers = { 'Content-Type': 'application/json', 'X-Bondcast-Key': panelKey(PASSWORD) };
  assert.equal((await fetch(url, { method: 'POST', headers: { ...headers, Origin: 'http://evil.example' }, body: '{"do":"look"}' })).status, 403);
  for (const body of ['{"do":"RemoveScene"}', '{"do":"toString"}', '{}']) assert.equal((await fetch(url, { method: 'POST', headers, body })).status, 400);
  assert.deepEqual(s.calls, []);
});

test('OBS закрыт или связь в нём ещё не включали — разные ответы', async (t) => {
  const never = await stand(t, { obsPort: 1 });
  assert.equal((await never.ask({ do: 'look' })).state, 'disabled');
  const was = await stand(t);
  await was.ask({ do: 'look' });
  for (const c of was.wss.clients) c.terminate();
  await new Promise((resolve) => was.wss.close(resolve));
  assert.equal((await was.ask({ do: 'look' })).state, 'closed');
});

test('OBS завис — отвечаем, а не молчим вместе с ним', async (t) => {
  const { ask, s } = await stand(t, { limitMs: 200 });
  await ask({ do: 'look' });
  s.silent = true;
  assert.equal((await ask({ do: 'stream', to: false })).state, 'unknown');
});
