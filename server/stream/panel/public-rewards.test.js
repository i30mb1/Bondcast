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
