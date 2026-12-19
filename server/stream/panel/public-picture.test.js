// Что человек читает в «Картинке для зрителей». Файл — для браузера, поэтому выполняем его
// в песочнице с заглушками вместо app.js.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const src = fs.readFileSync(path.join(__dirname, 'public', 'obs-picture.js'), 'utf8');

function openPage() {
  const sent = [];
  const page = vm.createContext({
    document: { getElementById: () => ({ addEventListener: () => {} }), addEventListener: () => {}, hidden: false },
    uiState: { section: 'picture' },
    escapeHtml: (v) => String(v).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/"/g, '&quot;'),
    detailsHtml: (title, body) => `<details>${title}${body}</details>`,
    dot: () => '',
    icon: () => '',
    swapHtml: () => {},
    renderSectionNav: () => {},
    setInterval: () => {},
    OBS_WEBSOCKET_HOWTO: '',
    fetch: async (url, init) => { sent.push([url, init && init.body]); return { ok: true, json: async () => state() }; },
  });
  vm.runInContext(src, page);
  const render = (s, result = null) => {
    page.next = { s, result };
    return vm.runInContext('pictureState = next.s; pictureResult = next.result; pictureError = null; pictureHtml()', page);
  };
  return { page, sent, render };
}
const state = (over = {}) => ({
  items: [], notes: [], saved: [], busy: null, uplink: null, canMeasure: true, result: null,
  summary: { side: 1080, fps: '24 кадра в секунду', kbps: 6000, encoder: 'видеокарта' }, ...over,
});
const later = { id: 'fps', title: 'Частота', why: 'плохо', then: 'станет', canFix: true, later: true };

test('ждать надо не только эфира: запись и виртуальную камеру называем своими словами', () => {
  const { render } = openPage();
  for (const [busy, right, wrong] of [['stream', /После эфира/, /запис/i], ['record', /После записи/, /после эфира/i], ['other', /виртуальную камеру/, /после эфира/i]]) {
    const html = render(state({ busy, items: [later], canMeasure: false }), { action: 'fix', done: 1, failed: [], later: 1, busy });
    assert.match(html, right);
    assert.doesNotMatch(html, wrong, busy);
  }
});

test('вернуть нечего — так и говорим; вернулось не всё — не пишем «как было»', () => {
  const { render } = openPage();
  const none = { action: 'restore', done: 0, failed: [], later: 0, mine: 0, busy: null };
  assert.match(render(state(), none), /Возвращать нечего/);
  assert.match(render(state(), { ...none, done: 2 }), /Вернул как было/);
  const part = render(state(), { ...none, done: 2, failed: [{ title: 'Источника «cam» больше нет в OBS', error: 'не вернул' }] });
  assert.match(part, /Вернул, но не всё[^]*«cam» больше нет/);
  assert.doesNotMatch(part, /как было/);
});

test('сокращений без пояснения нет', () => {
  const html = openPage().render(state());
  assert.doesNotMatch(html, /к\/с|кбит\/с/);
  assert.match(html, /24 кадра в секунду/);
  for (const word of ['Битрейт', 'Кадров в секунду', 'NVENC']) assert.match(html, new RegExp(`<b>${word}</b> — `));
});

test('битрейт без замера: вместо «Исправить» — «Измерить интернет»', () => {
  const { render } = openPage();
  const item = { id: 'bitrate', title: 'Битрейт 2500 — мало', why: 'плохо', then: 'сначала измерь', canFix: false, measureFirst: true };
  const html = render(state({ items: [item] }));
  assert.match(html, /data-picture="measure"[^>]*>Измерить интернет/);
  assert.doesNotMatch(html, /data-picture="bitrate"/);
});

test('удалённый профиль: видно, что пропало, и есть «Забыть»', () => {
  const lost = { label: 'Битрейт', from: '2500', to: '6000', mine: null, elsewhere: null, lost: 'Профиля «T» больше нет в OBS', canAdopt: true };
  const html = openPage().render(state({ saved: [lost] }));
  assert.match(html, /Профиля «T» больше нет/);
  assert.match(html, /data-picture="forget"/);
  assert.match(html, /data-picture="adopt"/);
  assert.doesNotMatch(html, /data-picture="restore"/);
});

test('кнопка думает — видно, чего ждём', async () => {
  const { page, render } = openPage();
  const working = (step) => {
    page.step = step;
    vm.runInContext("picturePending = 'all'; pictureStep = step", page);
    return render(state({ items: [{ ...later, later: false }] }));
  };
  assert.match(working(null), /spinner[^]*Меняю настройки OBS/);
  assert.match(working('Жду, пока OBS откроет камеру «cam»'), /spinner[^]*Жду, пока OBS откроет камеру «cam»/);
});

test('картинки с камеры ещё нет — не пишем «Всё хорошо»', () => {
  const { render } = openPage();
  assert.match(render(state()), /Всё хорошо/);
  const html = render(state({ opening: ['cam'] }));
  assert.doesNotMatch(html, /Всё хорошо/);
  assert.match(html, /Жду картинку с камеры «cam»/);
});

test('OBS потерял профиль — вместо проверок предлагаем копию', () => {
  const html = openPage().render({ emptied: 'T', items: [], notes: [], saved: [], result: null });
  assert.match(html, /потерял настройки профиля «T»/);
  assert.match(html, /data-picture="revive"/);
  assert.match(html, /data-picture="dropCopy"/);
  assert.doesNotMatch(html, /Всё хорошо/);
});

test('каждая кнопка называет своё действие — пустых запросов страница не шлёт', async () => {
  const { page, sent } = openPage();
  for (const action of ['all', 'restore', 'force', 'mine', 'adopt', 'forget', 'revive', 'dropCopy', 'measure', 'fps']) await vm.runInContext(`runPicture('${action}')`, page);
  const bodies = sent.filter(([, body]) => body).map(([, body]) => body);
  assert.equal(bodies.length, 10);
  assert.ok(bodies.every((b) => b !== '{}'), bodies.join());
});
