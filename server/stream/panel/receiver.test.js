// Приёмник данных обязателен для эфира: что увидит человек, когда он не работает.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const { createReceiver } = require('./receiver');

const RUNNING = { container: 'bondcast-telemetry', found: true, running: true, state: 'running', published: true, error: '' };

test('работает, лежит, молчит', async () => {
  let time = 1000;
  let local = RUNNING;
  let alive = true;
  const receiver = createReceiver({ containerState: async () => local, answers: async () => alive, now: () => time });
  assert.deepEqual(await receiver.state(), { ok: true });

  local = { ...RUNNING, running: false, state: 'exited' };
  assert.deepEqual(await receiver.state(), { ok: false, local });
  local = { container: 'bondcast-telemetry', found: false, running: false, published: false };
  assert.equal((await receiver.state()).ok, false);

  // Только что запустили: ответа ещё нет, пугать рано.
  local = RUNNING;
  alive = false;
  assert.equal((await receiver.state()).ok, null);
  time += 16000;
  assert.equal((await receiver.state()).ok, false);
  alive = true;
  assert.deepEqual(await receiver.state(), { ok: true });
});

// Страница: настоящий diagnoseClosed() из app.js, остальное — заглушки разметки.
function page() {
  const read = (name) => fs.readFileSync(path.join(__dirname, 'public', name), 'utf8');
  const app = read('app.js');
  const cut = (from, to) => app.slice(app.indexOf(from), app.indexOf(to, app.indexOf(from)));
  const context = vm.createContext({
    escapeHtml: String,
    RESTART: 'запусти ярлык заново',
    errorStepHtml: (title, meta, extra) => `${title}|${meta}|${extra}`,
    setInterval: () => {},
    fetch: async () => { throw new Error('сети нет'); },
  });
  vm.runInContext(cut('function detailsHtml', '// Кнопка прямо в веб-морду'), context);
  vm.runInContext(cut('function diagnoseClosed', '// Кнопка из диагноза'), context);
  vm.runInContext(read('receiver.js'), context);
  return context;
}

test('панель говорит, что приёмник лежит, и даёт кнопку', () => {
  const p = page();
  const show = (receiver) => { p.setReceiver(receiver); return p.receiverStepHtml(); };
  assert.equal(p.receiverStepHtml(), '', 'ещё не спросили');
  assert.equal(show({ ok: true }), '');
  assert.equal(show({ ok: null, local: RUNNING }), '');
  assert.equal(p.receiverProblem(), '');

  const stopped = show({ ok: false, local: { ...RUNNING, running: false, state: 'exited' } });
  assert.match(stopped, /эфир/);
  assert.match(stopped, /data-op="start"/);
  assert.equal(p.receiverProblem(), 'приёмник не работает');

  assert.match(show({ ok: false, local: { container: 'bondcast-telemetry', found: false, running: false } }), /data-op="recreate"/);

  // Порт занят: сначала освободить, потом кнопка — ярлык для этого запускать не нужно.
  const busy = show({ ok: false, local: { ...RUNNING, running: false, state: 'created', error: 'Bind for 0.0.0.0:5000 failed: port is already allocated' } });
  assert.match(busy, /Порт 5000 занят другой программой/);
  assert.match(busy, /data-op="start"/);

  // Запущен, но молчит: причина на этом компьютере, а не в роутере.
  assert.match(show({ ok: false, local: RUNNING }), /никто не слушает — запусти ярлык/);
});
