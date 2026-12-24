// Голосование за баллы из панели: от вопроса до победителя, потерянный ответ, чужие правки и старый вход.
const test = require('node:test');
const assert = require('node:assert/strict');
const { createVotes, SCOPE } = require('./twitch-votes');
const { createTwitchLogin } = require('./twitch-login');
const { createFakeTwitch } = require('./twitch-fake');

const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });

async function stand({ tw = createFakeTwitch(), old } = {}) {
  const s = { tw, skew: 0, saved: old || null };
  const now = () => Date.now() + s.skew;
  const files = { read: () => s.saved, write: (_, json) => { s.saved = json; } };
  s.login = createTwitchLogin({ files, log: () => {}, now, fetch: tw.fetch, onChange: () => {}, second: 2 });
  s.login.open();
  if (!old) {
    tw.isApproved = true;
    await s.login.start();
    for (let i = 0; i < 200 && !s.login.channel(); i++) await sleep(5);
  }
  s.votes = createVotes({ login: s.login, fetch: tw.fetch, log: () => {}, now });
  s.view = async (later = 5000) => { s.skew += later; return s.votes.view(); };
  return s;
}
const FORM = { title: ' Кто выиграет спор? ', options: ['Лена', 'Дима', ' '], seconds: 120 };

test('вопрос, приём, победитель; итог виден недолго', async () => {
  const s = await stand();
  assert.deepEqual([(await s.view()).access, (await s.view()).vote], ['ready', null]);
  await s.votes.open(FORM);
  s.tw.votes[0].outcomes[0].channel_points = 620;
  const { vote } = await s.view();
  assert.deepEqual([vote.title, vote.status, vote.endsAt - vote.startedAt, vote.options.map((o) => [o.title, o.points])], ['Кто выиграет спор?', 'ACTIVE', 120000, [['Лена', 620], ['Дима', 0]]]);
  await s.votes.lock({ id: vote.id });
  await s.votes.finish({ id: vote.id, winner: 'o1' });
  assert.deepEqual([s.tw.votes[0].status, s.tw.votes[0].winning_outcome_id], ['RESOLVED', 'o1']);
  assert.equal((await s.view(1000)).vote.winner, 'o1');
  assert.equal((await s.view(9000)).vote, null);
  await assert.rejects(async () => s.votes.cancel({ id: vote.id }), /уже закончилось/);
});

test('начатое не здесь видно, а законченное раньше — нет', async () => {
  const s = await stand();
  await s.votes.open(FORM);
  s.tw.votes[0].status = 'RESOLVED';
  const other = await stand({ tw: s.tw });
  assert.equal((await other.view()).vote, null);
  s.tw.votes[0].status = 'LOCKED';
  assert.equal((await other.view()).vote.status, 'LOCKED');
});

test('ответ потерялся, а дело сделано — это не ошибка', async () => {
  const s = await stand();
  s.tw.isDeaf = true;
  await s.votes.open(FORM);
  const { vote } = await s.view();
  await s.votes.finish({ id: vote.id, winner: 'o0' });
  assert.equal((await s.view(1000)).vote.winner, 'o0');
  assert.equal(s.tw.votes.length, 1);
});

test('победителя успели выбрать на телефоне — показываем того', async () => {
  const s = await stand();
  await s.votes.open(FORM);
  const { vote } = await s.view();
  Object.assign(s.tw.votes[0], { status: 'RESOLVED', winning_outcome_id: 'o1' });
  await s.votes.finish({ id: vote.id, winner: 'o0' });
  assert.equal((await s.view(1000)).vote.winner, 'o1');
});

test('панель перезапустили: кнопка работает с первого нажатия', async () => {
  const s = await stand();
  await s.votes.open(FORM);
  const fresh = createVotes({ login: s.login, fetch: s.tw.fetch, log: () => {} });
  await fresh.finish({ id: 'v1', winner: 'o0' });
  assert.equal(s.tw.votes[0].status, 'RESOLVED');
  s.tw.isDown = true;
  await assert.rejects(createVotes({ login: s.login, fetch: s.tw.fetch, log: () => {} }).cancel({ id: 'v1' }), /не отвечает/);
});

test('два нажатия разом — одно голосование', async () => {
  const s = await stand();
  const [one, two] = await Promise.allSettled([s.votes.open(FORM), s.votes.open({ ...FORM, title: 'Другое?' })]);
  assert.deepEqual([one.status, two.status, s.tw.votes.length], ['fulfilled', 'rejected', 1]);
});

test('отказы и ошибки в форме — понятными словами', async () => {
  const s = await stand();
  const open = (more) => (async () => s.votes.open({ ...FORM, ...more }))();
  await assert.rejects(open({ title: '' }), /Вопрос/);
  await assert.rejects(open({ title: 'я'.repeat(46) }), /45/);
  await assert.rejects(open({ options: ['Да', ''] }), /от 2 до 10/);
  await assert.rejects(open({ options: ['Да', 'да'] }), /отличаться/);
  await assert.rejects(open({ options: ['Да', 'я'.repeat(26)] }), /25/);
  await assert.rejects(open({ seconds: 0 }), /сколько/);
  assert.equal(s.tw.votes.length, 0);
  for (const [refusal, words] of [
    [[400, 'The broadcaster must have Channel Points enabled.'], /выключены/], [[403, 'must be partner or affiliate'], /выключены/],
    [[400, "The outcome's title failed AutoMod checks."], /не пропустил/], [[400, 'что-то новое'], /не принял/], [[500, 'сбой'], /не отвечает/],
  ]) {
    s.tw.voteRefusal = refusal;
    await assert.rejects(open(), words);
  }
});

test('нет сети: говорим об этом, идущее голосование остаётся на экране', async () => {
  const s = await stand();
  await s.votes.open(FORM);
  s.tw.isDown = true;
  const view = await s.view();
  assert.deepEqual([view.vote.status, view.why], ['ACTIVE', 'Twitch не отвечает — попробуйте ещё раз']);
});

test('старый вход знает только награды: просим войти ещё раз, из аккаунта не выбрасываем', async () => {
  const s = await stand({ old: { access: 'a', refresh: 'r', userId: '1', login: 'strimer', until: Date.now() + 1e7 } });
  assert.deepEqual([(await s.view()).access, s.login.can('channel:manage:redemptions'), s.login.can(SCOPE)], ['again', true, false]);
  await assert.rejects(s.votes.open(FORM), /заново/);
  assert.equal(s.tw.log.length, 0);
});

test('вход пропал посреди голосования: просим войти, а не говорим «закончилось»', async () => {
  const s = await stand();
  await s.votes.open(FORM);
  s.login.logout();
  await assert.rejects(s.votes.finish({ id: 'v1', winner: 'o0' }), /заново/);
  assert.equal(s.tw.votes[0].status, 'ACTIVE');
});

test('вошли другим — чужое голосование не показываем', async () => {
  const s = await stand();
  await s.votes.open(FORM);
  s.login.logout();
  assert.deepEqual(await s.view(), { access: 'out', vote: null, why: null });
});
