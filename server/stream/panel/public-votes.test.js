// Голосование в браузере: проценты, время, что уходит на сервер, второе нажатие.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const src = fs.readFileSync(path.join(__dirname, 'public', 'votes.js'), 'utf8').replace(/\r\n/g, '\n');
const plain = (v) => JSON.parse(JSON.stringify(v));

// Без последнего блока: он вешает обработчики на страницу.
function page() {
  const env = { sent: [], fields: { votesTitle: { value: '' }, votesMinutes: { value: '30' } } };
  const ctx = vm.createContext({
    console, performance, memesEl: (id) => env.fields[id], memesAsk: async () => ({ access: 'ready', now: Date.now(), vote: null, why: null }),
    memesSendJson: async (url, body) => { env.sent.push([url, body]); if (env.fail) throw new Error(env.fail); return { ok: true }; },
  });
  vm.runInContext(src.slice(0, src.indexOf('\n{\n')), ctx);
  vm.runInContext('votesDraw = () => {}; votesReset = () => { wasReset = true; }; wasReset = false; answers = []; votesAnswers = () => answers;', ctx);
  env.run = (code) => vm.runInContext(code, ctx);
  return env;
}

test('проценты и время', () => {
  const p = page();
  const percents = (list) => plain(p.run('votesPercents')(list.map((points) => ({ points }))));
  assert.deepEqual([percents([620, 380]), percents([0, 0]), percents([1, 1, 1])], [[62, 38], [0, 0], [33, 33, 33]]);
  assert.deepEqual([84000, 59001, 0, -5000].map(p.run('votesTime')), ['1:24', '1:00', '0:00', '0:00']);
});

test('вопрос уходит на сервер, форма очищается только после ответа', async () => {
  const p = page();
  p.fields.votesTitle.value = ' Кто выиграет? ';
  p.run("answers = ['Лена', 'Дима']");
  p.fail = 'Twitch не отвечает';
  await p.run('votesStart()');
  assert.deepEqual([p.run('wasReset'), p.run('votesError')], [false, 'Twitch не отвечает']);
  p.fail = '';
  await Promise.all([p.run('votesStart()'), p.run('votesStart()')]);
  assert.deepEqual([p.run('wasReset'), p.sent.length], [true, 2]);
  assert.deepEqual(plain(p.sent[1]), ['/api/votes/open', { title: 'Кто выиграет?', options: ['Лена', 'Дима'], seconds: 1800 }]);
});

test('двойной клик по ответу баллы не раздаёт', async () => {
  const p = page();
  p.run("votesPicked = { vote: 'v', option: 'o', at: performance.now() }; votesGive('v', 'o')");
  assert.equal(p.sent.length, 0);
  p.run("votesPicked.at -= 1000; votesGive('v', 'o')");
  assert.deepEqual(plain(p.sent), [['/api/votes/finish', { id: 'v', winner: 'o' }]]);
});

test('пропавший ответ панели не убирает голосование с экрана', async () => {
  const p = page();
  await p.run('votesFetch()');
  p.run("memesAsk = async () => { throw new Error('нет') }");
  await p.run('votesFetch()');
  assert.deepEqual([p.run('votesView.access'), p.run('votesMisses')], ['ready', 1]);
});

test('ошибка нового вопроса не пропадает вместе с прошлым итогом, а чужая перемена её снимает', async () => {
  const p = page();
  p.run("memesOpen = () => true; votesView = { access: 'ready', vote: { id: 'v1', status: 'RESOLVED' } }; votesError = 'поменяйте слова'");
  await p.run('votesPoll()');
  assert.equal(p.run('votesError'), 'поменяйте слова');
  p.run("votesPolledAt = 0; votesView = { access: 'ready', vote: { id: 'v2', status: 'ACTIVE' } }");
  await p.run('votesPoll()');
  assert.equal(p.run('votesError'), '');
});

test('пустой вопрос и одинаковые ответы на сервер не уходят', async () => {
  const p = page();
  p.run("answers = ['Да', 'Нет']");
  await p.run('votesStart()');
  assert.match(p.run('votesError'), /вопрос/);
  p.fields.votesTitle.value = 'Дойду?';
  p.run("answers = ['Да', 'да']");
  await p.run('votesStart()');
  assert.match(p.run('votesError'), /отличаться/);
  p.run("answers = ['Да']");
  await p.run('votesStart()');
  assert.match(p.run('votesError'), /два/);
  assert.equal(p.sent.length, 0);
});
