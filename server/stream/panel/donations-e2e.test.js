// Донаты насквозь: страница → панель → telemetry → телефон. Телефон считает подпись и ведёт себя по docs/donations.md сам, а не
// кодом сервера.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const express = require('express');
const { createDonations, mountDonations, mountDonationsRemote, LABEL } = require('./donations');
const { panelKey } = require('./phone-remote');
const { ownPageOnly } = require('./own-page');
const { createStore } = require('../telemetry/store');
const { createIngest } = require('../telemetry/ingest');
const { askPanel } = require('../telemetry/memes');
const telemetry = require('../telemetry/donations');

const hex = () => crypto.randomBytes(16).toString('hex');
const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });
const until = async (done, what = 'не дождались') => { for (let i = 0; i < 600; i++) { if (await done()) return; await sleep(5); } assert.fail(what); };
const hmac = (password, ...parts) => parts.reduce((h, p) => h.update(p), crypto.createHmac('sha256', password)).digest('hex');
const listen = (server) => new Promise((resolve) => { server.listen(0, '127.0.0.1', () => resolve(server.address().port)); });
const TIMES = { hold: 200, alive: 150, fresh: 50, resend: 40, command: 300, tick: 10 };
const donation = (id, more) => ({ id, name: 'Лена', amount: '500 ₽', text: 'Привет!', isVoice: false, at: 1000 + id, state: 'shown', ...more });

async function stand(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'donations-e2e-'));
  const store = createStore({ dir, freeBytes: async () => 1e12 });
  await store.init();
  const password = store.getPassword();
  const s = { password, phones: [], logs: [] };
  let web;
  let panelPort;

  async function start() {
    s.donations = createDonations({ logger: { log: (...said) => s.logs.push(said.join(' ')) }, times: TIMES });
    const app = express();
    app.use('/api/donations/remote', express.json({ limit: '1mb' }));
    app.use(express.json());
    mountDonationsRemote(app, { donations: s.donations, getPassword: async () => password });
    app.use((req, res, next) => (req.headers.authorization ? next() : res.status(401).end())); // как server.js: остальное — после входа
    app.use('/api', ownPageOnly);
    mountDonations(app, s.donations);
    web = http.createServer(app);
    panelPort = await listen(web);
  }
  s.stop = async () => { s.donations.close(); web.closeAllConnections(); await new Promise((r) => { web.close(r); }); };
  s.restart = async () => { await s.stop(); await start(); };
  await start();

  const ingest = createIngest({ store, rates: { shared: { rate: 1e6, burst: 1e6 } },
    donations: telemetry.createDonations({ ask: (told, signal) => askPanel(`http://127.0.0.1:${panelPort}/api/donations/remote`, password, told, { label: LABEL, signal }) }) });
  const phonePort = await listen(ingest);
  t.after(async () => {
    for (const p of s.phones) p.off();
    ingest.closeAllConnections();
    ingest.close();
    await s.stop();
    fs.rmSync(dir, { recursive: true, force: true });
  });

  s.raw = (url, options = {}) => fetch(`http://127.0.0.1:${panelPort}${url}`, options);
  s.get = async () => (await s.raw('/api/donations', { headers: { authorization: 'x' } })).json();
  s.post = async (what, body, headers = {}) => {
    const res = await s.raw(`/api/donations/${what}`, { method: 'POST', headers: { authorization: 'x', 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
    return { status: res.status, ...(await res.json()) };
  };
  s.online = () => until(async () => (await s.get()).phone.isOnline, 'телефон не на связи');

  s.phone = (donations, more = {}) => {
    const p = { device: hex(), air: false, isOn: true, isDeaf: false, sent: [], got: [], known: undefined, results: new Map(),
      state: { login: 'live', enabled: true, voice: true, volume: 100, donations }, ...more };
    let wait = new AbortController();
    p.off = () => { p.isOn = false; wait.abort(); };
    p.change = (next) => { Object.assign(p.state, next); wait.abort(); };
    async function ask(signal) {
      const version = crypto.createHash('sha256').update(JSON.stringify(p.state)).digest('hex').slice(0, 32);
      const nonce = hex();
      const time = String(Date.now());
      const isFresh = p.known === undefined || p.known === version;
      const told = { nonce, device: p.device, air: p.air, version, snapshot: isFresh ? null : p.state, results: [...p.results.values()] };
      const text = JSON.stringify(told);
      p.sent.push(told.snapshot);
      const res = await fetch(`http://127.0.0.1:${phonePort}/v1/donations`, { method: 'POST', body: text, signal,
        headers: { 'X-Bondcast-Session': 'donations', 'X-Bondcast-Offset': '0', 'X-Bondcast-Time': time, 'X-Bondcast-Sign': hmac(password, `v1\ndonations\n0\n${time}\n`, text) } });
      const body = await res.text();
      assert.equal(res.headers.get('x-bondcast-sign'), hmac(password, `v1-donations\n${nonce}\n${body}`));
      return JSON.parse(body);
    }
    function run({ id, do: what, donation: about, ...fields }) {
      const found = p.state.donations.find((d) => d.id === about);
      if (what === 'replay' && !found) return { id, ok: false, code: 'gone' };
      if (what === 'replay') p.state.donations = p.state.donations.map((d) => (d === found ? { ...d, state: 'playing' } : d));
      if (what === 'skip') p.state.donations = p.state.donations.map((d) => (d === found ? { ...d, state: 'not_shown' } : d));
      if (what === 'set') Object.assign(p.state, fields);
      return { id, ok: true };
    }
    (async () => {
      while (p.isOn) {
        wait = new AbortController();
        const answer = await ask(wait.signal).catch(() => null);
        if (!answer || answer.state !== 'ready') {
          if (!wait.signal.aborted) p.known = undefined;
          await sleep(5);
          continue;
        }
        p.known = answer.known;
        p.results.clear();
        for (const c of answer.commands) {
          p.got.push(c);
          if (!p.isDeaf) p.results.set(c.id, run(c));
        }
      }
    })();
    s.phones.push(p);
    return p;
  };
  return s;
}

test('список, показ ещё раз, пропуск и настройки', async (t) => {
  const s = await stand(t);
  assert.deepEqual(await s.get(), { phone: { isOnline: false, at: null }, login: null, donations: [] });
  assert.deepEqual(await s.post('replay', { id: 1 }), { status: 409, error: 'Телефон не на связи. Открой на нём Bondcast' });
  const phone = s.phone([donation(2, { state: 'not_shown' }), donation(1)]);
  await s.online();
  const { phone: { isOnline }, ...rest } = await s.get();
  assert.deepEqual([isOnline, rest], [true, phone.state]);

  // Ответ на нажатие приходит вместе со свежим снимком: странице ждать следующего опроса незачем.
  assert.deepEqual(await s.post('replay', { id: 1 }), { status: 200, ok: true });
  assert.equal((await s.get()).donations[1].state, 'playing');
  assert.equal((await s.post('skip', { id: 1 })).status, 200);
  assert.equal((await s.get()).donations[1].state, 'not_shown');
  assert.equal((await s.post('set', { volume: 40, voice: false, лишнее: 1 })).status, 200);
  assert.deepEqual([phone.state.volume, phone.state.voice, (await s.get()).volume], [40, false, 40]);
  assert.deepEqual(phone.got.map(({ id, ...c }) => c), [{ do: 'replay', donation: 1 }, { do: 'skip', donation: 1 }, { do: 'set', voice: false, volume: 40 }]);

  assert.deepEqual(await s.post('replay', { id: 9 }), { status: 422, error: 'Этого доната на телефоне уже нет' });
  for (const [what, body] of [['replay', { id: '1' }], ['skip', {}], ['set', {}], ['set', { volume: 101 }], ['set', { enabled: 'да' }]]) assert.equal((await s.post(what, body)).status, 400);
});

test('место карточки: у прежнего телефона его нет, у нового меняется из панели', async (t) => {
  const s = await stand(t);
  const phone = s.phone([]);
  await s.online();
  assert.equal('place' in (await s.get()), false);
  phone.change({ place: { x: 0.5, y: 0.9 } });
  await until(async () => Boolean((await s.get()).place));
  assert.deepEqual(await s.post('set', { place: { x: 0, y: 0.25 } }), { status: 200, ok: true });
  assert.deepEqual([phone.got.map(({ id, ...c }) => c), (await s.get()).place], [[{ do: 'set', place: { x: 0, y: 0.25 } }], { x: 0, y: 0.25 }]);
  for (const place of [null, 1, [0, 1], {}, { x: 0.5 }, { x: 0.5, y: 0.5, size: 1 }, { x: '0', y: 0 }, { x: -0.01, y: 0 }, { x: 0, y: 1.01 }]) assert.equal((await s.post('set', { place })).status, 400, JSON.stringify(place));
  assert.equal(phone.got.length, 1);
});

test('снимок уходит, только когда изменился, а после перезапуска панели — заново', async (t) => {
  const s = await stand(t);
  const phone = s.phone([donation(1)]);
  await s.online();
  await until(() => phone.sent.length >= 5);
  assert.equal(phone.sent.filter(Boolean).length, 1);
  phone.change({ donations: [donation(2), donation(1)] });
  await until(async () => (await s.get()).donations.length === 2);
  assert.equal(phone.sent.filter(Boolean).length, 2);
  await s.restart();
  await until(async () => (await s.get()).donations.length === 2);
  assert.equal(phone.sent.filter(Boolean).length, 3);
});

test('телефон ушёл — список остаётся, а кнопки говорят, что не дошло', async (t) => {
  const s = await stand(t);
  const phone = s.phone([donation(1)]);
  await s.online();
  phone.isDeaf = true; // взял и пропал: мог и выполнить
  assert.deepEqual(await s.post('skip', { id: 1 }), { status: 504, error: 'Телефон не ответил, но мог успеть. Проверь, прежде чем повторять' });
  phone.off();
  await until(async () => !(await s.get()).phone.isOnline);
  const seen = await s.get();
  assert.deepEqual([seen.donations.length, Date.now() - seen.phone.at < 5000], [1, true]);
  assert.equal((await s.post('set', { enabled: false })).status, 409);
});

test('телефонов два — слушаем того, что в эфире', async (t) => {
  const s = await stand(t);
  const home = s.phone([donation(1)]);
  await s.online();
  const street = s.phone([donation(2)], { air: true });
  await until(async () => (await s.get()).donations[0].id === 2);
  await s.post('set', { volume: 10 });
  assert.deepEqual([home.got.length, street.state.volume], [0, 10]);
  street.off();
  await until(async () => (await s.get()).donations[0].id === 1);
});

test('приложение открыли заново — слушаем новое, хотя прежнее ещё числится на связи', async (t) => {
  let ms = 0;
  const donations = createDonations({ logger: { log() {} }, now: () => ms });
  t.after(() => donations.close());
  const told = (device, id) => donations.poll({ device, air: false, version: 'в', snapshot: { donations: [donation(id)] }, results: [] });
  const old = told('a', 1);
  told('b', 2);
  assert.equal(donations.view().donations[0].id, 1); // оба на связи — прежний
  old.leave();
  ms = 4000;
  assert.equal(donations.view().donations[0].id, 2);
});

test('раздел открыли — телефон узнаёт сразу, а команду, которую не взял, можно повторить', async (t) => {
  let ms = 0;
  const donations = createDonations({ logger: { log() {} }, now: () => ms, times: { tick: 5 } });
  t.after(() => donations.close());
  const ask = (more) => donations.poll({ device: 'a', air: true, version: 'в', snapshot: null, results: [], ...more });
  assert.equal((await Promise.race([ask({ snapshot: { donations: [donation(1)] } }).answer, sleep(50)])), undefined); // раздел закрыт — держим
  const held = ask();
  donations.view();
  assert.deepEqual(await held.answer, { state: 'ready', known: 'в', isOpen: true, commands: [] });
  const next = ask();
  assert.equal(await Promise.race([next.answer, sleep(50)]), undefined); // уже знает
  next.leave();
  const failed = assert.rejects(donations.skip({ id: 1 }), { status: 504, message: 'Не дошло до телефона. Попробуй ещё раз' });
  ms += 10000;
  await failed;
  donations.view();
  ms += 5000;
  assert.equal((await ask({ version: 'г' }).answer).isOpen, false); // закрыли
});

test('чужим вход закрыт, в журнале нет ни имён, ни сумм', async (t) => {
  const s = await stand(t);
  s.phone([donation(1)]);
  await s.online();
  assert.equal((await s.raw('/api/donations')).status, 401);
  assert.equal((await s.post('skip', { id: 1 }, { origin: 'http://evil.example' })).status, 403);
  assert.equal((await s.post('skip', { id: 1 }, { 'content-type': 'text/plain' })).status, 415);
  const ask = (headers, body = '{}') => s.raw('/api/donations/remote', { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body }).then((r) => r.status);
  const key = panelKey(s.password, LABEL);
  assert.deepEqual([await ask({}), await ask({ 'x-bondcast-key': panelKey(s.password, 'v1-panel-rewards') }), await ask({ 'x-bondcast-key': key, origin: 'http://evil.example' }), await ask({ 'x-bondcast-key': key })], [403, 403, 403, 400]);
  await s.post('replay', { id: 1 });
  assert.deepEqual(s.logs, ['panel info донаты: повторить — готово']);
});
