// Награды насквозь: страница → панель → telemetry → телефон с поддельным Twitch. Телефон считает подпись и ведёт себя по
// docs/memes.md сам, а не кодом сервера.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const express = require('express');
const { createMemes, mountMemes } = require('./memes');
const { createMemesUpload, mountMemesUpload } = require('./memes-upload');
const { createRewards, mountRewards } = require('./rewards');
const { mountRewardsRemote, panelKey } = require('./rewards-remote');
const { fetchImage } = require('./rewards-image');
const { ownPageOnly } = require('./own-page');
const { createStore } = require('../telemetry/store');
const { createIngest } = require('../telemetry/ingest');
const { askPanel } = require('../telemetry/memes');
const telemetry = require('../telemetry/rewards');

const hex = () => crypto.randomBytes(16).toString('hex');
const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });
const until = async (done, what = 'не дождались') => { for (let i = 0; i < 600; i++) { if (await done()) return; await sleep(5); } assert.fail(what); };
const hmac = (password, ...parts) => parts.reduce((h, p) => h.update(p), crypto.createHmac('sha256', password)).digest('hex');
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
const PNG = Buffer.from('\x89PNG\r\n\x1a\nкартинка', 'latin1');
const TIMES = { tick: 10, hold: 200, alive: 400, taken: 600, resend: 40, command: 700, reload: 20, reloadLimit: 500, opened: 1e6, pause: 20, help: 250, second: 2 };
const CHANNEL = { id: '1', login: 'strimer' };

const reward = (id, title, more) => ({ id, title, cost: 100, enabled: true, managed: false, prompt: '', color: '#9147FF', input: false, paused: false, cooldownSec: 0, maxPerStream: 0, maxPerUser: 0, image: null, ...more });
const order = (id, more) => ({ id, rewardId: 'r1', title: 'Вжух', user: 'зритель', cost: 100, at: 1000, state: 'played', auto: false, managed: true, ...more });

// Twitch в объёме, который нужен наградам: названия единственные, мест пятьдесят, чужое не трогать.
function fakeTwitch(rewards = []) {
  const tw = { rewards, created: 0, refuse: null, refunded: [] };
  const own = (id) => {
    const r = tw.rewards.find((x) => x.id === id);
    if (!r) throw Object.assign(new Error(), { code: 'gone' });
    if (!r.managed) throw Object.assign(new Error(), { code: 'not_ours' });
    return r;
  };
  tw.create = (fields) => {
    if (tw.refuse) throw Object.assign(new Error(), { code: tw.refuse });
    if (tw.rewards.some((r) => r.title.toLowerCase() === fields.title.toLowerCase())) throw Object.assign(new Error(), { code: 'title_taken' });
    if (tw.rewards.length >= 50) throw Object.assign(new Error(), { code: 'no_room' });
    tw.created += 1;
    tw.rewards = [...tw.rewards, reward(`new-${tw.created}`, fields.title, { ...fields, managed: true })];
    return tw.rewards.at(-1);
  };
  tw.update = (id, fields) => {
    own(id);
    tw.rewards = tw.rewards.map((r) => (r.id === id ? { ...r, ...fields } : r));
    return tw.rewards.find((r) => r.id === id);
  };
  tw.remove = (id) => { own(id); tw.rewards = tw.rewards.filter((r) => r.id !== id); };
  return tw;
}

async function stand(t, { getImage = async () => PNG, fetch: twitchFetch } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rewards-e2e-'));
  const store = createStore({ dir: path.join(dir, 'telemetry'), freeBytes: async () => 1e12 });
  await store.init();
  const password = store.getPassword();
  const memesDir = path.join(dir, 'panel', 'memes');
  const s = { dir: memesDir, password, phones: [] };
  let web = null;
  let port = 0;

  async function start() {
    const logger = { log() {} };
    s.memes = createMemes({ dir: memesDir, convert: async () => ({ sound: { data: Buffer.from('wav'), ms: 1000 }, frames: null, cut: false }), logger });
    s.memes.open();
    s.rewards = createRewards({ dir: memesDir, memes: s.memes, logger, getImage, fetch: twitchFetch, times: TIMES });
    s.rewards.open();
    const app = express();
    app.use('/api/rewards/remote', express.json({ limit: '1mb' }));
    app.use(express.json());
    mountRewardsRemote(app, { rewards: s.rewards, getPassword: async () => password });
    app.use((req, res, next) => (req.headers.authorization ? next() : res.status(401).end())); // как server.js: остальное — после входа
    app.use('/api', ownPageOnly);
    mountMemes(app, s.memes);
    mountMemesUpload(app, createMemesUpload({ memes: s.memes, logger }));
    mountRewards(app, s.rewards);
    web = http.createServer(app);
    port = await listen(web, port);
  }
  async function stop() {
    s.rewards.close();
    web.closeAllConnections();
    await new Promise((resolve) => { web.close(resolve); });
  }
  await start();
  s.stop = stop;
  s.start = start;
  // fetch ещё помнит соединения с прежней панелью: первый запрос по такому обрывается, пусть это будет не запрос теста.
  s.restart = async () => { await stop(); await start(); await until(() => fetch(`http://127.0.0.1:${port}/`).then(() => true, () => false)); };

  const remote = `http://127.0.0.1:${port}/api/rewards/remote`;
  s.remote = remote;
  const ingest = createIngest({ store, rates: { shared: { rate: 1e6, burst: 1e6 } }, rewards: telemetry.createRewards({ ask: (told, signal) => askPanel(remote, password, told, { label: 'v1-panel-rewards', signal }) }) });
  const phonePort = await listen(ingest);
  t.after(async () => {
    for (const p of s.phones) p.off();
    ingest.closeAllConnections();
    ingest.close();
    await stop();
    fs.rmSync(dir, { recursive: true, force: true });
  });

  // Панель посреди запроса могут перезапустить — страница спросит ещё раз.
  s.get = async (url = '/api/rewards') => {
    for (let i = 0; ; i++) {
      try {
        return await (await fetch(`http://127.0.0.1:${port}${url}`, { headers: { authorization: 'x' } })).json();
      } catch (e) {
        if (i === 20) throw e;
        await sleep(10);
      }
    }
  };
  s.raw = (url, headers = { authorization: 'x' }) => fetch(`http://127.0.0.1:${port}${url}`, { headers });
  s.post = async (what, body, headers = {}) => {
    const res = await fetch(`http://127.0.0.1:${port}/api/rewards/${what}`, { method: 'POST', headers: { authorization: 'x', 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
    return { status: res.status, ...(await res.json()) };
  };
  s.upload = async (name, query = {}) => {
    const res = await fetch(`http://127.0.0.1:${port}/api/memes/files?${new URLSearchParams({ name, ...query })}`, { method: 'POST', headers: { authorization: 'x', 'content-type': 'application/octet-stream' }, body: `ID3${name}` });
    assert.equal(res.status, 200);
    return (await res.json()).id;
  };
  s.fileOf = (id) => JSON.parse(fs.readFileSync(path.join(memesDir, 'memes.json'))).files.find((f) => f.id === id);
  s.transfer = async (id) => (await s.get()).transfers.find((x) => x.id === id);

  // Телефон. on(команда) зовём до выполнения, sent(ответ) — после ответа; lose(ответ) = true — ответ «потерялся».
  s.phone = (twitch, more = {}) => {
    const p = {
      device: hex(), air: false, access: 'ready', channel: CHANNEL, orders: [], got: [], answers: [], results: new Map(), list: undefined, on: async () => {}, lose: () => false, isOn: true, ...more,
    };
    let stopWait = new AbortController();
    p.off = () => { p.isOn = false; stopWait.abort(); };
    p.poke = () => stopWait.abort();
    p.ask = async (signal) => {
      const nonce = hex();
      const time = String(Date.now());
      const rewards = p.list === undefined ? twitch.rewards : p.list;
      const text = JSON.stringify({ nonce, device: p.device, air: p.air, access: p.access, channel: p.channel, rewards, orders: p.orders, results: [...p.results].map(([id, r]) => ({ id, ...r })), place: p.place });
      const res = await fetch(`http://127.0.0.1:${phonePort}/v1/rewards`, {
        method: 'POST', body: text, signal,
        headers: { 'X-Bondcast-Session': 'rewards', 'X-Bondcast-Offset': '0', 'X-Bondcast-Time': time, 'X-Bondcast-Sign': hmac(password, `v1\nrewards\n0\n${time}\n`, text) },
      });
      const body = await res.text();
      assert.equal(res.status, 200, body);
      assert.equal(res.headers.get('x-bondcast-sign'), hmac(password, `v1-rewards\n${nonce}\n${body}`));
      return JSON.parse(body);
    };
    const run = (c) => {
      const { id, do: what, reward: target, ...fields } = c;
      if (what === 'create') {
        const mine = twitch.rewards.find((r) => r.managed && r.title.toLowerCase() === fields.title.toLowerCase());
        return mine ? twitch.update(mine.id, fields) : twitch.create(fields);
      }
      if (what === 'update') return twitch.update(target, fields);
      if (what === 'delete') twitch.remove(target);
      if (what === 'refund') {
        twitch.refunded.push(...c.orders);
        p.orders = p.orders.map((o) => (c.orders.includes(o.id) ? { ...o, state: 'refunded' } : o));
      }
      if (what === 'reload') p.list = undefined;
      return null;
    };
    p.loop = (async () => {
      while (p.isOn) {
        stopWait = new AbortController();
        const answer = await p.ask(stopWait.signal).catch((e) => { if (e instanceof assert.AssertionError) p.broken = e; return null; });
        if (!answer || answer.state !== 'ready') { await sleep(5); continue; }
        p.answers.push(answer);
        if (p.lose(answer)) continue;
        for (const c of answer.commands) {
          p.got.push(c);
          if (p.results.has(c.id)) continue;
          await p.on(c);
          let result;
          try { result = { ok: true, reward: run(c) }; } catch (e) { if (!e.code) throw e; result = { ok: false, code: e.code }; }
          p.results.set(c.id, result);
          await (p.did ? p.did(c) : null);
        }
      }
    })();
    s.phones.push(p);
    return p;
  };
  s.online = () => until(async () => (await s.get()).phone.state === 'online', 'телефон не на связи');
  return s;
}

const kinds = (phone) => phone.got.map((c) => c.do).filter((x) => x !== 'reload');

test('общее место мемов доходит до страницы и переживает перезапуск', async (t) => {
  const s = await stand(t);
  const phone = s.phone(fakeTwitch([reward('r1', 'Вжух')])); // прежняя версия о месте молчит
  await s.online();
  assert.equal((await s.get()).phone.place, null);
  phone.place = { x: 1, y: 0, size: 0.3 };
  phone.poke();
  const isSeen = async (size) => { const { place } = (await s.get()).phone; return Boolean(place) && place.size === size; };
  await until(() => isSeen(0.3));
  phone.place = { x: 0, y: 0.5, size: 0.7 };
  phone.poke();
  await until(() => isSeen(0.7));
  phone.off();
  await s.restart();
  assert.deepEqual((await s.get()).phone.place, phone.place);
});

test('создать, изменить, вернуть баллы, удалить', async (t) => {
  const s = await stand(t);
  assert.deepEqual(await s.get(), { phone: { state: 'never', air: false, access: null, channel: null, place: null }, panel: { state: 'out', channel: null, code: null, uri: null, why: null }, isReady: false, channel: null, used: 0, max: 50, rewards: null, orders: [], transfers: [] });
  assert.deepEqual(await s.post('create', { title: 'Бум', cost: 300 }), { status: 409, error: 'Войдите в Twitch здесь или откройте Bondcast на телефоне' });

  const tw = fakeTwitch([reward('r1', 'Вжух')]);
  const phone = s.phone(tw, { orders: [order('o1'), order('o2', { managed: false }), order('o3', { state: 'closed' })] });
  await s.online();
  const { id, status } = await s.post('create', { title: ' Бум ', cost: 300, prompt: 'Громко', color: '#00FF00', cooldownSec: 30 });
  assert.deepEqual([status, id], [200, 'new-1']);
  assert.deepEqual(phone.got[0], { id: phone.got[0].id, do: 'create', title: 'Бум', cost: 300, prompt: 'Громко', color: '#00FF00', cooldownSec: 30, enabled: true, input: false, maxPerStream: 0, maxPerUser: 0 });
  // Следом страница загружает к ней файл.
  await s.upload('что угодно.mp3', { reward: id });
  assert.deepEqual((await s.get('/api/memes')).rewards.map((r) => [r.id, Boolean(r.meme)]), [['r1', false], ['new-1', true]]);
  await until(() => phone.answers.at(-1).bound.includes('new-1'));

  assert.equal((await s.post('update', { id, enabled: false })).status, 200);
  assert.deepEqual(phone.got.at(-1), { id: phone.got.at(-1).id, do: 'update', reward: 'new-1', enabled: false });
  assert.equal((await s.get()).rewards.find((r) => r.id === id).enabled, false);

  const seen = (await s.get()).orders.map((o) => [o.id, o.canRefund]);
  assert.deepEqual(seen, [['o1', true], ['o2', false], ['o3', false]]);
  assert.equal((await s.post('refund', { orders: ['o1'] })).status, 200);
  assert.deepEqual(tw.refunded, ['o1']);
  await until(async () => (await s.get()).orders[0].state === 'refunded');
  for (const [orders, code] of [[['o1'], 422], [['o2'], 422], [['нет'], 422], [[], 400], ['o1', 400]]) assert.equal((await s.post('refund', { orders })).status, code);

  for (const [what, body, code] of [['update', { id: 'r1', cost: 5 }, 422], ['delete', { id: 'r1' }, 422], ['delete', { id: 'нет' }, 422], ['update', { id }, 400], ['update', { id, cost: 0 }, 400],
    ['create', { title: 'ВЖУХ', cost: 1 }, 422], ['create', { title: 'x'.repeat(46), cost: 1 }, 400], ['create', { cost: 1 }, 400], ['create', { title: 'a', cost: 1, color: 'red' }, 400]]) {
    assert.equal((await s.post(what, body)).status, code, JSON.stringify(body));
  }
  tw.refuse = 'rejected';
  assert.deepEqual(await s.post('create', { title: 'Плохое', cost: 1 }), { status: 422, error: 'Twitch не пропустил название или описание — поменяйте текст' });
  assert.equal((await s.post('delete', { id })).status, 200);
  assert.deepEqual([(await s.get()).used, tw.rewards.map((r) => r.id)], [1, ['r1']]);
  assert.equal(phone.broken, undefined);
});

test('телефон выключен — раздел показывает последнее, и после перезапуска панели', async (t) => {
  const s = await stand(t);
  const phone = s.phone(fakeTwitch([reward('r1', 'Вжух')]), { orders: [order('o1')] });
  await s.online();
  phone.off();
  await until(async () => (await s.get()).phone.state === 'offline');
  await s.restart();
  const seen = await s.get();
  assert.deepEqual(seen.phone, { state: 'offline', air: false, access: 'ready', channel: 'strimer', place: null });
  assert.deepEqual([seen.used, seen.rewards[0].title, seen.orders[0].id], [1, 'Вжух', 'o1']);
  assert.equal((await s.post('update', { id: 'r1', cost: 5 })).status, 409);
  assert.equal((await s.post('transfer', { ids: ['r1'] })).status, 409);
});

test('ответ потерялся — команда приходит снова с тем же id и выполняется один раз', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch();
  let lost = null;
  const phone = s.phone(tw, { lose: (a) => { if (lost || !a.commands.length) return false; lost = a.commands[0]; return true; } });
  await s.online();
  assert.equal((await s.post('create', { title: 'Бум', cost: 1 })).status, 200);
  assert.equal(phone.got[0].id, lost.id);
  assert.equal(tw.created, 1);
});

test('пока телефон выполняет команду, панель не засыпает его повторами', async (t) => {
  const s = await stand(t);
  const phone = s.phone(fakeTwitch(), { lose: (a) => a.commands.length > 0 });
  await s.online();
  const before = phone.answers.length;
  assert.deepEqual(await s.post('create', { title: 'Бум', cost: 1 }), { status: 504, error: 'Ответа пока нет — проверьте через минуту, может быть, всё уже сделано' });
  assert.ok(phone.answers.length - before <= 700 / 40 + 2, `ответов ${phone.answers.length - before}`);
  // Время вышло — команда снята, иначе она сработала бы, когда о ней уже забыли.
  phone.lose = () => false;
  await sleep(100);
  assert.deepEqual(phone.got, []);
});

test('перенос: настройки, картинка и мем переезжают, перезапуск панели на каждой команде — награда одна', async (t) => {
  const s = await stand(t);
  const old = reward('r1', 'Вжух', { cost: 777, prompt: 'Описание', color: '#123456', input: true, cooldownSec: 60, maxPerStream: 3, maxPerUser: 2, image: 'https://static-cdn.jtvnw.net/x.png' });
  const tw = fakeTwitch([old, reward('r2', 'Вжух 2')]);
  // Команда выполнена, а рассказать о ней некому: панель перезапускают ровно в этот миг.
  let restarts = 0;
  const phone = s.phone(tw, { did: async (c) => { if (c.do === 'reload') return; restarts += 1; await s.restart(); } });
  await s.online();
  const byHand = await s.upload('совсем другое.mp3', { reward: 'r1' });
  await until(async () => !(await s.get('/api/memes')).busy);

  assert.equal((await s.post('transfer', { ids: ['r1'] })).status, 200);
  assert.deepEqual(await s.transfer('r1'), { id: 'r1', title: 'Вжух', step: 'waiting_delete', why: null, hasImage: true, left: true });
  const image = await s.raw('/api/rewards/transfer/r1/image');
  assert.deepEqual([image.headers.get('content-type'), Buffer.from(await image.arrayBuffer())], ['image/png', PNG]);
  await until(() => phone.got.filter((c) => c.do === 'reload').length > 2);
  assert.equal(tw.created, 0);
  await s.restart();
  assert.equal((await s.transfer('r1')).step, 'waiting_delete');

  tw.rewards = tw.rewards.filter((r) => r.id !== 'r1');
  await until(async () => (await s.transfer('r1')).step === 'done', 'перенос не закончился');
  assert.deepEqual([tw.created, restarts], [1, 2]);
  assert.deepEqual(tw.rewards.find((r) => r.managed), { ...old, id: 'new-1', managed: true, image: null });
  const [create, update] = phone.got.filter((c) => c.do !== 'reload');
  assert.deepEqual([create.do, create.enabled, update.do, update.reward, update.enabled], ['create', false, 'update', 'new-1', true]);
  assert.deepEqual([s.fileOf(byHand).reward, s.fileOf(byHand).manual], ['new-1', true]);
  assert.equal((await s.get('/api/memes')).rewards.find((r) => r.id === 'new-1').meme.files[0].id, byHand);
  assert.equal((await s.transfer('r1')).hasImage, true);
});

test('награда, которая читает вслух: текст у зрителя просим и у своей, и у перенесённой', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Озвучить текст')]);
  const phone = s.phone(tw);
  await s.online();
  await s.post('create', { title: 'Своя', cost: 100, input: true });
  assert.equal(tw.rewards.at(-1).input, true);
  await s.post('update', { id: 'new-1', input: false });
  await s.post('update', { id: 'new-1', input: true });
  assert.equal(tw.rewards.at(-1).input, true);

  s.memes.speak('r1', true);
  // Телефон узнаёт сразу, хотя списка мемов посреди эфира не берёт.
  await until(() => phone.answers.at(-1).speak.includes('r1'));
  await s.post('transfer', { ids: ['r1'] });
  tw.rewards = tw.rewards.filter((r) => r.id !== 'r1');
  await until(async () => (await s.transfer('r1')).step === 'done');
  const made = tw.rewards.at(-1);
  assert.deepEqual([made.title, made.input, made.enabled, s.memes.isSpoken(made.id), s.memes.bound()], ['Озвучить текст', true, true, true, [made.id]]);
});

test('панель падает снова и снова посреди переноса — награда всё равно одна', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух'), reward('r2', 'Бум')]);
  s.phone(tw);
  await s.online();
  const files = [await s.upload('Вжух.mp3'), await s.upload('Бум.mp3')];
  await s.post('transfer', { ids: ['r1', 'r2'] });
  tw.rewards = [];
  for (let i = 0; i < 12; i++) {
    await sleep(5 + i * 3);
    await s.restart();
  }
  await until(async () => (await s.get()).transfers.every((x) => x.step === 'done'));
  assert.equal(tw.created, 2);
  assert.ok(tw.rewards.every((r) => r.enabled));
  assert.deepEqual(files.map((id) => tw.rewards.find((r) => r.id === s.fileOf(id).reward).title), ['Вжух', 'Бум']);
});

test('на диске нет места — перенос ждёт на своём шаге и потом заканчивается', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух')]);
  const phone = s.phone(tw);
  await s.online();
  const file = await s.upload('Вжух.mp3');
  await until(async () => !(await s.get('/api/memes')).busy);
  await s.post('transfer', { ids: ['r1'] });
  const block = (name) => { // писать некуда
    fs.mkdirSync(path.join(s.dir, `${name}.tmp`));
    return () => fs.rmdirSync(path.join(s.dir, `${name}.tmp`));
  };
  const [freeSteps, freeMemes] = [block('transfers.json'), block('memes.json')];
  tw.rewards = [];
  await sleep(150);
  assert.deepEqual([tw.created, (await s.transfer('r1')).step], [0, 'waiting_delete']); // шаг не записан — ничего и не делаем
  freeSteps();
  await until(() => tw.created === 1);
  await sleep(100);
  assert.deepEqual([kinds(phone), (await s.transfer('r1')).step], [['create'], 'creating']); // мем не переехал — новую ещё не включаем
  freeMemes();
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.deepEqual([tw.created, s.fileOf(file).reward], [1, 'new-1']);
});

test('перенос выключенной награды: новая остаётся выключенной', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух', { enabled: false })]);
  const phone = s.phone(tw);
  await s.online();
  await s.post('transfer', { ids: ['r1'] });
  tw.rewards = [];
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.deepEqual([tw.rewards[0].enabled, kinds(phone)], [false, ['create']]);
});

test('удаление не угадываем: список неизвестен, чужой канал, вход пропал, давний список', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух')]);
  const phone = s.phone(tw);
  await s.online();
  await s.post('transfer', { ids: ['r1'] });
  const still = async (what) => { phone.poke(); await sleep(150); assert.deepEqual([(await s.transfer('r1')).step, tw.created], ['waiting_delete', 0], what); };

  phone.on = async (c) => { while (c.do === 'reload' && phone.isOn) await sleep(10); }; // перечитать он сейчас не может
  phone.list = null;
  await still('список неизвестен');
  phone.off();

  const other = s.phone(fakeTwitch([]), { channel: { id: '2', login: 'drugoy' } });
  await until(async () => (await s.get()).phone.channel === 'drugoy');
  await still('чужой канал');
  assert.match((await s.transfer('r1')).why, /другой канал/);
  other.off();

  const loggedOut = s.phone(tw, { access: 'login', list: [] });
  await until(async () => (await s.get()).phone.access === 'login');
  await still('вход пропал');
  loggedOut.off();

  // Второй телефон того же канала проснулся со списком, где награды ещё не было: просим перечитать, она на месте.
  const stale = s.phone(tw, { list: [] });
  await until(() => stale.got.some((c) => c.do === 'reload'));
  await still('давний список');
  tw.rewards = [];
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.equal(tw.created, 1);
});

test('удалил старую и сразу нажал «Не переносить»: настройки не пропадают', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух', { cost: 777 }), reward('r2', 'Бум')]);
  const phone = s.phone(tw);
  await s.online();
  await s.post('transfer', { ids: ['r1', 'r2'] });
  phone.list = tw.rewards; // о новостях телефон ещё не рассказал
  tw.rewards = tw.rewards.filter((r) => r.id !== 'r1');
  assert.equal((await s.post('transfer/cancel', { id: 'r1' })).status, 422);
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.equal(tw.rewards.find((r) => r.managed).cost, 777);
  assert.equal((await s.post('transfer/cancel', { id: 'r2' })).status, 200);
  assert.ok(tw.rewards.some((r) => r.id === 'r2'));
  phone.off();
  await s.restart();
  assert.equal((await s.post('transfer/cancel', { id: 'r2' })).status, 404);
});

test('переносится всё, что разрешает сам Twitch: 45 эмодзи в названии, цена до предела', async (t) => {
  const s = await stand(t);
  const title = '🔥'.repeat(45);
  const tw = fakeTwitch([reward('r1', title, { cost: 2147483647, prompt: '🔥'.repeat(200) })]);
  s.phone(tw);
  await s.online();
  assert.equal((await s.post('transfer', { ids: ['r1'] })).status, 200);
  tw.rewards = [];
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.deepEqual([tw.rewards[0].title, tw.rewards[0].cost], [title, 2147483647]);
});

test('телефон узнаёт о новом меме сразу, а не когда его откроют заново', async (t) => {
  const s = await stand(t);
  const phone = s.phone(fakeTwitch([reward('r1', 'Вжух'), reward('r2', 'Бум')]));
  await s.online();
  await s.upload('Вжух.mp3');
  const { version } = s.memes.forPhone({ rewards: null, have: 0 });
  await until(() => phone.answers.at(-1).library === version);
  const before = phone.answers.length;
  await s.upload('Бум.mp3');
  await until(() => phone.answers.at(-1).library !== version, 'новой библиотеки не дождались');
  assert.ok(phone.answers.length - before <= 2);
  await sleep(50);
  assert.ok(phone.answers.length - before <= 3, 'без перемен панель держит запрос');
});

test('место или название заняты: сам повторит, через время попросит помощи, название можно поправить', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух'), reward('r2', 'Бум')]);
  const phone = s.phone(tw);
  await s.online();
  tw.refuse = 'title_taken';
  assert.equal((await s.post('transfer', { ids: ['r1', 'r2'] })).status, 200);
  tw.rewards = tw.rewards.filter((r) => r.id !== 'r1');
  await until(() => phone.got.filter((c) => c.do === 'create').length > 1);
  assert.equal((await s.transfer('r1')).step, 'creating');
  assert.equal((await s.post('transfer/cancel', { id: 'r1' })).status, 422); // старой нет — настройки только здесь
  await until(async () => (await s.transfer('r1')).step === 'needs_help');
  assert.equal((await s.transfer('r1')).why, 'Награда с таким названием уже есть');
  const tries = phone.got.length;
  tw.refuse = 'rejected';
  await s.post('transfer/retry', { id: 'r1' });
  await until(async () => (await s.transfer('r1')).step === 'needs_help' && phone.got.length > tries);
  assert.match((await s.transfer('r1')).why, /не пропустил название/);
  await s.restart();
  await s.online();
  assert.equal((await s.transfer('r1')).step, 'needs_help');
  tw.refuse = null;
  assert.equal((await s.post('transfer/retry', { id: 'r1', title: '' })).status, 400);
  await s.post('transfer/retry', { id: 'r1', title: 'Вжух новый' });
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.ok(tw.rewards.some((r) => r.managed && r.title === 'Вжух новый' && r.enabled));

  assert.equal((await s.post('transfer/cancel', { id: 'r2' })).status, 200);
  assert.deepEqual([(await s.get()).transfers.map((x) => x.id), fs.readdirSync(path.join(s.dir, 'images'))], [['r1'], []]);
  assert.equal((await s.post('transfer/cancel', { id: 'r2' })).status, 404);
});

test('новую удалили раньше, чем она включилась: создаём снова, мем не теряем', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух')]);
  const phone = s.phone(tw, { on: async (c) => { if (c.do === 'update' && tw.created === 1) tw.rewards = []; } });
  await s.online();
  const file = await s.upload('Вжух.mp3');
  await s.post('transfer', { ids: ['r1'] });
  tw.rewards = [];
  await until(async () => (await s.transfer('r1')).step === 'needs_help');
  assert.match((await s.transfer('r1')).why, /удалили/);
  await s.post('transfer/retry', { id: 'r1' });
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.deepEqual([s.fileOf(file).reward, kinds(phone)], ['new-2', ['create', 'update', 'create', 'update']]);
});

test('переносить можно только старую награду, картинка не обязательна', async (t) => {
  const s = await stand(t, { getImage: async () => null });
  s.phone(fakeTwitch([reward('r1', 'Вжух', { image: 'https://static-cdn.jtvnw.net/x.png' }), reward('r2', 'Своя', { managed: true })]));
  await s.online();
  for (const [ids, code] of [[['r2'], 422], [['нет'], 422], [[], 400], [['r1', 'r1'], 400], ['r1', 400]]) assert.equal((await s.post('transfer', { ids })).status, code);
  const both = await Promise.all([s.post('transfer', { ids: ['r1'] }), s.post('transfer', { ids: ['r1'] })]);
  assert.deepEqual(both.map((r) => r.status), [200, 200]);
  const { transfers } = await s.get();
  assert.deepEqual(transfers.map((x) => [x.id, x.hasImage]), [['r1', false]]);
  assert.equal((await s.raw('/api/rewards/transfer/r1/image')).status, 404);
});

test('два телефона: команду получает тот, что в эфире, а второй знает, что уже сыграно', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух')]);
  const street = s.phone(tw, { air: true, orders: [order('o1'), order('o2', { state: 'waiting' })] });
  const home = s.phone(tw, { orders: [order('o1', { state: 'waiting' }), order('o2', { state: 'waiting' })] });
  await until(() => home.answers.length && home.answers.at(-1).played.length);
  assert.deepEqual(home.answers.at(-1).played, ['o1']);
  assert.deepEqual(street.answers.at(-1).played, []);
  assert.deepEqual((await s.get()).orders.map((o) => [o.id, o.state]), [['o1', 'played'], ['o2', 'waiting']]);
  await s.post('create', { title: 'Бум', cost: 1 });
  assert.deepEqual([street.got.length, home.got.length], [1, 0]);

  // Телефон с улицы выключили, панель перезапустили: о сыгранном она помнит, иначе второй вернул бы за него баллы.
  street.off();
  await s.restart();
  const seen = home.answers.length;
  await until(() => home.answers.length > seen);
  assert.deepEqual(home.answers.at(-1).played, ['o1']);
  await until(async () => (await s.post('create', { title: 'Хлоп', cost: 1 })).status === 200);
  assert.equal(home.got.length, 1);

  // Заказ видел только телефон с улицы — просить второй бесполезно.
  street.orders = [];
  home.orders = [];
  home.poke();
  await until(() => home.answers.length > seen + 2);
  assert.equal((await s.post('refund', { orders: ['o1'] })).status, 409);
});

test('взял команду и пропал: сначала ждём его, потом отдаём другому, награда одна', async (t) => {
  const s = await stand(t);
  const tw = fakeTwitch([reward('r1', 'Вжух')]);
  const first = s.phone(tw, { air: true });
  await s.online();
  await s.post('transfer', { ids: ['r1'] });
  first.did = async (c) => { if (c.do === 'create') first.off(); }; // создал и сел аккумулятор
  tw.rewards = [];
  await until(() => !first.isOn);
  const second = s.phone(tw);
  await sleep(300);
  assert.deepEqual(kinds(second), []);
  await until(async () => (await s.transfer('r1')).step === 'done');
  assert.deepEqual([tw.created, kinds(second)], [1, ['create', 'update']]);
  assert.equal(kinds(second)[0] && second.got.find((c) => c.do === 'create').id, first.got.find((c) => c.do === 'create').id);
});

test('чужим вход закрыт', async (t) => {
  const s = await stand(t);
  assert.equal((await s.raw('/api/rewards', {})).status, 401);
  assert.equal((await s.post('delete', { id: 'r1' }, { origin: 'http://evil.example' })).status, 403);
  assert.equal((await s.post('delete', { id: 'r1' }, { 'content-type': 'text/plain' })).status, 415);
  const ask = (headers, body = '{}') => fetch(s.remote, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body }).then((r) => r.status);
  const key = panelKey(s.password);
  assert.deepEqual([await ask({}), await ask({ 'x-bondcast-key': 'x' }), await ask({ 'x-bondcast-key': key, origin: 'http://evil.example' }), await ask({ 'x-bondcast-key': key })], [403, 403, 403, 400]);
  assert.notEqual(key, require('./memes-remote').panelKey(s.password));
});

test('картинка: только с Twitch, без перенаправлений, до мегабайта и только картинка', async (t) => {
  const pages = { '/ok': PNG, '/svg': '<svg onload=alert(1)>', '/big': Buffer.concat([PNG, Buffer.alloc(1024 * 1024)]), '/jpg': Buffer.from([0xff, 0xd8, 0xff, 0xe0]), '/webp': 'RIFF0000WEBPVP8 ' };
  const web = http.createServer((req, res) => {
    if (req.url === '/away') { res.writeHead(302, { location: '/ok' }); return res.end(); }
    if (req.url === '/slow') return undefined;
    res.writeHead(pages[req.url] ? 200 : 404, { 'content-type': 'image/png' });
    return res.end(pages[req.url] || PNG);
  });
  const port = await listen(web);
  t.after(() => { web.closeAllConnections(); web.close(); });
  const load = (name) => fetchImage(`https://static-cdn.jtvnw.net/${name}`, { limitMs: 300, get: (url, o) => fetch(`http://127.0.0.1:${port}${new URL(url).pathname}`, o) });
  assert.deepEqual(await load('ok'), PNG);
  for (const name of ['jpg', 'webp']) assert.ok(await load(name), name);
  for (const name of ['svg', 'big', 'away', 'slow', 'нет']) assert.equal(await load(name), null, name);
  const never = () => assert.fail('пошли по чужому адресу');
  for (const url of ['http://static-cdn.jtvnw.net/ok', 'https://evil.example/ok', 'https://static-cdn.jtvnw.net@evil.example/ok', null]) assert.equal(await fetchImage(url, { get: never }), null);
});
