// Вход с других устройств: без пароля не проходит ничего, со своего компьютера — всё, чужой сайт — ни там, ни там.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const express = require('express');
const { createDoor, guard, mountDoor, refuseStats, isOwnHost } = require('./door');

const PASSWORD = 'крепкий пароль';

async function stand(t, { dir = fs.mkdtempSync(path.join(os.tmpdir(), 'door-')) } = {}) {
  const clock = { now: 1_000_000 };
  const heard = [];
  const door = createDoor({ dir, log: () => {}, listen: (isOpen) => heard.push(isOpen), now: () => clock.now });
  const app = express();
  const outer = http.createServer(app);
  const inner = http.createServer(app);
  const isOutside = (req) => req.socket.server === outer;
  app.use(guard(door, isOutside));
  app.use(express.json());
  mountDoor(app, { door, isOutside, addresses: () => ['192.168.1.5'] });
  app.all('*', (req, res) => res.send('панель'));
  await Promise.all([outer, inner].map((s) => new Promise((done) => s.listen(0, '127.0.0.1', done))));
  t.after(() => { outer.close(); inner.close(); });
  // fetch не даёт подменить Host, поэтому запрос руками
  const ask = (server) => (method, url, { body, type = 'application/json', ...headers } = {}) => new Promise((done, fail) => {
    const req = http.request({ port: server.address().port, method, path: url, headers: { host: 'localhost', ...(body ? { 'content-type': type } : {}), ...headers } }, (res) => {
      let text = '';
      res.on('data', (d) => { text += d; });
      res.on('end', () => done({ status: res.statusCode, headers: res.headers, text }));
    });
    req.on('error', fail);
    req.end(body);
  });
  const outside = ask(outer);
  const login = (password) => outside('POST', '/login', { type: 'application/x-www-form-urlencoded', body: `password=${encodeURIComponent(password)}` });
  const cookieAfter = async (password) => (await login(password)).headers['set-cookie'][0].split(';')[0];
  return { dir, door, clock, heard, inside: ask(inner), outside, login, cookieAfter };
}

test('свой компьютер — без пароля, но только под своим именем', async (t) => {
  const s = await stand(t);
  assert.equal((await s.inside('GET', '/api/x')).text, 'панель');
  assert.equal((await s.inside('GET', '/api/x', { host: 'evil.example:8081' })).status, 421);
  assert.equal((await s.inside('POST', '/api/x', { host: 'evil.example', origin: 'http://evil.example' })).status, 421);
  for (const host of ['localhost', 'LOCALHOST:8081', '127.0.0.1:8081', '[::1]:8081', 'panel:8081']) assert.ok(isOwnHost(host), host);
  for (const host of ['', undefined, 'localhost.evil.com', '127.0.0.1.nip.io:8081', 'evil.com:127', '192.168.1.5:8081']) assert.ok(!isOwnHost(host), String(host));
});

test('с другого устройства без пароля не открывается ничего', async (t) => {
  const s = await stand(t);
  await s.door.open(PASSWORD);
  for (const [method, url] of [['GET', '/api/rewards'], ['POST', '/api/update/progress'], ['PATCH', '/api/x'], ['GET', '/API/x'], ['GET', '/'], ['GET', '/app.js'], ['GET', '//api/x'], ['GET', '/login'], ['POST', '/login/x']]) {
    const answer = await s.outside(method, url);
    assert.equal(answer.status, 401, `${method} ${url}`);
    assert.doesNotMatch(answer.text, /панель<|^панель$/, url);
  }
  assert.match((await s.outside('GET', '/')).text, /Пароль от панели/);
});

test('пароль пускает, неверный и подделанный пропуск — нет', async (t) => {
  const s = await stand(t);
  await s.door.open(PASSWORD);
  assert.equal((await s.login('не тот пароль')).status, 401);
  const answer = await s.login(PASSWORD);
  assert.equal(answer.status, 303);
  assert.match(answer.headers['set-cookie'][0], /HttpOnly; SameSite=Lax/);
  const cookie = await s.cookieAfter(PASSWORD);
  assert.equal((await s.outside('GET', '/api/x', { cookie })).text, 'панель');
  const [name, value] = cookie.split('=');
  const [until, sign] = value.split('.');
  for (const bad of ['', '.', `${until}.`, `${Number(until) + 1}.${sign}`, `Infinity.${sign}`, `.${sign}`, `${until}.${'A'.repeat(sign.length)}`]) {
    assert.equal((await s.outside('GET', '/api/x', { cookie: `${name}=${bad}` })).status, 401, bad);
  }
  s.clock.now += 31 * 24 * 60 * 60 * 1000;
  assert.equal((await s.outside('GET', '/api/x', { cookie })).status, 401);
});

test('новый пароль и закрытие отключают всех, кто вошёл раньше', async (t) => {
  const s = await stand(t);
  await s.door.open(PASSWORD);
  const cookie = await s.cookieAfter(PASSWORD);
  await s.door.open('другой пароль');
  assert.equal((await s.outside('GET', '/api/x', { cookie })).status, 401);
  assert.equal((await s.login(PASSWORD)).status, 401);
  const fresh = await s.cookieAfter('другой пароль');
  s.door.close();
  assert.equal((await s.outside('GET', '/api/x', { cookie: fresh })).status, 401);
  assert.equal((await s.login('другой пароль')).status, 401);
  assert.deepEqual(s.heard, [true, true, false]);
});

test('перебор: после десятой попытки ждать минуту, вошедших не касается', async (t) => {
  const s = await stand(t);
  await s.door.open(PASSWORD);
  const cookie = await s.cookieAfter(PASSWORD);
  const tries = await Promise.all(Array.from({ length: 30 }, (_, i) => s.login(`мимо ${i}`)));
  assert.equal(tries.filter((a) => a.status === 401).length, 10);
  assert.equal((await s.login(PASSWORD)).status, 429);
  assert.equal((await s.outside('GET', '/api/x', { cookie })).status, 200);
  s.clock.now += 61_000;
  assert.equal((await s.login(PASSWORD)).status, 303);
});

test('открыть, закрыть и сменить пароль можно только на своём компьютере и со своей страницы', async (t) => {
  const s = await stand(t);
  const open = (ask, more = {}) => ask('POST', '/api/door/open', { body: JSON.stringify({ password: PASSWORD }), ...more });
  assert.equal((await open(s.inside, { origin: 'http://evil.example' })).status, 403);
  assert.equal(s.door.isOpen(), false);
  assert.equal((await open(s.inside)).status, 200);
  assert.deepEqual(JSON.parse((await s.inside('GET', '/api/door')).text), { open: true, here: true, urls: ['http://192.168.1.5:8791'] });
  const cookie = await s.cookieAfter(PASSWORD);
  assert.equal((await open(s.outside, { cookie })).status, 403);
  assert.equal((await s.outside('POST', '/api/door/close', { cookie })).status, 403);
  assert.equal(JSON.parse((await s.outside('GET', '/api/door', { cookie })).text).here, false);
  for (const password of ['короче', '', null, 5, ['12345678'], 'д'.repeat(129)]) {
    assert.equal((await s.inside('POST', '/api/door/open', { body: JSON.stringify({ password }) })).status, 400);
  }
  assert.equal((await s.inside('POST', '/api/door/close', { body: '{}' })).status, 200);
  assert.equal(s.door.isOpen(), false);
});

test('закрыли, пока считался новый пароль, — остаётся закрыт', async (t) => {
  const s = await stand(t);
  const opening = s.door.open(PASSWORD);
  s.door.close();
  await assert.rejects(opening, /другом окне/);
  assert.equal(s.door.isOpen(), false);
  assert.deepEqual(s.heard, [false]);
});

test('/ws-stats: без права не отдаём и от кривого адреса не падаем', async (t) => {
  const s = await stand(t);
  await s.door.open(PASSWORD);
  const cookie = await s.cookieAfter(PASSWORD);
  const refused = (url, headers = {}, { outside = false, token } = {}) => refuseStats(
    { url, headers: { host: 'localhost:8081', ...headers } }, { door: s.door, isOutside: () => outside, token },
  );
  for (const url of ['//', '///x', 'http://', '/ws-statsx', '/', '*', '//ws-stats', '/WS-STATS']) assert.equal(refused(url, {}, { outside: true }), 404, url);
  assert.equal(refused('/ws-stats'), 0);
  assert.equal(refused('/ws-stats', { origin: 'https://evil.example' }), 403);
  assert.equal(refused('/ws-stats', { host: 'evil.example' }), 401);
  assert.equal(refused('/ws-stats', {}, { token: 'т' }), 401);
  assert.equal(refused('/ws-stats', {}, { outside: true }), 401);
  assert.equal(refused('/ws-stats', { cookie }, { outside: true }), 0);
  assert.equal(refused('/ws-stats?token=abc', { host: 'дом:8791' }, { outside: true, token: 'abc' }), 0);
  assert.equal(refused('/ws-stats?token=', {}, { outside: true, token: '' }), 401);
  assert.equal(refused('/ws-stats?token=no', {}, { outside: true, token: 'abc' }), 401);
});

test('перезапуск: открытый вход остаётся открытым и пускает вошедших, закрытый — закрытым, пароля на диске нет', async (t) => {
  const s = await stand(t);
  await s.door.open(PASSWORD);
  const cookie = await s.cookieAfter(PASSWORD);
  assert.doesNotMatch(fs.readFileSync(path.join(s.dir, 'door.json'), 'utf8'), new RegExp(PASSWORD));
  const again = await stand(t, { dir: s.dir });
  again.door.start();
  assert.deepEqual(again.heard, [true]);
  assert.equal((await again.outside('GET', '/api/x', { cookie })).status, 200);
  again.door.close();
  const third = await stand(t, { dir: s.dir });
  third.door.start();
  assert.deepEqual(third.heard, []);
  fs.writeFileSync(path.join(s.dir, 'door.json'), '{"salt":');
  third.door.start();
  assert.equal(third.door.isOpen(), false);
});
