// Что человек видит в разделе «Улучшение картинки». Кусок app.js выполняем в песочнице
// с заглушками вместо остальной панели.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const app = fs.readFileSync(path.join(__dirname, 'public', 'app.js'), 'utf8');
const from = app.indexOf('// --- Раздел «Улучшение картинки»');
const to = app.indexOf('enhanceSwitchEl.onclick = toggleEnhance;');
const src = app.slice(from, to);

function el() {
  return { hidden: true, innerHTML: '', onclick: null, querySelector: () => el(), querySelectorAll: () => [], setAttribute() {} };
}

function openPage({ live = true, saved = {} } = {}) {
  const sent = [];
  const elements = {};
  const body = { html: '' };
  const page = vm.createContext({
    localStorage: { getItem: (k) => (k in saved ? saved[k] : null), setItem: (k, v) => { saved[k] = v; } },
    document: {
      getElementById: (id) => {
        elements[id] = elements[id] || el();
        return elements[id];
      },
    },
    escapeHtml: (v) => String(v).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/"/g, '&quot;'),
    dot: (k) => `<i class="${k}"></i>`,
    switchHtml: ({ on, label }) => `<switch on="${on}">${label}</switch>`,
    streamChipsHtml: () => '',
    streamCandidates: () => ['phone'],
    defaultStream: () => 'phone',
    isLive: () => live,
    addrRow: (label, value) => `<addr>${label} ${value}</addr>`,
    obsPlayUrl: (n) => `http://srs/live/${n}.flv`,
    OBS_WEBSOCKET_HOWTO: '<howto/>',
    bindCopyButtons: () => {},
    swapHtml: (_, html) => { body.html = html; },
    setSwitch: () => {},
    renderSectionNav: () => {},
    setSection: () => {},
    nudge: () => {},
    fetch: async (url, init) => { sent.push([url, init && init.body && JSON.parse(init.body)]); return { ok: true, json: async () => ({}) }; },
  });
  vm.runInContext(src, page);
  const render = (state) => {
    page.next = { imageExists: true, buildStatus: 'idle', connected: true, streamName: 'phone', obs: { state: 'switched' }, ...state };
    vm.runInContext('enhanceState = next; enhanceBodyHtml = ""; renderEnhanceBody()', page);
    return body.html;
  };
  return { page, sent, render, saved };
}

// Видимое новичку — всё, кроме спойлера «Для опытных».
const visible = (html) => html.replace(/<details[\s\S]*<\/details>/, '');

test('1080p: улучшать нечего, без цифр', () => {
  const { render } = openPage();
  const html = visible(render({ state: 'pass', inWidth: 1920, inHeight: 1080 }));
  assert.match(html, /Телефон шлёт 1080p — улучшать нечего/);
  assert.doesNotMatch(html, /мс|к\/с|×/);
});

test('720p: довожу до 1080p; стоймя — тоже по короткой стороне', () => {
  const { render } = openPage();
  assert.match(render({ state: 'enhance', inWidth: 1280, inHeight: 720, outWidth: 1920, outHeight: 1080, outputLive: true }),
    /Телефон шлёт 720p — довожу до 1080p/);
  assert.match(render({ state: 'enhance', inWidth: 720, inHeight: 1280, outWidth: 1080, outHeight: 1920, outputLive: true }),
    /Телефон шлёт 720p — довожу до 1080p/);
  assert.match(render({ state: 'enhance', inWidth: 1920, inHeight: 1080, outWidth: 3840, outHeight: 2160, outputLive: true }),
    /довожу до 4K/);
});

test('видеокарта не успевает — показываю как есть', () => {
  const { render } = openPage();
  assert.match(render({ state: 'slow', inWidth: 1280, inHeight: 720 }), /Видеокарта не успевает — показываю как есть/);
});

test('ещё не начал и нет эфира', () => {
  const { render } = openPage();
  assert.match(render({ state: null }), /Готовлюсь/);
  const off = openPage({ live: false });
  assert.match(off.render({ state: null }), /Жду эфир/);
});

test('эксперту — только цель и плавность, ни силы, ни очистки, ни характера', () => {
  const { render } = openPage();
  const html = render({ state: 'pass', inWidth: 1920, inHeight: 1080 });
  const expert = /<details[\s\S]*<\/details>/.exec(html)[0];
  assert.match(expert, /Для опытных/);
  assert.match(expert, /data-target="auto"[^>]*>Авто/);
  assert.match(expert, /1440p/);
  assert.match(expert, /4K/);
  assert.match(expert, /Twitch/);
  assert.match(expert, /Вдвое плавнее/);
  assert.doesNotMatch(html, /Сила|Очистк|Резко|Натурально|Чистить|Без увеличения|Было|Стало|enhance-demo/);
});

test('OBS переключился сам — про ссылку молчим; не нашёлся — ссылка руками', () => {
  const { render } = openPage();
  const base = { state: 'enhance', inWidth: 1280, inHeight: 720, outWidth: 1920, outHeight: 1080, outputLive: true, outputName: 'phone_enh' };
  assert.doesNotMatch(render(base), /<addr>/);
  assert.match(render({ ...base, obs: { state: 'not_found' } }), /<addr>Улучшенный эфир http:\/\/srs\/live\/phone_enh\.flv/);
  assert.match(render({ ...base, obs: { state: 'unreachable' } }), /<howto\/>/);
  // Пока панель переключает OBS (idle), ложной ошибки «не найден» нет.
  assert.doesNotMatch(render({ ...base, obs: { state: 'idle' } }), /не найден|<addr>/);
  // 1080p — улучшенного потока нет, и ссылку не предлагаем.
  assert.doesNotMatch(render({ ...base, state: 'pass', obs: { state: 'not_found' } }), /<addr>/);
});

test('сохранённое прежней панелью: «Без увеличения» и силы — как авто', async () => {
  const { page, sent } = openPage({ saved: { bondcast_enhance_target: 'same', bondcast_enhance_opts: '{"style":"sharp","clean":0.3,"smooth":true}' } });
  await vm.runInContext('connectEnhance("phone")', page);
  assert.deepEqual(sent[0], ['/api/enhance/connect', { name: 'phone', target: 'auto', smooth: true }]);
});
