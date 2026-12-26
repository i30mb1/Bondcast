// Раздел «Мемы за баллы» в браузере: кто в каком списке, что уходит на сервер, второе нажатие и запоздавший ответ.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = (name) => fs.readFileSync(path.join(__dirname, 'public', name), 'utf8').replace(/\r\n/g, '\n');
const memesSrc = read('memes.js');
const plain = (v) => JSON.parse(JSON.stringify(v));

// Без последнего блока memes.js: он вешает обработчики на страницу. Рисование подменяем — его проверяют в браузере.
function page() {
  const env = { asked: [], posts: [], answers: {} };
  const ctx = vm.createContext({
    uiState: { section: 'memes' }, document: { hidden: false }, URLSearchParams, File, TypeError, console,
    fetch: (url, options = {}) => {
      if (options.method !== 'POST') env.asked.push(url);
      else env.posts.push([url, options.body]);
      const answer = env.answers[url];
      return Promise.resolve(typeof answer === 'function' ? answer() : answer).then((data) => {
        if (data instanceof Error) throw data;
        return { ok: !data.error, json: async () => data };
      });
    },
  });
  vm.runInContext(read('rewards.js'), ctx);
  vm.runInContext(memesSrc.slice(0, memesSrc.indexOf('\n{\n')), ctx);
  vm.runInContext('rewardsLock = () => {}; memesDraw = () => {};', ctx);
  env.run = (code) => vm.runInContext(code, ctx);
  env.view = (phone, panel = {}) => env.run(`rewardsTake(${JSON.stringify({ phone, panel: { state: 'out', channel: null, why: null, ...panel }, isReady: panel.state === 'ready' || (phone.state === 'online' && phone.access === 'ready'), channel: panel.channel || phone.channel, used: 1, max: 50, rewards: [], orders: [], transfers: [] })})`);
  return env;
}

const file = (look, more = {}) => ({ id: look, look, status: 'ready', error: null, cut: false, check: false, ...more });

test('награды с мемом и без мема — в разных группах, по алфавиту', () => {
  const p = page();
  const told = [{ id: '1', title: 'Б', managed: true }, { id: '2', title: 'В', managed: false }, { id: '3', title: 'Г', managed: false }, { id: '4', title: 'А', managed: true }];
  const memes = [{ id: '2', title: 'старое имя', meme: { ms: 1 } }, { id: '4', title: 'А', meme: { ms: 1 } }];
  const ids = (sorted) => Object.fromEntries(Object.entries(plain(sorted)).map(([k, v]) => [k, v.map((r) => r.id)]));
  const sort = p.run('rewardsSort');
  assert.deepEqual(ids(sort(told, memes)), { on: ['4', '2'], off: ['1', '3'] });
  assert.equal(sort(told, memes).on[1].title, 'В');
  // Эффекту на лицах файл не нужен.
  assert.deepEqual(ids(sort(told, [{ id: '3', title: 'Г', meme: null, face: { look: 'vomit', everyone: true } }])), { on: ['3'], off: ['4', '1', '2'] });
  // Телефон про награды ещё не рассказал: мемы всё равно видны.
  assert.deepEqual(ids(sort(null, memes)), { on: ['4', '2'], off: [] });
});

test('у каждого эффекта своё имя и свой рисунок', () => {
  const p = page();
  const looks = Object.entries(plain(p.run('REWARDS_FACES')));
  assert.deepEqual(looks.slice(2), [['hole', 'Чёрная дыра'], ['gum', 'Жвачка'], ['midas', 'Золотая маска'],
    ['crazy', 'Безумные глаза'], ['rage', 'Злость'], ['cry', 'Рыдания'], ['tipsy', 'Хмельное лицо']]);
  const drawn = [null, ...looks.map(([look]) => look)].map((look) => p.run('rewardsHeads')({ look, everyone: true }, { width: 1920, height: 1080 }));
  assert.equal(new Set(drawn).size, looks.length + 1);
  for (const svg of drawn) assert.doesNotMatch(svg, /NaN|undefined|null/);
});

test('злость собирают сами: видно на примере, уходит выбранное, обычную не перечисляем', async () => {
  const kit = (s) => s.box.all().find((n) => n.attrs['aria-label'] === 'Из чего собрать');
  const click = (s, name) => s.box.all().find((n) => n.textContent === name).click();
  const rage = { look: 'rage', everyone: true };
  const s = editor({ meme: null, face: rage });
  assert.equal(kit(s).hidden, false);
  const isOn = (name) => kit(s).all().find((n) => n.textContent === name).attrs['aria-pressed'];
  assert.deepEqual(['Пар', 'Огонь', 'Рога'].map(isOn), ['true', 'true', 'false']);
  click(s, 'Рога');
  click(s, 'Пар');
  assert.deepEqual(['Пар', 'Огонь', 'Рога'].map(isOn), ['false', 'true', 'true']);
  assert.deepEqual(plain(await s.save()), [['face', { reward: 'r1', ...rage, parts: ['fire', 'horns'] }]]);
  // вернули как было — слать нечего; у остальных эффектов частей нет
  const back = editor({ meme: null, face: { ...rage, parts: ['steam', 'fire', 'horns'] } });
  click(back, 'Рога');
  assert.deepEqual(plain(await back.save()), [['face', { reward: 'r1', ...rage }]]);
  const cry = editor({ meme: null, face: { ...rage, parts: ['horns'] } });
  click(cry, 'Рыдания');
  assert.equal(kit(cry).hidden, true);
  assert.deepEqual(plain(await cry.save()), [['face', { reward: 'r1', look: 'cry', everyone: true }]]);
  const p = page();
  const drawn = [[], ['steam'], ['fire'], ['horns']].map((parts) => p.run('rewardsHeads')({ ...rage, parts }, { width: 1920, height: 1080 }));
  assert.equal(new Set(drawn).size, 4);
});

test('дыра на примере одна и выбирать, у кого она, не просят', () => {
  const p = page();
  const holes = (look, everyone, frame) => p.run('rewardsHeads')({ look, everyone }, frame).split('#0b0710').length - 1;
  for (const frame of [{ width: 1920, height: 1080 }, { width: 1080, height: 1920 }]) assert.deepEqual([holes('hole', true, frame), holes('hole', false, frame)], [1, 1]);
  const isAsked = (look) => !editor({ meme: null, face: { look, everyone: true } }).box.all().find((n) => n.attrs['aria-label'] === 'У кого').hidden;
  assert.deepEqual(['vomit', 'hole', 'gum', 'midas', 'crazy', 'rage', 'cry', 'tipsy'].map(isAsked), [true, false, true, true, true, true, true, true]);
  const text = (look) => p.run('rewardsHasText')({ face: { look }, meme: null });
  assert.match(text('hole'), /^Чёрная дыра на лице,/);
  assert.match(text('cry'), /^Рыдания на лицах,/);
  assert.match(text('tipsy'), /^Хмельное лицо,/);
});

test('награда, которая читает вслух, — среди играющих и без файла', () => {
  const p = page();
  const told = [{ id: '1', title: 'Озвучить текст', managed: false, input: true }, { id: '2', title: 'Роспись', managed: false }];
  const { on, off } = plain(p.run('rewardsSort')(told, [{ id: '1', title: 'Озвучить текст', meme: null, speak: true }, { id: '2', title: 'Роспись', meme: null, speak: false }]));
  assert.deepEqual([on.map((r) => [r.id, r.speak, r.input]), off.map((r) => r.id)], [[['1', true, true]], ['2']]);
  const said = p.run('rewardsPlaysText');
  assert.equal(said({ meme: null, speak: true }), 'Читает сообщение вслух');
  assert.equal(said({ meme: { hasSound: true, files: [file('audio')] }, speak: true }), 'Картинки нет, есть звук. Читает сообщение вслух');
  // Что просят у зрителя, знает только Twitch: пока он не рассказал, не пугаем.
  assert.deepEqual([{ speak: true, input: false }, { speak: true, input: true }, { speak: true }, { speak: false, input: false }].map(p.run('rewardsNoText')), [true, false, false, false]);
});

test('новое телефон заберёт после эфира — сказано почему', () => {
  const p = page();
  const said = (air, tone) => {
    p.view({ state: 'online', access: 'ready', channel: 'kto_to', air });
    p.run(`rewardsView.rewards = null; memesView = { rewards: [{ id: '1', speak: true }], status: { tone: '${tone}', text: 'Телефон ещё не забрал новое' } }`);
    return plain(p.run('rewardsLines()')).at(-1)[1];
  };
  assert.equal(said(false, 'wait'), 'Телефон ещё не забрал новое');
  assert.match(said(true, 'wait'), /^Телефон в эфире/);
  assert.equal(said(true, 'ok'), 'Все мемы уже на телефоне');
});

test('файл на награду: на свободное место — к ней, на занятое — вместо прежнего', async () => {
  const p = page();
  p.answers['/api/memes'] = {};
  p.answers['/api/rewards'] = { phone: { state: 'online', access: 'ready' }, isReady: true };
  p.run('memesSay = () => {}; put = []; memesPut = async (file, name, target) => { put.push([name, target]); };');
  const r = { id: 'r1', meme: { files: [file('video')] } };
  await p.run('memesPutOn')(r, [{ name: 'Новый.MP4' }, { name: 'звук.mp3' }]);
  await p.run('memesPutOn')({ id: 'r2', meme: null }, [{ name: 'кот.gif' }]);
  assert.deepEqual(plain(p.run('put')), [['Новый.MP4', { replace: 'video' }], ['звук.mp3', { reward: 'r1' }], ['кот.gif', { reward: 'r2' }]]);
});

test('на сервер уходит только изменённое, пустое и дробное не проходит', () => {
  const p = page();
  const before = { title: 'Вжух', cost: 100, cooldownSec: 0, prompt: '', color: '#FFFFFF' };
  assert.deepEqual(plain(p.run('rewardsChanged')(before, { ...before, cost: 200 })), { cost: 200 });
  assert.deepEqual(plain(p.run('rewardsChanged')(before, { ...before })), {});
  const problem = p.run('rewardsProblem');
  assert.equal(problem(before), '');
  assert.match(problem({ ...before, title: '' }), /название/);
  for (const cost of [0, 1.5, NaN, -3]) assert.match(problem({ ...before, cost }), /Цена/);
});

test('на плитке видно, чего у мема нет', () => {
  const p = page();
  const said = p.run('rewardsMemeText');
  assert.equal(said({ hasSound: false, files: [file('video', { status: 'queued' })] }), 'Готовлю…');
  assert.equal(said({ hasSound: true, files: [file('audio')] }), 'Картинки нет, есть звук');
  assert.equal(said({ hasSound: true, files: [file('audio'), file('image')] }), 'Есть картинка, есть звук');
  assert.equal(said({ hasSound: false, files: [file('image')] }), 'Есть картинка, звука нет');
  assert.equal(said({ hasSound: true, files: [file('video')] }), 'Есть видео, есть звук');
  assert.equal(said({ hasSound: false, files: [file('video')] }), 'Есть видео, звука нет');
  assert.deepEqual([0, 30, 60, 300, 7200].map(p.run('rewardsPause')), ['Без паузы', '30 секунд', '1 минуту', '5 минут', '2 часа']);
});

test('ссылка «Удалить на Twitch» ведёт на награды этого канала', () => {
  const p = page();
  p.run('memesNode = (tag, props) => props');
  p.view({ state: 'online', access: 'ready', channel: 'kto_to' });
  assert.equal(p.run('rewardsSiteLink("x").href'), 'https://dashboard.twitch.tv/u/kto_to/viewer-rewards/channel-points/rewards');
  p.view({ state: 'never', access: null, channel: null });
  assert.equal(p.run('rewardsSiteLink("x").href'), 'https://dashboard.twitch.tv/viewer-rewards/channel-points/rewards');
});

test('баллы, вернувшиеся сами, и вернувшиеся по кнопке — разные слова', () => {
  const state = page().run('rewardsOrderState');
  assert.deepEqual(plain(state({ state: 'refunded', auto: true })), ['Не сыграл, баллы вернулись', true]);
  assert.deepEqual(plain(state({ state: 'refunded', auto: false })), ['Баллы вернулись', true]);
});

test('кнопкам нужен Twitch: в панели или на телефоне; что сделать — сказано', () => {
  const p = page();
  const see = (phone, panel) => { p.view(phone, panel); const todo = plain(p.run('rewardsTodo()')); return [p.run('rewardsReady()'), todo && todo[1], todo && todo[0]]; };
  const on = { state: 'online', access: 'ready', channel: 'kto_to' };
  const off = { state: 'offline', access: 'ready', channel: 'kto_to' };
  assert.deepEqual(see(on).slice(0, 2), [true, 'login']);
  assert.deepEqual(see(off).slice(0, 2), [false, 'login']);
  assert.deepEqual(see(off, { state: 'ready', channel: 'kto_to' }), [true, null, null]);
  assert.match(see(off, { state: 'code', code: 'ABCD' })[2], /ABCD/);
  assert.deepEqual(see(off, { state: 'out', why: 'Twitch просит войти заново' }), [false, 'login', 'Twitch просит войти заново']);
  const lines = (phone, panel) => { p.view(phone, panel); return plain(p.run('rewardsLines()')).map((l) => l[1]); };
  assert.match(lines({ ...on, channel: 'drugoy' }, { state: 'ready', channel: 'kto_to' })[1], /другой канал: drugoy/);
  assert.deepEqual(lines(on)[0], 'Телефон на связи, канал kto_to');
  p.run('rewardsTake(null); rewardsTake(null)');
  assert.equal(p.run('rewardsReady()'), false);
  assert.match(plain(p.run('rewardsTodo()'))[0], /не отвечает/);
});

test('второе нажатие, пока команда идёт, ничего не шлёт; ответ до нажатия — выброшен', async () => {
  const p = page();
  let late;
  p.answers['/api/memes'] = () => (late ? { fresh: true } : new Promise((resolve) => { late = () => resolve({ fresh: false }); }));
  p.answers['/api/rewards'] = { phone: { state: 'online', access: 'ready' }, isReady: true };
  p.answers['/api/rewards/update'] = {};
  const poll = p.run('memesPoll(true)');
  const press = 'rewardsRun("1", () => rewardsPost("update", { id: "1", enabled: true }))';
  const first = p.run(press);
  const second = p.run(press);
  await new Promise(setImmediate);
  late();
  await Promise.all([poll, first, second]);
  assert.deepEqual(p.posts, [['/api/rewards/update', '{"id":"1","enabled":true}']]);
  assert.equal(p.run('memesView.fresh'), true);
  assert.equal(p.run('memesJobs.size'), 0);
});

test('отказ остаётся у своей строки и уходит со следующей попыткой', async () => {
  const p = page();
  p.answers['/api/memes'] = {};
  p.answers['/api/rewards'] = { phone: { state: 'online', access: 'ready' }, isReady: true };
  p.answers['/api/rewards/refund'] = { error: 'Заказ уже закрыт' };
  const press = 'rewardsRun("o", () => rewardsPost("refund", { orders: ["o"] }))';
  await p.run(press);
  assert.equal(p.run('rewardsErrors.get("o")'), 'Заказ уже закрыт');
  p.answers['/api/rewards/refund'] = new TypeError('Failed to fetch');
  await p.run(press);
  assert.match(p.run('rewardsErrors.get("o")'), /Панель не ответила/);
  p.answers['/api/rewards/refund'] = {};
  await p.run(press);
  assert.equal(p.run('rewardsErrors.size'), 0);
});

test('раздел закрыт — страница не спрашивает', async () => {
  const p = page();
  p.run('uiState.section = "logs"');
  await p.run('memesPoll(true)');
  assert.deepEqual(p.asked, []);
});

// Те же числа, что в MemePlacingTest.kt: панель и телефон обязаны ставить картинку одинаково.
const FRAME = { width: 1920, height: 1080 };
const SHAPES = [[480, 480], [640, 360], [200, 640], [640, 80], [1, 1]].map(([width, height]) => ({ width, height }));
const placing = () => { const p = page(); return Object.fromEntries(['rewardsRect', 'rewardsPlaceAt', 'rewardsLargest'].map((name) => [name, p.run(name)])); };

test('мем любой формы не выходит за край и не искажён', () => {
  const { rewardsRect } = placing();
  for (const shape of SHAPES) for (const x of [0, 0.3, 1]) for (const y of [0, 1]) for (const size of [0.1, 0.45, 1]) {
    const rect = rewardsRect({ x, y, size }, shape, FRAME);
    assert.ok(rect.left > -0.1 && rect.top > -0.1 && rect.right < 1920.1 && rect.bottom < 1080.1);
    assert.ok(Math.abs((rect.right - rect.left) / (rect.bottom - rect.top) - shape.width / shape.height) < 0.01);
  }
});

test('середина картинки там, где её отпустили, у края она останавливается', () => {
  const { rewardsRect, rewardsPlaceAt } = placing();
  for (const shape of SHAPES) {
    const rect = rewardsRect(rewardsPlaceAt(1000, 500, 0.3, shape, FRAME), shape, FRAME);
    assert.ok(Math.abs((rect.left + rect.right) / 2 - 1000) < 0.1 && Math.abs((rect.top + rect.bottom) / 2 - 500) < 0.1);
  }
  assert.deepEqual(plain(rewardsPlaceAt(-300, 5000, 0.45, SHAPES[0], FRAME)), { x: 0, y: 1, size: 0.45 });
  assert.deepEqual(plain(rewardsPlaceAt(100, 100, 3, SHAPES[1], FRAME)), { x: 0.5, y: 0.5, size: 1 });
  assert.equal(rewardsPlaceAt(100, 100, 0, SHAPES[0], FRAME).size, 0.1);
});

test('до предела картинка растёт, дальше — нет', () => {
  const { rewardsRect, rewardsLargest } = placing();
  for (const shape of SHAPES) {
    const most = rewardsLargest(shape, FRAME);
    const width = (size) => { const rect = rewardsRect({ x: 0.5, y: 0.5, size }, shape, FRAME); return rect.right - rect.left; };
    assert.ok(Math.abs(width(most) - width(1)) < 0.1);
    assert.ok(width(most * 0.95) < width(most) - 0.01);
  }
});

test('место уходит одним запросом и только когда его поменяли', () => {
  const sends = page().run('rewardsSpotSends');
  const a = { x: 0.1, y: 0.2, size: 0.3 };
  const b = { x: 0.9, y: 0.2, size: 0.3 };
  const [all, own, full] = ['all', 'own', 'full'].map((mode) => ({ mode, place: a }));
  for (const same of [all, own, full]) assert.deepEqual(plain(sends(same, { ...same })), []);
  assert.deepEqual(plain(sends(own, { mode: 'own', place: b })), [['place', { place: b }]]);
  // Сервер сам снимает «во весь кадр», когда назначают место, и наоборот: второй запрос стёр бы первый.
  assert.deepEqual(plain(sends(full, own)), [['place', { place: a }]]);
  assert.deepEqual(plain(sends(own, full)), [['full', { full: true }]]);
  assert.deepEqual(plain(sends(all, full)), [['full', { full: true }]]);
  assert.deepEqual(plain(sends(own, all)), [['place', { place: null }]]);
  assert.deepEqual(plain(sends(full, all)), [['full', { full: false }]]);
});

test('кадр просят, когда идёт эфир или кадра ещё не было', async () => {
  const p = page();
  p.view({ state: 'online', access: 'ready', air: false });
  const asked = async (frame, air = false) => {
    p.posts.length = 0;
    p.answers['/api/memes/frame'] = { frame: { at: 9, width: 960, height: 540, live: true } };
    p.run(`rewardsView.phone.air = ${air}; memesView = { frame: ${JSON.stringify(frame)} }`);
    await p.run('rewardsFresh()');
    return [p.posts.length, p.run('memesView.frame && memesView.frame.at')];
  };
  assert.deepEqual(await asked({ at: 1, live: false }), [0, 1]);
  assert.deepEqual(await asked({ at: 1, live: true }), [1, 9]);
  assert.deepEqual(await asked({ at: 1, live: false }, true), [1, 9]);
  assert.deepEqual(await asked(null), [1, 9]);
  p.answers['/api/memes/frame'] = { error: 'нет' };
  p.run('memesView = { frame: { at: 1, live: true } }');
  await p.run('rewardsFresh()');
  assert.equal(p.run('memesView.frame.at'), 1);
});

// Окно награды целиком, на узлах, которые умеют ровно то, что ему нужно. Вид проверяют в браузере, здесь — что уходит на сервер.
class Node {
  constructor(tag) {
    const names = new Set();
    Object.assign(this, { tagName: tag.toUpperCase(), children: [], attrs: {}, style: { setProperty() {} }, dataset: {}, hidden: false, disabled: false, value: '', className: '', textContent: '', onclick: null, onload: null, onerror: null });
    this.classList = { add: (n) => names.add(n), remove: (...all) => all.forEach((n) => names.delete(n)), toggle: (n, on) => (on ? names.add(n) : names.delete(n)), contains: (n) => names.has(n) };
  }
  setAttribute(name, value) { this.attrs[name] = String(value); }
  getAttribute(name) { return this.attrs[name]; }
  removeAttribute(name) { delete this.attrs[name]; }
  append(...all) { for (const n of all) { if (n instanceof Node) n.parent = this; this.children.push(n); } }
  replaceChildren(...all) { this.children = []; this.append(...all); }
  replaceWith(n) { n.parent = this.parent; this.parent.children.splice(this.parent.children.indexOf(this), 1, n); }
  insertBefore(n, next) { this.children.splice(next ? this.children.indexOf(next) : this.children.length, 0, n); }
  remove() { if (this.parent) this.parent.children.splice(this.parent.children.indexOf(this), 1); }
  contains(n) { return n === this || this.all().includes(n); }
  all() { return this.children.filter((n) => n instanceof Node).flatMap((n) => [n, ...n.all()]); }
  getBoundingClientRect() { return { left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 }; }
  addEventListener() {}
  focus() {}
  showModal() {}
  close() {}
  click() { return this.onclick(); }
}

function editor(meme, frame = null, donations = undefined) {
  const p = page();
  const box = new Node('dialog');
  const images = [];
  const createElement = (tag) => { const n = new Node(tag); if (tag === 'img') images.push(n); return n; };
  p.run('((o) => { Object.assign(globalThis, o); })')({
    URL: { createObjectURL: () => 'blob:x', revokeObjectURL() {} }, innerHeight: 900, CSS: { escape: (x) => x }, document: { hidden: false, createElement, querySelector: () => null, getElementById: (id) => (id === 'rewardsEditor' ? box : new Node('div')) },
  });
  p.view({ state: 'online', access: 'ready', channel: 'kto_to', air: false });
  const r = { id: 'r1', title: 'Вжух', cost: 100, enabled: true, managed: true, color: '#3B82F6', input: false, ...meme };
  p.answers['/api/memes'] = { rewards: [r], frame, status: { tone: 'ok', text: '' } };
  p.answers['/api/memes/frame'] = { frame };
  p.answers['/api/donations'] = donations;
  p.run(`memesView = ${JSON.stringify(p.answers['/api/memes'])}; rewardsEdit(${JSON.stringify(r)})`);
  const find = (name) => box.all().filter((n) => n.className.split(' ').includes(name));
  // Сервер отвечает на всё, кроме fail; возвращает, что ушло.
  const save = async (fail = '') => {
    p.posts.length = 0;
    for (const what of ['gain', 'place', 'full', 'speak', 'assign', 'face']) p.answers[`/api/memes/${what}`] = what === fail ? { error: 'сбой' } : {};
    await box.all().find((n) => n.textContent === 'Сохранить').click();
    for (let i = 0; i < 100 && p.run("memesJobs.has('editor')"); i++) await new Promise((done) => { setTimeout(done, 1); });
    return p.posts.filter(([url]) => url !== '/api/memes/frame').map(([url, body]) => [url.replace('/api/memes/', ''), typeof body === 'string' ? JSON.parse(body) : body.name]);
  };
  return { p, box, images, find, save, isOpen: () => p.run('Boolean(rewardsEditing)') };
}
const mp3 = { id: 'a', name: 'а.mp3', look: 'audio', status: 'ready' };
const film = (status) => ({ id: 'v', name: 'в.webm', look: 'video', status });

test('громкость не сохранилась — второе «Сохранить» отправит её, хотя файл уже загружен', async () => {
  const s = editor({ meme: { files: [mp3], gainDb: -6, hasSound: true } });
  s.p.answers['/api/memes/files?name=%D0%BA.png&reward=r1'] = { id: 'b' };
  s.p.run('(list) => rewardsEditing.drop(list)')([new File(['x'], 'к.png', { type: 'image/png' })]);
  const gain = ['gain', { files: ['a', 'b'], gainDb: -6 }];
  assert.deepEqual(plain(await s.save('gain')), [['files?name=%D0%BA.png&reward=r1', 'к.png'], gain]);
  assert.equal(s.isOpen(), true);
  assert.deepEqual(plain(await s.save()), [gain]);
  assert.equal(s.isOpen(), false);
});

test('место не сохранилось — второе «Сохранить» отправит только его', async () => {
  const s = editor({ meme: { files: [{ ...film('ready'), look: 'image' }], gainDb: 0, hasSound: false } });
  s.box.all().find((n) => n.textContent === 'Во весь кадр').click();
  const full = ['full', { reward: 'r1', full: true }];
  assert.deepEqual(plain(await s.save('full')), [full]);
  assert.deepEqual([plain(await s.save()), s.isOpen()], [[full], false]);
});

// Кадр 960×540 на экране, карточка на нём 160×40. Возвращает, что с ней можно сделать.
async function withCard(donations) {
  const s = editor({ speak: true, input: true }, null, donations);
  await new Promise(setImmediate);
  const [card] = s.find('meme-card');
  const [frame] = s.find('meme-frame');
  const at = {};
  card.style.setProperty = (name, value) => { at[name.slice(2)] = Number(value); };
  s.p.run('rewardsEditing.refresh()');
  frame.getBoundingClientRect = () => ({ left: 0, top: 0, right: 960, bottom: 540, width: 960, height: 540 });
  card.getBoundingClientRect = () => ({ left: 0, top: 0, right: 160, bottom: 40, width: 160, height: 40 });
  card.setPointerCapture = () => {};
  const event = (type, clientX, clientY) => ({ type, clientX, clientY, pointerId: 1, button: 0, preventDefault() {} });
  s.at = at;
  s.free = () => card.classList.contains('is-free');
  s.saveCard = (error) => { s.p.answers['/api/donations/set'] = error ? { error } : { ok: true }; return s.save(); };
  s.drag = (dx, dy) => {
    card.onpointerdown(event('pointerdown', 100, 100));
    if (!card.onpointermove) return false;
    card.onpointermove(event('pointermove', 100 + dx, 100 + dy));
    card.onpointerup(event('pointerup', 100 + dx, 100 + dy));
    return true;
  };
  s.press = (key) => card.onkeydown({ key, preventDefault() {} });
  s.hint = () => s.find('meme-hint').at(-1).textContent;
  // Прошло больше двух секунд, и страница спросила телефон ещё раз.
  s.later = async (told) => {
    s.p.answers['/api/donations'] = told;
    s.p.run('{ const now = Date.now(); Date.now = () => now + 2000; } rewardsEditing.refresh()');
    await new Promise(setImmediate);
    await new Promise(setImmediate);
  };
  return s;
}
const CARD = { x: 0.5, y: 0.9 };
const online = (place) => ({ phone: { isOnline: true }, place });
const offline = (place) => ({ phone: { isOnline: false }, place });
const place = (x, y) => ['/api/donations/set', { place: { x, y } }];

test('карточку перетащили — «Сохранить» отправит место, и один раз', async () => {
  const s = await withCard(online(CARD));
  assert.deepEqual([s.at, s.free()], [CARD, true]);
  s.drag(-200, -225); // свободного места 800×500: было 400 и 450
  assert.deepEqual(s.at, { x: 0.25, y: 0.45 });
  assert.deepEqual(plain(await s.saveCard()), [place(0.25, 0.45)]);
  assert.equal(s.isOpen(), false);
});

test('карточка прилипает к середине, у края останавливается, стрелки её двигают', async () => {
  const s = await withCard(online({ x: 0.2, y: 0.9 }));
  s.drag(245, 0); // 160 + 245 — почти 400
  assert.deepEqual(s.at, CARD);
  s.drag(-5000, 5000);
  assert.deepEqual(s.at, { x: 0, y: 1 });
  s.press('ArrowRight');
  s.press('ArrowUp');
  assert.deepEqual(s.at, { x: 0.024, y: 0.9784 }); // шаг — 2% кадра
});

test('карточку не двигали или вернули на место — телефон не беспокоим', async () => {
  const s = await withCard(online(CARD));
  assert.deepEqual(await s.saveCard(), []);
  const back = await withCard(online(CARD));
  back.drag(-200, 0);
  back.drag(200, 0);
  assert.deepEqual([back.at, await back.saveCard()], [CARD, []]);
});

test('место не дошло до телефона — награда сохранена, окно закрыто, сказано, что не вышло', async () => {
  const s = await withCard(online(CARD));
  s.p.run('said = []; memesSay = (...all) => said.push(all)');
  s.drag(-200, 0);
  assert.deepEqual(plain(await s.saveCard('Телефон не на связи')), [place(0.25, 0.9)]);
  assert.equal(s.isOpen(), false);
  assert.deepEqual(plain(s.p.run('said')), [['Награда «Вжух» сохранена, а с местом сообщения не вышло: Телефон не на связи', true]]);
});

test('голос выключили — перетащенное место карточки не уходит, включили обратно — уходит', async () => {
  for (const [presses, sent] of [[1, [['speak', { reward: 'r1', speak: false }]]], [2, [place(0.25, 0.9)]]]) {
    const s = await withCard(online(CARD));
    s.p.answers['/api/rewards/update'] = {};
    s.drag(-200, 0);
    for (let i = 0; i < presses; i++) s.find('meme-voice')[0].click();
    const urls = plain(await s.saveCard()).filter(([url]) => url !== '/api/rewards/update');
    assert.deepEqual([urls, s.isOpen()], [sent, false]);
  }
});

test('телефон места не рассказал — карточка на обычном месте и не двигается', async () => {
  for (const [told, what] of [[undefined, 'откройте'], [offline(), 'откройте'], [online(), 'обновите']]) {
    const s = await withCard(told);
    assert.deepEqual([s.at, s.free(), s.drag(-200, 0)], [CARD, false, false]);
    s.press('ArrowUp');
    assert.equal(s.hint(), `Чтобы двигать сообщение, ${what} Bondcast на телефоне`);
    assert.deepEqual([s.at, await s.saveCard()], [CARD, []]);
  }
});

test('Bondcast открыли при открытом окне — карточка начинает двигаться', async () => {
  const s = await withCard(offline());
  const asked = () => s.p.asked.filter((url) => url === '/api/donations').length;
  s.p.run('rewardsEditing.refresh()');
  assert.deepEqual([asked(), s.free()], [1, false]); // спрашиваем не на каждую перерисовку
  await s.later(online({ x: 0.2, y: 0.5 }));
  assert.deepEqual([asked(), s.at, s.free()], [2, { x: 0.2, y: 0.5 }, true]);
});

test('телефон не на связи — карточка на известном месте, но стоит; появился — двигается', async () => {
  const known = { x: 0.2, y: 0.5 };
  const s = await withCard(offline(known));
  assert.deepEqual([s.at, s.free(), s.drag(-50, 0), s.hint()], [known, false, false, 'Чтобы двигать сообщение, откройте Bondcast на телефоне']);
  await s.later(online(known));
  assert.deepEqual([s.free(), s.hint()], [true, 'Тащите сообщение по кадру. Место одно для всех сообщений и донатов']);
  s.drag(-80, 0);
  // Ушёл снова: перетащенное остаётся на экране, но дальше не двигается.
  await s.later(offline(known));
  assert.deepEqual([s.at, s.free(), s.drag(-50, 0)], [{ x: 0.1, y: 0.5 }, false, false]);
});

test('карточка накрыла картинку — берут картинку, но не взамен самой карточки', () => {
  const isCovered = page().run('rewardsIsCovered');
  const box = (left, top, width, height) => ({ left, top, right: left + width, bottom: top + height });
  const card = box(100, 100, 160, 40);
  assert.equal(isCovered(box(150, 98, 44, 44), card), true);
  assert.equal(isCovered(box(150, 60, 44, 80), card), false); // сверху есть за что взяться
  assert.equal(isCovered(box(300, 98, 44, 44), card), false); // рядом
  assert.equal(isCovered(box(0, 0, 400, 300), card), false); // карточка целиком на картинке
  assert.equal(isCovered(box(95, 95, 170, 50), card), false); // одного размера: картинку растянут за уголок
});

test('маленькая картинка под карточкой оказывается сверху, пока карточку можно двигать', async () => {
  const s = await withCard(online(CARD));
  const [frame] = s.find('meme-frame');
  const [hold] = s.find('meme-hold');
  s.p.run('(list) => rewardsEditing.drop(list)')([new File(['x'], 'к.png', { type: 'image/png' })]);
  const picture = s.images.filter((n) => n.attrs.src === 'blob:x' || n.src === 'blob:x').at(-1);
  Object.assign(picture, { naturalWidth: 100, naturalHeight: 100 });
  hold.getBoundingClientRect = () => ({ left: 60, top: 10, right: 80, bottom: 30, width: 20, height: 20 });
  picture.onload();
  assert.equal(frame.classList.contains('is-covered'), true);
  await s.later(offline(CARD));
  assert.equal(frame.classList.contains('is-covered'), false); // такая карточка нажатий и так не берёт
  // Уголок над карточкой всегда, а кнопок поверх кадра не закрывает.
  const css = read('index.html');
  assert.match(css, /\.meme-grip \{[^}]*z-index: 1;/);
  assert.match(css, /\.is-covered > \.meme-hold \{ z-index: 1; \}/);
  assert.match(css, /\.meme-frame \{[^}]*isolation: isolate;/);
  // Выбрали эффект — картинки на кадре нет, и взять её вместо карточки нельзя.
  assert.match(css, /\.meme-frame:not\(\.has-picture\) > :is\(\.meme-shot, \.meme-hold\) \{ display: none; \}/);
  s.find('is-or')[0].click();
  assert.equal(frame.classList.contains('has-picture'), false);
});

test('у эффекта сказано про iPhone и про баллы, и только правда', () => {
  const said = (more) => editor({ meme: null, face: { look: 'rainbow', everyone: true }, ...more }).find('meme-hint').map((n) => n.textContent).find((text) => text.includes('iPhone'));
  assert.equal(said(), 'На iPhone и iPad эффекту нужна новая версия Bondcast. Не показался — баллы вернутся сами');
  for (const look of ['hole', 'gum', 'midas', 'crazy', 'rage', 'cry', 'tipsy']) assert.match(said({ face: { look, everyone: true } }), /^Эффекту и на Android, и на iPhone с iPad нужна новая версия Bondcast\. /);
  assert.match(said({ managed: false }), /баллы можно вернуть на Twitch$/); // чужой награде телефон баллы не вернёт
  assert.match(said({ speak: true }), /сообщение всё равно прозвучит, а баллы вернутся сами$/);
  assert.match(said({ speak: true, managed: false }), /сообщение всё равно прозвучит, а баллы можно вернуть на Twitch$/);
});

test('видео ещё готовится — громкость уже можно менять', () => {
  const isLoud = (meme) => !editor({ meme: { gainDb: 0, hasSound: false, ...meme } }).find('meme-editor-volume')[0].hidden;
  assert.deepEqual([isLoud({ files: [film('queued')] }), isLoud({ files: [film('ready')] }), isLoud({ files: [film('ready')], hasSound: true })], [true, false, true]);
});

test('первый кадр не загрузился, а следующий пришёл — ждать его больше не просим', () => {
  const s = editor({ meme: null }, { at: 1, width: 960, height: 540, live: false });
  const [later] = s.find('meme-later');
  const loading = () => s.images.filter((n) => String(n.attrs.src).startsWith('/api/memes/frame')).at(-1);
  assert.equal(later.hidden, true);
  loading().onerror();
  assert.equal(later.hidden, false);
  s.p.run('memesView.frame = { at: 2, width: 960, height: 540, live: false }; rewardsEditing.refresh()');
  loading().onload();
  assert.equal(later.hidden, true);
});
