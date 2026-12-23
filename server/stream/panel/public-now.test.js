// Карточка «Сейчас» в браузере: мёртвая панель, часы, второе нажатие, «вернуть» и то, что уходит на сервер.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const src = fs.readFileSync(path.join(__dirname, 'public', 'now.js'), 'utf8');
const CHAIN = ['phone', 'computer', 'obs', 'site'].map((id) => ({ id, label: id, state: 'ok', note: 'работает' }));
const BASE = { id: 'live', tone: 'ok', title: 'Ты в эфире', text: 'OBS отправляет · {t}', clock: { ms: 60000, as: 'min' }, button: null, details: [], nets: [], chain: CHAIN, stream: 'phone' };
const START = { ...BASE, id: 'not-streaming', text: 'Начинай', clock: null, button: { action: 'start-stream', label: 'Начать трансляцию' } };

function page(answer) {
  const els = {};
  const el = (id) => (els[id] = els[id] || { id, dataset: {}, hidden: true, textContent: '', innerHTML: '', on: {}, contains: () => false, addEventListener(type, fn) { this.on[type] = fn; } });
  const env = { els, posts: [], answer, time: 1e6, dead: false, intervals: [], timeouts: [], reject: null, refreshed: 0 };
  const classes = new Set();
  const ctx = {
    document: { getElementById: el, hidden: false, addEventListener() {}, body: { classList: { toggle: (name, on) => (on ? classes.add(name) : classes.delete(name)) } } },
    window: { location: {}, matchMedia: () => ({ matches: true }) },
    fetch: async (url, options = {}) => {
      if (options.method === 'POST') {
        env.posts.push([url, JSON.parse(options.body)]);
        return env.reject ? { ok: false, status: 502, json: async () => ({ ok: false, message: env.reject, ...env.rejectMore }) } : { ok: true, json: async () => ({ ok: true }) };
      }
      if (url.startsWith('/api/obs/camera')) return { ok: true, json: async () => ({ canUndo: env.canUndo !== false }) };
      env.asked = url;
      if (env.dead) throw new Error('fetch failed');
      return { ok: true, json: async () => env.answer };
    },
    AbortSignal, Date: class extends Date { static now() { return env.time; } },
    setTimeout: (fn, ms) => env.timeouts.push({ fn, ms }), clearTimeout() {}, setInterval: (fn) => env.intervals.push(fn), FLOW_OPEN_MS: 240,
    escapeHtml: (s) => String(s).replace(/</g, '&lt;'), icon: (name) => `<i ${name}>`, detailsHtml: (t, h) => `${t}${h}`,
    setHtml: (node, html) => { node.innerHTML = html; }, PLAY_URL: 'https://play.example',
    currentStreamName: 'phone', inviteStreamName: 'friend', seenLive: new Set(), activeFlowId: 'bondcast', setupOpen: false,
    setSection: (name) => { env.section = name; }, setActiveFlow: (name) => { env.flow = name; }, renderFlowList() {},
    refreshConnections: () => { env.refreshed += 1; }, pollStreamsAndCaptions() {}, pollObsCamera() {}, connectObs: async () => { env.connected = true; }, flowPanelEl: { querySelector: (q) => ({ querySelector: () => null, scrollIntoView() { env.shown = q; } }) },
    console,
  };
  vm.createContext(ctx);
  vm.runInContext(src, ctx);
  env.ctx = ctx;
  env.classes = classes;
  env.settle = () => new Promise((r) => { setImmediate(r); });
  env.poll = async () => { await ctx.nowPoll(); };
  env.press = async (action) => { const done = ctx.nowPress(action); await env.settle(); return done; };
  env.html = () => els.nowActions.innerHTML;
  return env;
}

test('спрашивает своего телефона и показывает ответ', async () => {
  const p = page(BASE);
  await p.settle();
  assert.equal(p.asked, '/api/now?name=phone&friend=friend');
  assert.deepEqual([p.els.nowTitle.textContent, p.els.nowText.textContent, p.els.nowCard.hidden], ['Ты в эфире', 'OBS отправляет · 1 мин', false]);
  assert.equal((p.els.nowChain.innerHTML.match(/is-ok/g) || []).length, 4);
  assert.equal(p.html(), '');
  assert.ok(p.ctx.seenLive.has('phone'), 'шаги установки после обрыва не раскроются');
});

test('время идёт между опросами', async () => {
  const p = page(BASE);
  await p.settle();
  p.time += 61000;
  p.intervals.forEach((fn) => fn());
  assert.equal(p.els.nowText.textContent, 'OBS отправляет · 2 мин');
});

test('панель молчит: один пропуск — ничего, два — серая цепочка и время стоит', async () => {
  const p = page({ ...START, clock: { ms: 60000, as: 'sec' }, text: '{t}' });
  await p.settle();
  p.dead = true;
  await p.poll();
  assert.equal(p.els.nowTitle.textContent, 'Ты в эфире');
  await p.poll();
  assert.equal(p.els.nowTitle.textContent, 'Панель не отвечает');
  assert.equal(p.els.nowText.textContent, 'Подожди минуту. Не прошло — нажми ярлык «Запустить трансляцию»');
  assert.equal((p.els.nowChain.innerHTML.match(/is-off/g) || []).length, 4);
  assert.ok(p.classes.has('panel-dead') && !p.html());
  p.time += 60000;
  p.intervals.forEach((fn) => fn());
  assert.doesNotMatch(p.els.nowText.textContent, /\d:/);
  await p.press('start-stream');
  assert.deepEqual(p.posts, []);
  p.dead = false;
  await p.poll();
  assert.equal(p.els.nowTitle.textContent, 'Ты в эфире');
  assert.ok(!p.classes.has('panel-dead') && p.refreshed === 1);
});

test('худший случай «не отвечает» — не дольше пятнадцати секунд', () => {
  const value = (name) => Number(new RegExp(`${name} = (\\d+)`).exec(src)[1]);
  assert.ok(2 * (value('NOW_POLL_MS') + value('NOW_TIMEOUT_MS')) <= 15000);
});

test('трансляция — со второго нажатия, отмена ничего не шлёт', async () => {
  const p = page(START);
  await p.settle();
  await p.press('start-stream');
  assert.ok(p.html().includes('Точно начать?') && p.html().includes('Отмена'));
  assert.deepEqual(p.posts, []);
  await p.press('cancel');
  assert.ok(p.html().includes('Начать трансляцию') && !p.posts.length);
  await p.press('start-stream');
  p.answer = BASE;
  await p.press('start-stream');
  await p.settle();
  assert.deepEqual(p.posts, [['/api/now/stream', { on: true }]]);
  // Начал из панели — отсюда же можно и вернуть, тоже со второго нажатия.
  assert.ok(p.html().includes('Завершить трансляцию'));
  await p.press('stop-stream');
  assert.ok(p.html().includes('Точно завершить?') && p.posts.length === 1);
  await p.press('stop-stream');
  assert.deepEqual(p.posts[1], ['/api/now/stream', { on: false }]);
});

test('вопрос гаснет сам и когда повод пропал; «вернуть» не висит вечно', async () => {
  const p = page(START);
  await p.settle();
  await p.press('start-stream');
  p.timeouts.filter((t) => t.ms === 8000).forEach((t) => t.fn());
  assert.ok(!p.html().includes('Точно'));
  await p.press('start-stream');
  p.answer = { ...BASE, id: 'lost' };
  await p.poll();
  assert.ok(!p.html().includes('Точно'));
  p.answer = START;
  await p.poll();
  await p.press('start-stream');
  p.answer = BASE;
  await p.press('start-stream');
  await p.settle();
  p.time += 121000;
  await p.poll();
  assert.equal(p.html(), '');
});

test('камера: добавляет в свой эфир, вернуть можно, отказ сказан словами', async () => {
  const p = page({ ...START, id: 'no-camera', button: { action: 'add-camera', label: 'Добавить' } });
  await p.settle();
  p.reject = 'OBS <закрыт>';
  await p.press('add-camera');
  await p.settle();
  assert.ok(p.html().includes('OBS &lt;закрыт>') && !p.html().includes('Вернуть как было'));
  p.reject = null;
  p.answer = START;
  await p.press('add-camera');
  await p.settle();
  assert.deepEqual(p.posts[1], ['/api/obs/camera', { name: 'phone', over: false }]);
  assert.ok(p.html().includes('Вернуть как было') && !p.html().includes('OBS &lt;закрыт>'));
  await p.press('undo-camera');
  await p.settle();
  assert.equal(p.posts[2][0], '/api/obs/camera/undo');
  assert.ok(!p.html().includes('Вернуть как было'));
});

test('камера: весь экран занят — называет чем и кладёт поверх только по второму нажатию', async () => {
  const p = page({ ...START, id: 'no-camera', button: { action: 'add-camera', label: 'Добавить' } });
  await p.settle();
  Object.assign(p, { reject: 'Весь экран занимает «Игра»', rejectMore: { needsOver: true } });
  await p.press('add-camera');
  await p.settle();
  assert.ok(p.html().includes('Весь экран занимает «Игра»') && p.html().includes('Положить поверх') && !p.html().includes('role="alert"'));
  await p.press('cancel');
  assert.ok(p.html().includes('Добавить') && p.posts.length === 1);
  await p.press('add-camera');
  await p.settle();
  p.reject = null;
  await p.press('over-camera');
  await p.settle();
  assert.deepEqual(p.posts.at(-1), ['/api/obs/camera', { name: 'phone', over: true }]);
});

test('трансляцию закончили в самом OBS — предлагать «Завершить» уже нечего', async () => {
  const p = page(START);
  await p.settle();
  await p.press('start-stream');
  p.answer = BASE;
  await p.press('start-stream');
  await p.settle();
  assert.ok(p.html().includes('Завершить трансляцию'));
  p.answer = { ...START, chain: CHAIN.map((l) => (l.id === 'site' ? { ...l, state: 'wait' } : l)) };
  await p.poll();
  assert.ok(!p.html().includes('Завершить трансляцию') && p.html().includes('Начать трансляцию'));
});

test('камера уже стояла — возвращать нечего', async () => {
  const p = page({ ...START, id: 'no-camera', button: { action: 'add-camera', label: 'Добавить' } });
  p.canUndo = false;
  await p.settle();
  await p.press('add-camera');
  await p.settle();
  assert.ok(!p.html().includes('Вернуть как было'));
});

test('«Подключить OBS» налаживает связь, а не только открывает OBS', async () => {
  const p = page({ ...START, id: 'obs-silent', button: { action: 'launch-obs', label: 'Подключить OBS' } });
  await p.settle();
  await p.press('launch-obs');
  assert.ok(p.connected);
});

test('код: открывает подключение и говорит серверу, что телефон узнает адрес', async () => {
  const p = page({ ...START, button: { action: 'show-code', label: 'Показать код' } });
  p.ctx.activeFlowId = 'invite';
  await p.settle();
  await p.press('show-code');
  await p.settle();
  assert.deepEqual([p.section, p.flow, p.ctx.setupOpen], ['connect', 'bondcast', true]);
  assert.deepEqual(p.posts.map(([url]) => url), ['/api/now/code-shown']);
});

test('к коду страница едет, когда шаги уже раскрылись: иначе он остался бы под краем', async () => {
  const p = page({ ...START, button: { action: 'show-code', label: 'Показать код' } });
  await p.settle();
  await p.press('show-code');
  await p.settle();
  assert.equal(p.shown, undefined);
  p.timeouts.find((t) => t.ms === p.ctx.FLOW_OPEN_MS).fn();
  assert.equal(p.shown, '[data-step-key="final"]');
});

test('у каждой кнопки сервера есть действие в браузере', () => {
  const p = page(BASE);
  const { nowState } = require('./now');
  assert.equal(typeof nowState, 'function');
  const labels = ['now.js', 'now-obs.js'].map((f) => fs.readFileSync(path.join(__dirname, f), 'utf8')).join('').match(/action: '([a-z-]+)'/g).map((s) => s.slice(9, -1));
  const known = vm.runInContext('Object.keys(NOW_ACTIONS)', p.ctx);
  for (const action of new Set(labels)) assert.ok(action === 'install' || known.includes(action), action);
});

test('страница: карточка стоит до меню, прежние кнопки на месте', () => {
  const html = fs.readFileSync(path.join(__dirname, 'public', 'index.html'), 'utf8');
  assert.ok(html.indexOf('id="nowCard"') > 0 && html.indexOf('id="nowCard"') < html.indexOf('class="page-sidebar"'));
  const order = ['outside-verdict.js', 'outside.js', 'obs-camera.js', 'app.js', 'now.js'].map((name) => html.indexOf(`src="${name}"`));
  assert.deepEqual(order, [...order].sort((a, b) => a - b));
  assert.ok(order[0] > 0);
});

test('все новые файлы попадают в образ', () => {
  const docker = fs.readFileSync(path.join(__dirname, 'Dockerfile'), 'utf8');
  const server = fs.readFileSync(path.join(__dirname, 'server.js'), 'utf8');
  for (const [, name] of server.matchAll(/require\('\.\/([\w-]+)'\)/g)) assert.ok(docker.includes(`${name}.js`), name);
});
