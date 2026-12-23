// Шаг «Камера в OBS»: что человек видит и какие кнопки жмёт в каждом состоянии.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const read = (name) => fs.readFileSync(path.join(__dirname, 'public', name), 'utf8');
const app = read('app.js');
const cut = (from, to) => app.slice(app.indexOf(from), app.indexOf(to, app.indexOf(from)));

function openPage() {
  const page = vm.createContext({
    document: { addEventListener() {}, hidden: false }, setInterval() {}, setTimeout() {}, window: { location: {} }, sent: [],
    escapeHtml: (v) => String(v).replace(/</g, '&lt;'), dot: (k) => `[${k}]`, icon: () => '', stepped: 0,
    pathHtml: String, addrRow: (label, value) => `addr:${value}`, watchHost: () => ({ mobileSrtlaHost: '192.168.1.50' }),
    renderFlowList() { page.stepped += 1; }, refreshObsScenes() {}, activeFlowId: 'bondcast', currentStreamName: 'phone', inviteStreamName: 'friend',
    fetch: async (url, init) => { page.sent.push([url, init && init.body]); return { ok: true, json: async () => page.answer }; },
  });
  vm.runInContext([cut('const NUM =', '// Шаг с ошибкой'), cut('function obsPlayUrl', 'function formatLiveSince'), read('obs-camera.js')].join('\n'), page);
  const L = { step: 'idle', text: null };
  return {
    page,
    render: (s, result = null) => {
      page.next = { s: { sure: true, link: L, ...s }, result };
      return vm.runInContext("obsCamera = next.s; obsCameraName = 'phone'; obsCameraResult = next.result && { name: 'phone', ...next.result }; obsCameraStepHtml('phone')", page);
    },
  };
}

test('у каждого состояния одна главная кнопка и ссылка руками', () => {
  const { render } = openPage();
  const cases = [
    [{ state: 'closed' }, 'connect', /Запустить OBS/],
    [{ state: 'closed', sure: false }, 'connect', /не пускает панель[^]*Подключить OBS/],
    [{ state: 'disabled' }, 'connect', /Закрой OBS/],
    [{ state: 'password' }, 'connect', /пароль/],
    [{ state: 'unknown' }, 'connect', /не отвечает/],
    [{ state: 'none', scene: 'Дом' }, 'add', /Появится в сцене «Дом»/],
    [{ state: 'none', scene: 'Дом', reason: 'old_address' }, 'add', /старый адрес[^]*Исправить/],
    [{ state: 'ready', scene: 'Дом', here: true, hidden: true }, 'add', /Показать/],
  ];
  for (const [s, action, words] of cases) {
    const html = render(s);
    assert.deepEqual([...html.matchAll(/data-obs-camera="(\w+)"/g)].map((m) => m[1]), [action], s.state);
    assert.match(html, words);
    assert.ok(html.includes('addr:http://localhost:8080/live/phone.flv') && html.includes('OBS на другом компьютере'));
    assert.ok(html.includes('addr:http://192.168.1.50:8080/live/phone.flv'));
  }
});

test('скрипт работает: вместо кнопки его слова', () => {
  const html = openPage().render({ state: 'disabled', link: { step: 'close', text: 'Закрой OBS — остальное сделаю сам.' } });
  assert.match(html, /остальное сделаю сам/);
  assert.match(html, /spinner/);
  assert.doesNotMatch(html, /data-obs-camera/);
});

test('камера на месте: без лишних слов, отмена названа вместе со своей сценой', () => {
  const { render } = openPage();
  const said = { ok: true, message: 'Камера в сцене «Дом»' };
  const here = render({ state: 'ready', scene: 'Дом', here: true, canUndo: true, undoScene: 'Дом' }, said);
  assert.match(here, />Вернуть как было</);
  assert.ok(!here.includes(said.message));
  assert.match(render({ state: 'ready', scene: 'Дом', here: true, canUndo: true, undoScene: 'Парк' }), /Вернуть как было в «Парк»/);
  assert.match(render({ state: 'ready', scene: 'Дом' }), /Добавить и в открытую сцену/);
});

test('экран занят игрой: спрашиваем, а не закрываем', async () => {
  const { page, render } = openPage();
  const html = render({ state: 'none', scene: 'Дом' }, { ok: false, needsOver: true, message: 'Весь экран занимает «Игра»' });
  assert.match(html, /«Игра»[^]*data-obs-camera="over"[^]*Положить поверх/);
  page.answer = { ok: true, message: 'x' };
  await vm.runInContext("runObsCamera('over')", page);
  assert.deepEqual(JSON.parse(page.sent[0][1]), { name: 'phone', over: true });
});

test('«Подключить OBS»: сначала предупреждаем панель, потом зовём скрипт', async () => {
  const { page } = openPage();
  page.answer = { ok: true };
  await vm.runInContext('connectObs()', page);
  assert.equal(page.sent[0][0], '/api/obs/link/start');
  assert.equal(page.window.location.href, 'bondcast-obs://connect');
});

test('«Копировать» без https: через выделение', async () => {
  const run = async ({ clipboard, secure, works = true }) => {
    const log = [];
    const page = vm.createContext({
      navigator: { clipboard: clipboard && { writeText: async (x) => { log.push(['clipboard', x]); } } }, window: { isSecureContext: secure },
      document: {
        activeElement: null, body: { append() {} },
        createElement: () => { const box = { style: {}, select() { log.push(['select', box.value]); }, remove() { log.push(['remove']); } }; return box; },
        execCommand: () => works,
      },
    });
    vm.runInContext(read('copy-text.js'), page);
    return [await vm.runInContext("copyText('abc')", page), log];
  };
  assert.deepEqual(await run({ clipboard: true, secure: true }), [true, [['clipboard', 'abc']]]);
  assert.deepEqual(await run({ clipboard: false, secure: false }), [true, [['select', 'abc'], ['remove']]]);
  assert.equal((await run({ clipboard: false, secure: false, works: false }))[0], false);
});

test('файлы страницы стоят в нужном порядке', () => {
  const html = read('index.html');
  const at = (name) => html.indexOf(`<script src="${name}">`);
  assert.ok(at('copy-text.js') > 0 && at('obs-camera.js') > 0 && at('obs-camera.js') < at('app.js'));
});
