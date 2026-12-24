// «Сейчас в эфире»: что написано про OBS в каждом состоянии и что делают «Добавить» и «Убрать».
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const code = fs.readFileSync(path.join(__dirname, 'public', 'live-obs.js'), 'utf8');

function openPage(answers = {}) {
  const page = vm.createContext({
    document: { addEventListener() {}, hidden: false, activeElement: null, querySelectorAll: () => [] }, setInterval() {}, setTimeout() {},
    escapeHtml: (v) => String(v).replace(/</g, '&lt;'), dot: (k) => `[${k}]`, OBS_LINK_BUSY: ['working'], latestStreams: [{ name: 'phone' }], sent: [],
    renderServerStreams() {}, pollObsCamera() {}, nowPoll() {}, connectObs() {}, nowUndo: { action: 'undo-camera', name: 'phone' }, AbortSignal, obsPlayUrl: (n) => `flv:${n}`,
    fetch: async () => ({ ok: true, json: async () => page.view }),
    obsCameraPost: async (url, body) => { page.sent.push([url, body]); return answers.post || { ok: true, message: '' }; },
  });
  vm.runInContext(code, page);
  const run = (js) => vm.runInContext(js, page);
  return {
    page, run,
    html: (view) => { page.view = { sure: true, link: { step: 'idle' }, ...view }; return run("liveObsOf('phone').view = view; liveObsHtml('phone')"); },
  };
}

test('у каждого состояния свои слова и не больше одной кнопки', () => {
  const cases = [
    [{ state: 'none', scene: 'Дом' }, 'add', /Нет в OBS[^]*>Добавить</],
    [{ state: 'none', scene: 'Стоп', fallback: true }, null, /открыта заставка/],
    [{ state: 'none', reason: 'old_address' }, 'add', /без картинки[^]*Исправить/],
    [{ state: 'ready', here: true, scene: 'Дом' }, 'remove', /\[ok\][^]*Добавлено в OBS[^]*«Дом»[^]*Убрать/],
    [{ state: 'ready', here: true, scene: 'Дом', hidden: true }, 'add', /Скрыто[^]*Показать/],
    [{ state: 'ready', here: true, scene: 'Дом', hidden: true, inside: 'Группа' }, null, /Внутри «Группа»/],
    [{ state: 'ready', here: true, scene: 'Дом', inside: 'Группа' }, null, /Добавлено/],
    [{ state: 'ready', here: false, scene: 'Парк' }, 'add', /другая сцена[^]*«Парк»[^]*Добавить и сюда/],
    [{ state: 'closed' }, 'connect', /OBS закрыт[^]*Запустить/],
    [{ state: 'closed', sure: false }, 'connect', /не отвечает/],
    [{ state: 'password' }, 'connect', /не пускает/],
    [{ state: 'unknown' }, 'connect', /не отвечает/],
    [{ state: 'closed', link: { step: 'working', text: 'Настраиваю' } }, null, /Настраиваю/],
  ];
  for (const [view, action, words] of cases) {
    const html = openPage().html(view);
    assert.deepEqual([...html.matchAll(/data-live-obs="([\w-]+)"/g)].map((m) => m[1]), action ? [action] : [], JSON.stringify(view));
    assert.match(html, words);
    assert.doesNotMatch(html, /Копировать|localhost/);
  }
});

test('убрать спрашивает, потом зовёт сервер и гасит «Вернуть как было»', async () => {
  const { page, html, run } = openPage();
  html({ state: 'ready', here: true, scene: 'Дом' });
  assert.match(run("liveObsAsk('phone', 'remove'); liveObsHtml('phone')"), /Зрители перестанут[^]*remove-yes[^]*cancel/);
  page.view = { state: 'none', scene: 'Дом', link: {} };
  await run("liveObsRun('phone', 'remove-yes')");
  assert.deepEqual(page.sent.map(([u, b]) => [u, b.name]), [['/api/obs/camera/remove', 'phone']]);
  assert.match(run("liveObsHtml('phone')"), /Нет в OBS/);
  assert.equal(page.sent[0][1].scene, 'Дом', 'сцена, про которую спросили');
  assert.equal(run('nowUndo'), null);
  run("nowUndo = { action: 'stop-stream' }");
  await run("liveObsRun('phone', 'remove-yes')");
  assert.equal(run('nowUndo.action'), 'stop-stream', 'чужую отмену не гасим');
});

test('имя, которое сервер не примет: остаётся ссылка', async () => {
  const { page, run } = openPage();
  page.fetch = async () => ({ ok: false, status: 400 });
  await run("liveObsLook('my.cam').catch(() => {})");
  assert.match(run("liveObsHtml('my.cam')"), /copy-addr[^]*flv:my\.cam/);
});

test('подключить не вышло — видно почему', () => {
  assert.match(openPage().html({ state: 'closed', link: { step: 'no_obs', text: 'OBS не найден' } }), /OBS закрыт[^]*OBS не найден[^]*Запустить/);
});

test('экран занят: спрашиваем, прежде чем закрыть', async () => {
  const { page, html, run } = openPage({ post: { ok: false, needsOver: true, message: 'Весь экран занимает «Игра»' } });
  html({ state: 'none', scene: 'Дом' });
  await run("liveObsRun('phone', 'add')");
  assert.match(run("liveObsHtml('phone')"), /«Игра»[^]*Положить поверх[^]*Отмена/);
  await run("liveObsRun('phone', 'over')");
  assert.equal(page.sent[1][1].over, true);
});

test('не вышло — причина видна рядом с кнопкой', async () => {
  const { html, run } = openPage({ post: { ok: false, message: 'OBS <задумался>' } });
  html({ state: 'none', scene: 'Дом' });
  await run("liveObsRun('phone', 'add')");
  assert.match(run("liveObsHtml('phone')"), /Добавить[^]*OBS &lt;задумался>/);
});
