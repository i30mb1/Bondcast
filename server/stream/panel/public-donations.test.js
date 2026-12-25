// Раздел «Донаты» в браузере: что сказано о телефоне и голосе, что уходит на сервер, когда опрос молчит.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const src = fs.readFileSync(path.join(__dirname, 'public', 'donations.js'), 'utf8').replace(/\r\n/g, '\n');
const plain = (v) => JSON.parse(JSON.stringify(v));
const VIEW = { phone: { isOnline: true, at: 5 }, login: 'live', enabled: true, voice: true, volume: 100, donations: [{ id: 1 }] };

// Без последнего блока: он вешает обработчики на страницу. Рисование проверяют глазами.
function page(view = VIEW) {
  const env = { asked: [], sent: [], view, nudged: 0 };
  const ctx = vm.createContext({
    console, uiState: { section: 'donations' }, document: { hidden: false, addEventListener() {} }, setInterval() {}, memesEl: () => null, nudge: () => { env.nudged += 1; }, rewardsTime: (at) => `в ${at}`, MEMES_SILENT: 'Панель не ответила',
    memesAsk: async (url) => { env.asked.push(url); if (env.isDown) throw new Error('нет'); return url === '/api/donations' ? env.view : env.voice; },
    memesSendJson: async (url, body) => { env.sent.push([url, plain(body)]); if (env.fail) throw new Error(env.fail); await (env.wait || null); return { ok: true }; },
    fetch: async (url, { body }) => { env.sent.push([url, JSON.parse(body)]); return { ok: !env.refusal, json: async () => env.refusal || { state: 'installing' } }; },
  });
  vm.runInContext(src.slice(0, src.indexOf('\n{\n')), ctx);
  vm.runInContext('donationsDraw = () => {};', ctx);
  env.stub = (memesEl) => { ctx.memesEl = memesEl; };
  env.run = (code) => vm.runInContext(code, ctx);
  env.run(`donationsView = ${JSON.stringify(view)}`);
  return env;
}

test('строка состояния', () => {
  const say = (more, misses = 0) => { const p = page({ ...VIEW, ...more }); p.run(`donationsMisses = ${misses}`); return plain(p.run('donationsSay()')); };
  assert.deepEqual(say({}), ['ok', 'DonationAlerts подключён']);
  assert.match(say({ login: 'logged_out' })[1], /^Войдите на телефоне: «На кадре» → «Войти в DonationAlerts»$/);
  assert.match(say({ login: 'login' })[1], /заново/);
  // донаты выключены — кнопки входа на телефоне ещё нет
  for (const login of ['login', 'logged_out']) assert.match(say({ login, enabled: false })[1], /: «На кадре» → включить «Донаты» → «Войти в DonationAlerts»$/);
  assert.equal(say({ phone: { isOnline: false, at: 7 } })[1], 'Телефон не на связи. Список на в 7');
  assert.equal(say({ phone: { isOnline: false, at: null }, login: null, donations: [] })[1], 'Телефон не на связи');
  assert.match(say({}, 2)[1], /Панель не отвечает/);
});

test('голос: что сказать под «Читать вслух»', () => {
  const p = page();
  const say = (status) => plain(p.run('donationsVoiceSay')({ step: null, percent: null, error: null, works: false, outdated: false, installed: false, ...status }));
  assert.equal(say({ state: 'ready', works: true, installed: true }), null);
  assert.deepEqual(say({ state: 'not_installed' }), { note: 'Пока голосом телефона', button: 'Установить голос', act: 'install' });
  assert.equal(say({ state: 'installing', step: 'Скачиваю голос', percent: 35 }).note, 'Скачиваю голос, 35%');
  assert.equal(say({ state: 'installing', step: 'Готовлюсь' }).note, 'Готовлюсь…');
  assert.deepEqual(say({ state: 'no_gpu', error: 'Нет карты' }), { note: 'Пока голосом телефона. Нет карты' });
  assert.deepEqual(say({ state: 'outdated', works: true, outdated: true, installed: true }), { note: '', button: 'Обновить голос', act: 'install' });
  assert.equal(say({ state: 'off', installed: true }).act, 'on');
  assert.deepEqual([say({ state: 'failed', error: 'Нет места' }).act, say({ state: 'failed', error: 'Остановлен', installed: true }).act], ['install', 'on']);
});

test('ползунок двигали, пока телефон отвечал, — следом уходит последнее', async () => {
  const p = page();
  let go;
  p.wait = new Promise((r) => { go = r; });
  const first = p.run("donationsSet('volume', 50)");
  p.run("donationsSet('volume', 40)");
  p.run("donationsSet('volume', 30)");
  assert.equal(p.run("donationsNow('volume')"), 30);
  go();
  await first;
  assert.deepEqual(p.sent.map(([, body]) => body.volume), [50, 30]);
  assert.equal(p.run("donationsNow('volume')"), 100); // дальше — то, что говорит телефон
});

test('не дошло — выбранное возвращается, причина на экране', async () => {
  const p = page();
  p.fail = 'Не дошло до телефона';
  await p.run("donationsSet('enabled', false)");
  assert.deepEqual([p.run("donationsNow('enabled')"), p.run("donationsSaid('set')")], [true, 'Не дошло до телефона']);
  await Promise.all([p.run("donationsRun(1, 'replay', { id: 1 })"), p.run("donationsRun(1, 'replay', { id: 1 })")]);
  assert.deepEqual([p.sent.length, p.run('donationsSaid(1)')], [2, 'Не дошло до телефона']);
});

test('ошибка «Пропустить» остаётся у своего доната и сама уходит', async () => {
  const p = page();
  p.fail = 'Не дошло до телефона';
  await p.run("donationsRun(donationsSkipKey({ id: 1 }), 'skip', { id: 1 })");
  assert.deepEqual([p.run('donationsSaid(donationsSkipKey({ id: 1 }))'), p.run('donationsSaid(donationsSkipKey({ id: 2 }))'), p.run('donationsSaid(1)')], ['Не дошло до телефона', '', '']);
  p.run('donationsErrors.get(donationsSkipKey({ id: 1 })).at -= DONATIONS_ERROR_MS');
  assert.equal(p.run('donationsSaid(donationsSkipKey({ id: 1 }))'), '');
});

test('место на кадре уходит сразу, как отпустили, а не дошло — возвращается', async () => {
  const p = page({ ...VIEW, place: { x: 0.5, y: 0.9 } });
  const els = {};
  p.stub((id) => { els[id] = els[id] || { replaceChildren() {}, setAttribute() {} }; return els[id]; });
  const seen = [];
  p.run('(o) => Object.assign(globalThis, o)')({ memesNode: () => ({}), rewardsCard: () => ({}), rewardsStage: (options) => { Object.assign(p, options); return { background() {}, card: (...now) => seen.push(plain(now)) }; } });
  const draw = () => { p.run('donationsDrawPlace(donationsOnline())'); return seen.at(-1); };
  p.run('donationsPlaceTurn()');
  assert.deepEqual([draw(), els.donationsStage.hidden, els.donationsPlaceDo.textContent], [[{ x: 0.5, y: 0.9 }, true], false, 'Готово']);
  p.sent.length = 0; // кадр эфира
  p.fail = 'Не дошло до телефона';
  const sending = p.cardPlaced({ x: 0.1, y: 0.2 });
  assert.deepEqual(draw(), [{ x: 0.1, y: 0.2 }, true]); // ответа ещё нет, а стоит уже там
  await sending;
  assert.deepEqual([p.sent, draw()[0], p.run("donationsSaid('set')")], [[['/api/donations/set', { place: { x: 0.1, y: 0.2 } }]], { x: 0.5, y: 0.9 }, 'Не дошло до телефона']);
  p.run('donationsPlaceTurn()');
  draw();
  assert.deepEqual([els.donationsStage.hidden, els.donationsPlaceDo.textContent], [true, 'Изменить']);
});

test('место на кадре не поменять — кнопки нет и сказано почему', () => {
  const said = (view) => {
    const p = page(view);
    const els = {};
    p.stub((id) => { els[id] = els[id] || { setAttribute() {} }; return els[id]; });
    p.run('donationsDrawPlace(donationsOnline())');
    return [els.donationsPlaceDo.hidden, els.donationsPlaceWhy.textContent];
  };
  const place = { x: 0.5, y: 0.9 };
  assert.deepEqual([said({ ...VIEW, place }), said(VIEW), said({ ...VIEW, place, phone: { isOnline: false, at: 7 } })], [[false, ''], [true, 'Обновите Bondcast на телефоне'], [true, 'Телефон не на связи']]);
});

test('ползунок держат — ответ телефона его не двигает', () => {
  const p = page();
  const els = {};
  p.stub((id) => { els[id] = els[id] || {}; return els[id]; });
  p.run(src.slice(src.indexOf('\n{\n')));
  const volume = els.donationsVolume;
  const draw = () => { p.run('donationsDrawVolume()'); return volume.value; };
  assert.equal(draw(), 100);
  volume.value = 46;
  volume.oninput();
  assert.equal(draw(), 46);
  volume.onchange();
  assert.deepEqual([draw(), p.sent[0][1]], [46, { volume: 46 }]); // уже выбрано, ждём телефон
  p.run('delete donationsWant.volume');
  volume.oninput();
  volume.onpointerup(); // вернули на место
  assert.equal(draw(), 100);
});

test('телефон не на связи — тумблер ничего не шлёт, а показывает почему', async () => {
  const p = page({ ...VIEW, phone: { isOnline: false, at: 7 } });
  await p.run("donationsSet('enabled', false)");
  assert.deepEqual([p.sent.length, p.nudged], [0, 1]);
});

test('скрытый раздел не спрашивает, про голос — только когда есть что сказать', async () => {
  const p = page();
  p.voice = { state: 'ready' };
  for (const hide of ["uiState.section = 'memes'", "uiState.section = 'donations'; document.hidden = true"]) {
    p.run(hide);
    await p.run('donationsPoll()');
    await p.run('donationsVoicePoll()');
  }
  assert.deepEqual(p.asked, []);
  p.run('document.hidden = false');
  p.run("donationsView = { ...donationsView, voice: false }");
  await p.run('donationsVoicePoll()');
  assert.deepEqual(p.asked, []);
  p.run("donationsView = { ...donationsView, voice: true }");
  await p.run('donationsVoicePoll()');
  await p.run('donationsVoicePoll()'); // готов — минуту не спрашиваем
  assert.deepEqual(p.asked, ['/api/voice/status']);
});

test('голос: мало места — спрашиваем ещё раз, другой отказ — словами', async () => {
  const p = page();
  p.refusal = { error: 'На диске меньше 13 ГБ', canAnyway: true };
  await p.run("donationsVoiceSend('install', { anyway: false })");
  assert.deepEqual(plain(p.run('donationsVoiceAsk')), { text: 'На диске меньше 13 ГБ', anyway: true });
  p.refusal = { error: 'Нет карты' };
  await p.run("donationsVoiceSend('install', { anyway: true })");
  assert.deepEqual([p.run('donationsVoiceAsk'), p.run("donationsSaid('voice')")], [null, 'Нет карты']);
  p.refusal = null;
  await p.run("donationsVoiceSend('install', { anyway: true })");
  assert.deepEqual([p.run('donationsVoice.state'), p.sent.at(-1)], ['installing', ['/api/voice/install', { anyway: true }]]);
});

test('имена и сообщения зрителей разметкой не становятся', () => assert.doesNotMatch(src, /innerHTML|insertAdjacentHTML|outerHTML/));
