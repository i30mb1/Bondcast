// Чем снимают: сразу шаги Bondcast, другой способ — под строкой, выбор помнится, пустой панели не бывает.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = (name) => fs.readFileSync(path.join(__dirname, 'public', name), 'utf8');
const src = read('source.js');

function page(saved = null) {
  const store = new Map(saved === null ? [] : [['bondcast_flow', saved]]);
  const els = {};
  const env = { els, store, focus: '', shown: [], drawn: 0 };
  const el = (id) => (els[id] = els[id] || {
    id, hidden: false, innerHTML: '', attrs: {}, on: {}, top: 0,
    addEventListener(type, fn) { this.on[type] = fn; }, setAttribute(k, v) { this.attrs[k] = v; },
    focus() { env.focus = id; }, getBoundingClientRect() { return { top: this.top }; },
    scrollIntoView(o) { env.shown.push([id, o.block]); },
  });
  const ctx = vm.createContext({
    document: { getElementById: el }, window: { matchMedia: () => ({ matches: true }) },
    localStorage: { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, v) },
    setTimeout: (fn) => fn(), setHtml: (node, html) => { node.innerHTML = html; }, escapeHtml: String, icon: () => '',
    animateHeight: (node, render) => render(), flowPanelEl: el('flowPanel'),
  });
  vm.runInContext(src, ctx);
  ctx.renderFlowList = () => { env.drawn += 1; ctx.renderFlowSource(); };
  ctx.renderFlowSource();
  env.ctx = ctx;
  env.flow = () => vm.runInContext('activeFlowId', ctx);
  env.click = (id) => els[id].on.click({});
  env.pick = (id) => els.flowChoice.on.click({ target: { closest: () => ({ dataset: { flow: id } }) } });
  return env;
}

test('первый вход: сразу Bondcast, без заголовка, выбор свёрнут', () => {
  const p = page();
  assert.equal(p.flow(), 'bondcast');
  assert.deepEqual([p.els.flowHead.hidden, p.els.flowOther.hidden, p.els.flowChoice.hidden], [true, false, true]);
  assert.equal(p.els.flowOtherBtn.attrs['aria-expanded'], 'false');
});

test('строка раскрывает выбор из двух и сворачивает обратно', () => {
  const p = page();
  p.click('flowOtherBtn');
  assert.equal(p.els.flowChoice.hidden, false);
  assert.equal(p.els.flowOtherBtn.attrs['aria-expanded'], 'true');
  assert.deepEqual(p.els.flowChoice.innerHTML.match(/data-flow="([\w-]+)"/g), ['data-flow="other-app"', 'data-flow="invite"']);
  assert.deepEqual(p.shown, [['flowOther', 'nearest']]);
  p.click('flowOtherBtn');
  assert.equal(p.els.flowChoice.hidden, true);
  assert.equal(p.flow(), 'bondcast');
});

for (const [id, title] of [['other-app', 'Другое приложение'], ['invite', 'Компьютер друга']]) {
  test(`${title}: запоминается, виден сразу, возврат — кнопкой`, () => {
    const p = page();
    p.click('flowOtherBtn');
    p.els.flowTitle.top = -900;
    p.pick(id);
    assert.equal(p.store.get('bondcast_flow'), id);
    assert.deepEqual([p.focus, p.shown.at(-1)], ['flowTitle', ['flowTitle', 'start']]);

    const again = page(id);
    assert.equal(again.flow(), id);
    assert.deepEqual([again.els.flowHead.hidden, again.els.flowTitle.innerHTML, again.els.flowOther.hidden], [false, title, true]);
    again.click('flowBack');
    assert.deepEqual([again.flow(), again.store.get('bondcast_flow'), again.focus], ['bondcast', 'bondcast', 'flowPanel']);
    assert.deepEqual([again.els.flowHead.hidden, again.els.flowOther.hidden, again.els.flowChoice.hidden], [true, false, true]);
  });
}

test('повторное нажатие и чужое сохранённое значение не оставляют панель пустой', () => {
  const p = page('other-app');
  p.ctx.setActiveFlow('other-app');
  assert.equal(p.flow(), 'other-app');
  p.ctx.setActiveFlow(null);
  assert.equal(p.flow(), 'bondcast');
  for (const saved of ['', 'null', 'что-то старое', 'bondcast']) assert.equal(page(saved).flow(), 'bondcast');
});

test('карточка «Сейчас» меняет способ, не трогая фокус и прокрутку', () => {
  const p = page('invite');
  p.ctx.setActiveFlow('bondcast');
  assert.deepEqual([p.focus, p.shown, p.drawn], ['', [], 1]);
});

test('страница: ряда плашек нет, source.js стоит до app.js, все его узлы на месте', () => {
  const html = read('index.html');
  assert.ok(!html.includes('Откуда идёт картинка') && !html.includes('flowSelector'));
  assert.ok(html.indexOf('src="source.js"') > 0 && html.indexOf('src="source.js"') < html.indexOf('src="app.js"'));
  for (const [, id] of src.matchAll(/getElementById\('(\w+)'\)/g)) assert.ok(html.includes(`id="${id}"`), id);
  assert.ok(html.indexOf('id="flowPanel"') < html.indexOf('id="flowOther"'));
});
