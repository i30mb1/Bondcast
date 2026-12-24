// Связь с OBS: чем отличаются «закрыт», «выключена», «пароль», и кто может её настроить.
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('events');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const express = require('express');
const { createObsLink, mountObsLink, mountObsLinkReport } = require('./obs-link');

const refused = () => Object.assign(new Error('connect ECONNREFUSED'), { code: 'ECONNREFUSED' });

function stand(t, { need = null, open = true } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'link-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const s = { dir, need, open, tries: [], clock: 1e6, logs: [], hang: false };
  const obs = new EventEmitter();
  obs.connect = async (url, password) => {
    s.tries.push(url);
    if (s.hang) { obs.emit('ConnectionOpened'); await new Promise(() => {}); }
    if (!s.open || !url.includes('//a:')) throw refused();
    obs.emit('ConnectionOpened'); // сокет открывается раньше, чем OBS проверит пароль
    if (s.need && password !== s.need) { obs.emit('ConnectionClosed'); throw Object.assign(new Error('Authentication failed.'), { code: 4009 }); }
  };
  obs.disconnect = async () => {};
  s.obs = obs;
  s.make = () => createObsLink({ obs, dataDir: dir, hosts: ['a', 'b'], logger: { log: (...x) => s.logs.push(x.join(' ')) }, now: () => s.clock, connectMs: 30 });
  s.key = () => fs.readFileSync(path.join(dir, 'obs-link.key'), 'utf8');
  return s;
}
const state = async (link) => { await link.ensure().catch(() => {}); const v = link.view(); return [v.state, v.sure, v.link.step]; };

test('порт молчит: сначала не знаем почему, а после удачной связи — OBS закрыт', async (t) => {
  const s = stand(t, { open: false });
  const link = s.make();
  assert.deepEqual(await state(link), ['closed', false, 'idle']);
  s.open = true;
  assert.deepEqual(await state(link), ['ready', true, 'idle']);
  s.open = false;
  s.obs.emit('ConnectionClosed');
  assert.deepEqual(await state(link), ['closed', true, 'idle']);
  assert.deepEqual(await state(s.make()), ['closed', true, 'idle'], 'помнит после перезапуска');
});

test('нужен пароль: второй адрес не сбивает ответ, и OBS не дёргаем каждую секунду', async (t) => {
  const s = stand(t, { need: 'x' });
  const link = s.make();
  assert.equal((await state(link))[0], 'password');
  await state(link);
  assert.deepEqual(s.tries, ['ws://a:4455']);
  s.clock += 20000;
  await state(link);
  assert.equal(s.tries.length, 2);
});

test('OBS завис — «не отвечает», а не вечное ожидание', async (t) => {
  const s = stand(t);
  s.hang = true;
  const link = s.make();
  assert.equal((await state(link))[0], 'unknown');
  assert.equal(link.isConnected(), false, 'сокет открылся, но OBS не поздоровался — это ещё не связь');
});

test('прежний сокет не закрывается — новые попытки не копятся', async (t) => {
  const s = stand(t);
  const link = s.make();
  await link.ensure();
  let close;
  s.obs.disconnect = () => new Promise((resolve) => { close = resolve; });
  link.drop();
  for (let i = 0; i < 4; i++) assert.equal((await state(link))[0], 'unknown');
  assert.equal(s.tries.length, 1);
  close();
  await new Promise((resolve) => { setImmediate(resolve); });
  assert.deepEqual([(await state(link))[0], s.tries.length], ['ready', 2]);
});

test('все просят связь разом — попытка одна', async (t) => {
  const s = stand(t);
  const link = s.make();
  await Promise.all([link.ensure(), link.ensure(), link.ensure()]);
  assert.equal(s.tries.length, 1);
});

test('подключение: кнопка → скрипт → пароль; в ответах и логах его нет', async (t) => {
  const s = stand(t, { need: 'секрет-123', open: false });
  const link = s.make();
  link.start();
  assert.equal(link.view().link.step, 'waiting');
  assert.equal(link.report({ step: 'begin' }, s.key()), 200);
  assert.equal(link.report({ step: 'close' }, s.key()), 200);
  assert.deepEqual(await state(link), ['disabled', true, 'close']);
  assert.equal(link.report({ step: 'link', port: 4455, password: 'секрет-123' }, s.key()), 200);
  assert.deepEqual(await state(link), ['closed', false, 'opening']);
  s.open = true;
  assert.deepEqual(await state(link), ['ready', true, 'idle']);
  assert.ok(!JSON.stringify([link.view(), s.logs]).includes('секрет'));
  s.obs.emit('ConnectionClosed');
  assert.equal((await state(s.make()))[0], 'ready', 'пароль пережил перезапуск');
});

test('OBS открыт, а порт молчит (безопасный режим) — «закрыт» больше не утверждаем', async (t) => {
  const s = stand(t);
  const link = s.make();
  await state(link);
  s.open = false;
  s.obs.emit('ConnectionClosed');
  assert.deepEqual(await state(link), ['closed', true, 'idle']);
  link.start();
  link.report({ step: 'begin' }, s.key());
  link.report({ step: 'link', port: 4455, password: 'p', running: true }, s.key());
  assert.deepEqual((await state(link)).slice(0, 2), ['closed', false]);
  s.open = true;
  await state(link);
  s.open = false;
  s.obs.emit('ConnectionClosed');
  assert.deepEqual((await state(link)).slice(0, 2), ['closed', true], 'связь снова работала — молчащий порт опять значит «закрыт»');
});

test('без ключа, без нажатия и с опозданием доклад не принимается', (t) => {
  const s = stand(t);
  const link = s.make();
  const mine = { step: 'link', port: 4455, password: 'p' };
  assert.equal(link.report(mine, s.key()), 409, 'кнопку не нажимали');
  link.start();
  for (const key of ['', undefined, 'a'.repeat(64)]) assert.equal(link.report({ step: 'begin' }, key), 403);
  s.clock += 61000;
  assert.equal(link.report({ step: 'begin' }, s.key()), 409, 'нажимали давно');
  link.start();
  link.report({ step: 'begin' }, s.key());
  for (const port of [0, 70000, 'x', null]) assert.equal(link.report({ ...mine, port }, s.key()), 400);
  assert.equal(link.report(mine, s.key()), 200);
  assert.equal(link.report(mine, s.key()), 409, 'второй раз по тому же нажатию нельзя');
});

test('скрипт не отозвался — говорим и потом забываем', (t) => {
  const s = stand(t);
  const link = s.make();
  link.start();
  s.clock += 26000;
  assert.equal(link.view().link.step, 'silent');
  assert.equal(link.report({ step: 'begin' }, s.key()), 200, 'человек долго думал над окном браузера');
  s.clock += 10 * 60000;
  assert.equal(link.view().link.step, 'idle');
});

test('ручки: чужой сайт и браузер доклад не пришлют, состояние без секретов', async (t) => {
  const s = stand(t, { need: 'секрет' });
  const link = s.make();
  const app = express();
  app.use(express.json());
  mountObsLinkReport(app, link);
  mountObsLink(app, link);
  const server = http.createServer(app);
  await new Promise((r) => { server.listen(0, '127.0.0.1', r); });
  t.after(() => server.close());
  const base = `http://127.0.0.1:${server.address().port}/api/obs/link`;
  const send = (url, body, headers = {}) => fetch(url, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
  assert.equal((await send(`${base}/start`, {}, { 'content-type': 'text/plain' })).status, 415);
  assert.equal((await send(`${base}/start`, {})).status, 200);
  const key = { 'x-bondcast-key': s.key() };
  assert.equal((await send(`${base}/report`, { step: 'begin' }, { ...key, origin: 'http://evil.example' })).status, 403);
  assert.equal((await send(`${base}/report`, { step: 'begin' })).status, 403);
  assert.equal((await send(`${base}/report`, { step: 'begin' }, key)).status, 200);
  assert.equal((await send(`${base}/report`, { step: 'link', port: 4455, password: 'секрет' }, key)).status, 200);
  const text = await (await fetch(base)).text();
  assert.equal(JSON.parse(text).state, 'ready');
  assert.ok(!text.includes('секрет') && !text.includes(s.key()));
});
