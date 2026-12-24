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
  vm.runInContext(memesSrc.slice(0, memesSrc.indexOf('{\n  const drop =')), ctx);
  vm.runInContext('rewardsLock = () => {}; memesDraw = () => {};', ctx);
  env.run = (code) => vm.runInContext(code, ctx);
  env.view = (phone) => env.run(`rewardsTake(${JSON.stringify({ phone, used: 1, max: 50, rewards: [], orders: [], transfers: [] })})`);
  return env;
}

const file = (look, more = {}) => ({ id: look, look, status: 'ready', error: null, cut: false, check: false, ...more });

test('свои, старые с мемом и без мема — в разных списках', () => {
  const p = page();
  const told = [{ id: '1', title: 'Б', managed: true }, { id: '2', title: 'В', managed: false }, { id: '3', title: 'Г', managed: false }, { id: '4', title: 'А', managed: true }];
  const memes = [{ id: '2', title: 'старое имя', meme: { ms: 1 } }];
  const ids = (sorted) => Object.fromEntries(Object.entries(plain(sorted)).map(([k, v]) => [k, v.map((r) => r.id)]));
  const sort = p.run('rewardsSort');
  assert.deepEqual(ids(sort(told, memes)), { own: ['4', '1'], old: ['2'], rest: ['3'] });
  assert.equal(sort(told, memes).old[0].title, 'В');
  // Телефон про награды ещё не рассказал: мемы всё равно видны.
  assert.deepEqual(ids(sort(null, memes)), { own: [], old: ['2'], rest: [] });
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

test('строка награды — словами', () => {
  const p = page();
  const meta = p.run('rewardsMeta');
  const base = { cost: 3000, enabled: true, managed: true };
  assert.equal(meta({ ...base, meme: null }), '3000 баллов · мема пока нет');
  assert.equal(meta({ ...base, cooldownSec: 60, meme: { ms: 2300, hasSound: true, files: [file('audio'), file('image')] } }), '3000 баллов · звук и картинка · 2,3 с · раз в минуту');
  assert.equal(meta({ ...base, cost: 1, managed: false, enabled: false, meme: { ms: 15000, hasSound: true, files: [file('video', { cut: true })] } }), '1 балл · видео со звуком · 15 с · выключена · обрезан до 15 секунд');
  assert.deepEqual([0, 30, 60, 300, 7200].map(p.run('rewardsPause')), ['Без ограничения', '30 секунд', '1 минуту', '5 минут', '2 часа']);
});

test('баллы, вернувшиеся сами, и вернувшиеся по кнопке — разные слова', () => {
  const state = page().run('rewardsOrderState');
  assert.deepEqual(plain(state({ state: 'refunded', auto: true })), ['Не сыграл, баллы вернулись', true]);
  assert.deepEqual(plain(state({ state: 'refunded', auto: false })), ['Баллы вернулись', true]);
});

test('кнопкам Twitch нужен телефон на связи и вход; что сделать — сказано', () => {
  const p = page();
  const look = (state, access) => { p.view({ state, access, channel: null }); return [p.run('rewardsReady()'), p.run('rewardsTodo()')]; };
  assert.deepEqual(look('online', 'ready'), [true, '']);
  for (const [state, access, say] of [['offline', 'ready', /Откройте Bondcast/], ['never', null, /Откройте Bondcast/], ['online', 'login', /войти заново/], ['online', 'logged_out', /Войдите в Twitch/]]) {
    const [ready, todo] = look(state, access);
    assert.equal(ready, false);
    assert.match(todo, say);
  }
  // Один пропущенный опрос кнопки не гасит, два — гасит.
  look('online', 'ready');
  p.run('rewardsTake(null)');
  assert.equal(p.run('rewardsReady()'), true);
  p.run('rewardsTake(null)');
  assert.equal(p.run('rewardsReady()'), false);
  assert.match(p.run('rewardsTodo()'), /не отвечает/);
});

test('второе нажатие, пока команда идёт, ничего не шлёт; ответ до нажатия — выброшен', async () => {
  const p = page();
  let late;
  p.answers['/api/memes'] = () => (late ? { fresh: true } : new Promise((resolve) => { late = () => resolve({ fresh: false }); }));
  p.answers['/api/rewards'] = { phone: { state: 'online', access: 'ready' } };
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
  p.answers['/api/rewards'] = { phone: { state: 'online', access: 'ready' } };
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
