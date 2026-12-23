// Части сервера: сама поднимает один раз, против воли человека — никогда. И учёт обрывов эфира.
const test = require('node:test');
const assert = require('node:assert/strict');
const { createKeeper, RETRY_MS } = require('./keeper');
const { createAir } = require('./air');

const UP = { found: true, running: true, state: 'running', startedAt: new Date(0).toISOString() };
const DOWN = { found: true, running: false, state: 'exited', error: '' };

function setup({ saved = {}, startWorks = true } = {}) {
  const env = { time: 0, srs: UP, started: 0, updating: false, saved };
  env.keeper = createKeeper({
    names: ['srs'],
    inspect: async () => env.srs,
    start: async () => {
      env.started += 1;
      if (!startWorks) throw new Error('port is already allocated');
      env.srs = { ...UP, startedAt: new Date(env.time).toISOString() };
    },
    memory: { get: (k) => env.saved[k], set: (k, v) => { env.saved[k] = v; } },
    isUpdating: () => env.updating,
    now: () => env.time,
  });
  env.run = async (sec) => { for (let i = 0; i < sec; i += 5) { env.time += 5000; await env.keeper.tick(); } };
  return env;
}

test('упавшую часть поднимает один раз и не раньше, чем через двадцать секунд', async () => {
  const env = setup();
  await env.run(120);
  env.srs = DOWN;
  await env.run(5);
  assert.deepEqual(env.keeper.view().down, [], 'секунду назад остановился — это может быть перезапуск');
  await env.run(10);
  assert.equal(env.started, 0);
  assert.equal(env.keeper.view().down[0].willTry, true);
  await env.run(20);
  assert.equal(env.started, 1);
  assert.deepEqual(env.keeper.view().down, []);
  // Упал снова — второй раз сам не лезет, просит человека.
  env.srs = DOWN;
  await env.run(300);
  assert.equal(env.started, 1);
  assert.deepEqual([env.keeper.view().down[0].willTry, env.keeper.view().down[0].starting], [false, false]);
  await env.run(RETRY_MS / 1000);
  assert.equal(env.started, 2, 'через час — это уже другой случай');
});

test('остановил человек — не поднимает, даже после перезапуска панели', async () => {
  const env = setup();
  await env.run(120);
  env.keeper.noteHuman('srs', true);
  env.srs = DOWN;
  await env.run(600);
  assert.equal(env.started, 0);
  assert.equal(env.keeper.view().down[0].human, true);
  const again = setup({ saved: env.saved });
  again.srs = DOWN;
  await again.run(600);
  assert.equal(again.started, 0);
  // Человек запустил ярлыком — запрет снят, следующую поломку чиним сами.
  again.srs = { ...UP, startedAt: new Date(again.time + 1e6).toISOString() };
  await again.run(10);
  again.srs = DOWN;
  await again.run(60);
  assert.equal(again.started, 1);
});

test('опрос, начатый до остановки, запрет не снимает', async () => {
  const env = setup();
  await env.run(120);
  env.keeper.noteHuman('srs', true);
  await env.run(5); // Docker ещё показывает «работает»
  env.srs = DOWN;
  await env.run(120);
  assert.equal(env.started, 0);
});

test('не мешает запуску панели, обновлению и удалённому контейнеру', async () => {
  const fresh = setup();
  fresh.srs = DOWN;
  await fresh.run(50);
  assert.equal(fresh.started, 0, 'стек ещё поднимается');
  const updating = setup();
  updating.updating = true;
  await updating.run(120);
  updating.srs = DOWN;
  await updating.run(300);
  assert.equal(updating.started, 0);
  const removed = setup();
  await removed.run(120);
  removed.srs = { found: false, running: false, state: 'not_found' };
  await removed.run(300);
  assert.equal(removed.started, 0);
  assert.equal(removed.keeper.view().down[0].found, false);
});

test('не поднялся, падает по кругу, Docker молчит', async () => {
  const env = setup({ startWorks: false });
  await env.run(120);
  env.srs = DOWN;
  await env.run(60);
  assert.equal(env.started, 1);
  assert.match(env.keeper.view().down[0].error, /allocated/);
  env.srs = { ...UP, state: 'restarting' };
  await env.run(20);
  assert.deepEqual(env.keeper.view().down, []);
  await env.run(20);
  assert.equal(env.keeper.view().down[0].looping, true);
  env.srs = { dockerError: 'нет' };
  await env.run(5);
  assert.equal(env.keeper.view().docker, true, 'один промах — не поломка');
  await env.run(5);
  assert.equal(env.keeper.view().docker, false);
});

test('эфир: обрывы, конец и новый эфир под тем же именем', () => {
  let time = 1000;
  const air = createAir({ now: () => time });
  const at = (sec, ...names) => { time = 1000 + sec * 1000; air.note(names.map((name) => ({ name }))); };
  at(0, 'phone');
  at(60, 'phone');
  at(62);
  assert.equal(air.pick().goneAt, 63000);
  air.finish('phone');
  at(70, 'phone');
  assert.equal(air.pick().breaks, 0, 'телефон сказал «конец» — это новый эфир');
  at(80);
  at(90, 'phone');
  assert.equal(air.pick().breaks, 1);
  air.finish('phone');
  assert.equal(air.pick().finished, false, 'идущий эфир законченным не бывает');
  at(100);
  at(100 + 11 * 60, 'phone');
  assert.equal(air.pick().breaks, 0, 'через десять минут — новый эфир');
  time += 8000;
  assert.equal(air.fresh(), false);
});

test('эфир: друг — не телефон, свой важнее чужого', () => {
  const air = createAir({ now: () => 5000 });
  air.note([{ name: 'friend' }]);
  assert.equal(air.pick({ name: 'phone', friend: 'friend' }), null);
  air.note([{ name: 'friend' }, { name: 'other' }]);
  assert.equal(air.pick({ name: 'phone', friend: 'friend' }).name, 'other');
  air.note([{ name: 'other' }, { name: 'phone' }]);
  assert.equal(air.pick({ name: 'phone', friend: 'friend' }).name, 'phone');
});
