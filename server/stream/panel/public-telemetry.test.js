// Слова в списке событий: сам файл — для браузера, поэтому выполняем его в песочнице.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const src = fs.readFileSync(path.join(__dirname, 'public', 'telemetry.js'), 'utf8');
const from = src.indexOf('const TELE_LINKS');
const page = vm.createContext({});
vm.runInContext(src.slice(from, src.indexOf('// --- Графики ---', from)), page);
const plain = (v) => JSON.parse(JSON.stringify(v));

test('причины снижения: каждая, что даёт AbrControllerImpl, — словами', () => {
  const said = {
    'down:rtt=240/50 queue=12': 'выросла задержка (240/50, очередь 12)',
    'down:loss=12%': 'много потерь (12%)',
    'down:sndBuf=1400': 'телефон не успевает отправлять (1400)',
    'down:drop': 'часть видео не успела уйти и выброшена',
    'down:link -50%': 'пропала одна из сетей (-50%)',
  };
  for (const [m, text] of Object.entries(said)) assert.equal(page.teleWhy(m), text);
  // Чужое не переводим и не теряем.
  for (const m of ['down:нечто', 'manual', undefined]) assert.equal(page.teleWhy(m), m);
});

test('подъёмы битрейта подряд — одной строкой, исходные события целы', () => {
  const up = (t, from, to) => ({ t, e: 'abr', from, to });
  const events = [up(0, 1000, 1100), up(500, 1100, 1200), { t: 600, e: 'link_up' }, up(700, 1200, 1300), up(900, 1300, 800), up(2000, 800, 900), up(20000, 900, 1000)];
  const before = plain(events);
  const merged = plain(page.teleMergeRaises(events)).map(({ t, from = 0, to = 0 }) => [t, from, to]);
  assert.deepEqual(merged, [[500, 1000, 1200], [600, 0, 0], [700, 1200, 1300], [900, 1300, 800], [2000, 800, 900], [20000, 900, 1000]]);
  assert.deepEqual(plain(events), before);
});
