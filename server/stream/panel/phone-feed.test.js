// Рассказ телефона об эфире: сети, слабая связь, конец. Строки — тем же видом, что отдаёт telemetry/columns.js.
const test = require('node:test');
const assert = require('node:assert/strict');
const { createPhoneFeed } = require('./phone-feed');
const { createColumns } = require('../telemetry/columns');

const NOW = 1e12;
const WIFI = (kb = 3000, a = true) => ({ id: 1, n: 'WIFI', a, kb });
const CELL = (kb = 1000, a = true) => ({ id: 2, n: 'CELLULAR', a, kb });

// seconds — [{ br, drop, ph, links }], последняя — сейчас.
async function feedOf(seconds, { info = {}, time = NOW } = {}) {
  const columns = createColumns();
  seconds.forEach((s, i) => columns.push({ k: 's', t: NOW - (seconds.length - 1 - i) * 1000, ph: 'live', br: 5000, drop: 0, links: [WIFI(), CELL()], ...s }));
  const session = { id: 's1', stream: 'h:phone', live: true, ended: false, start: NOW - 1e6, end: NOW, size: 100, max: 8000, clock: 0, ...info };
  let proofs = 0;
  const feed = createPhoneFeed({
    overview: async () => [session],
    follow: (id, from, onPart) => { onPart({ info: session, phone: columns.take() }); return () => {}; },
    hash: (name) => `h:${name}`,
    onOutside: () => { proofs += 1; },
    now: () => time,
  });
  await feed.tick(['phone']);
  return { view: feed.view('phone'), proofs, feed };
}
const times = (n, s) => Array.from({ length: n }, () => ({ ...s }));

test('обе сети несут поток: доли, и сотовая доказывает дорогу с улицы', async () => {
  const { view, proofs } = await feedOf(times(30, {}));
  assert.deepEqual(view.nets.map((n) => [n.label, n.up, n.share]), [['Wi-Fi', true, 75], ['Сотовая', true, 25]]);
  assert.deepEqual([view.fresh, view.weak, view.lost, proofs], [true, false, null, 1]);
});

test('доказательство — только настоящий поток через сотовую', async () => {
  for (const links of [[WIFI()], [WIFI(), CELL(0)], [WIFI(), CELL(900, false)]]) assert.equal((await feedOf(times(30, { links }))).proofs, 0);
  assert.equal((await feedOf([...times(30, {}), { links: [WIFI()] }])).proofs, 0);
  assert.equal((await feedOf(times(4, {}))).proofs, 0, 'четыре секунды — мало');
  assert.equal((await feedOf(times(30, { ph: 'retry' }))).proofs, 0);
  assert.equal((await feedOf(times(30, {}), { time: NOW + 60000 })).proofs, 0, 'старый хвост');
});

test('сеть пропала: не мигает на одной секунде', async () => {
  const cut = (sec, links) => feedOf([...times(40, {}), ...times(sec, { links })]).then((r) => r.view.lost);
  assert.equal(await cut(2, [CELL()]), null);
  assert.deepEqual(await cut(3, [CELL()]), { gone: 'WIFI', via: 'CELLULAR' });
  assert.deepEqual(await cut(3, [WIFI(0, false), CELL()]), { gone: 'WIFI', via: 'CELLULAR' });
  assert.deepEqual(await cut(5, [WIFI()]), { gone: 'CELLULAR', via: 'WIFI' });
  assert.equal(await cut(5, []), null, 'пропали обе — это уже обрыв');
  // Дома вышел без сотовой — ничего не пропадало.
  assert.equal((await feedOf(times(40, { links: [WIFI()] }))).view.lost, null);
  const gone = await feedOf([...times(40, {}), ...times(5, { links: [CELL()] })]);
  assert.deepEqual(gone.view.nets.map((n) => [n.id, n.up]), [['WIFI', false], ['CELLULAR', true]]);
});

test('слабая связь: десять секунд подряд, разгон не в счёт', async () => {
  const weak = (rows, more) => feedOf(rows, more).then((r) => r.view.weak);
  assert.equal(await weak([...times(30, {}), ...times(9, { br: 800 })]), false);
  assert.equal(await weak([...times(30, {}), ...times(10, { br: 800 })]), true);
  assert.equal(await weak(times(15, { br: 800 })), false, 'только начали');
  assert.equal(await weak(times(30, { br: 900 }), { info: { max: 1000 } }), false, 'человек сам так поставил');
  assert.equal(await weak(times(30, {}).map((s, i) => ({ ...s, drop: i * 5 }))), true, 'видео выбрасывается');
});

test('конец эфира, старый эфир и молчание', async () => {
  const ended = await feedOf(times(30, {}), { info: { ended: true } });
  assert.deepEqual([ended.view.ended, ended.view.fresh], [true, false]);
  assert.equal((await feedOf(times(30, {}), { time: NOW + 20000 })).view.fresh, false);
  assert.equal(ended.feed.view('чужой'), null);
});
