// Запрос к OBS: предел ожидания, закрытие посреди запроса и правка, которую нельзя оборвать простым вопросом.
const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('events');
const { createObsCall } = require('./obs-call');

function stand() {
  const obs = new EventEmitter();
  const s = { obs, drops: 0, answers: {} };
  obs.call = (type) => (type in s.answers ? Promise.resolve(s.answers[type]) : new Promise(() => {}));
  s.call = createObsCall({ obs, link: { ensure: async () => obs, drop: () => { s.drops += 1; obs.emit('ConnectionClosed'); } }, usualMs: 30 });
  return s;
}

test('ответил — отдаём и за собой убираем', async () => {
  const s = stand();
  s.answers.GetVersion = { ok: 1 };
  assert.deepEqual(await s.call('GetVersion'), { ok: 1 });
  assert.equal(s.obs.listenerCount('ConnectionClosed'), 0);
});

test('завис — не ждём вечно и подключаемся заново', async () => {
  const s = stand();
  await assert.rejects(s.call('X'), (e) => e.noAnswer && !e.closed && /не ответил/.test(e.message));
  assert.equal(s.drops, 1);
});

test('OBS закрыли посреди запроса — узнаём сразу, а не через двадцать секунд', async () => {
  const s = stand();
  const from = Date.now();
  const waiting = s.call('CreateInput', {}, 20000);
  setTimeout(() => s.obs.emit('ConnectionClosed'), 10);
  await assert.rejects(waiting, (e) => e.noAnswer && e.closed);
  assert.ok(Date.now() - from < 1000 && s.drops === 0);
});

test('пока идёт правка, простой вопрос связь не рвёт', async () => {
  const s = stand();
  const change = s.call('SetProfile', {}, 200).then(() => 'ok', (e) => e);
  await assert.rejects(s.call('GetStreamStatus'), /не ответил/);
  assert.equal(s.drops, 0);
  assert.match((await change).message, /не ответил/);
  assert.equal(s.drops, 1, 'правка своё отждала — теперь можно');
});
