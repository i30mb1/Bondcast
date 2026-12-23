// Подключение телефона: Bondcast сам выбирает домашний или внешний адрес, панель об этом не спрашивает.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const { bondcastLink } = require('./bondcast-link');

const app = fs.readFileSync(path.join(__dirname, 'public', 'app.js'), 'utf8');
const cut = (from, to) => {
  const start = app.indexOf(from);
  const end = app.indexOf(to, start);
  assert.ok(start >= 0 && end > start, `кусок «${from}» не нашёлся`);
  return app.slice(start, end);
};
const src = [
  cut('const NUM =', '// --- Почему порт закрыт'),
  cut('// --- Куда подключаться', '// Точечно обновляет шаги'),
  cut('const PLAY_URL', 'function inviteFlowBody'),
].join('\n');

const LAN = '192.168.31.133';
const OUT = '203.0.113.7';

function page({ password = 'k7m2pqrs', saved = null, flow = 'bondcast', lan = true, closed = false, scope = 'network' } = {}) {
  const host = (address, kind) => ({
    scope: kind, mobileSrtlaHost: address, qrDataUrl: `qr-${kind}`, obsSrtUrl: `srt://${address}:10080`,
    bondcastUri: bondcastLink({ address, name: 'phone', password, homes: kind === 'internet' && lan ? [LAN] : [], outside: kind === 'lan' ? OUT : null }),
  });
  const ports = [5000, 10080, 4455, 1935, 8080].map((port) => ({ port, proto: 'tcp', label: 'Приём', optional: port === 4455, note: '' }));
  const ctx = vm.createContext({
    localStorage: { getItem: (k) => (k === 'bondcast_net_mode' ? saved : null), setItem() {} },
    activeFlowId: flow, hostsLoaded: true, currentStreamName: 'phone', latestStreams: [], PORTS_TO_CHECK: ports,
    latestHosts: [...(lan ? [host(LAN, 'lan')] : []), host(OUT, 'internet')],
    latestPortResults: ports.map((meta) => ({ meta, data: { reachable: !closed } })),
    recheckingPorts: new Set(), OBS_WEBSOCKET_HOWTO: '', RESTART: '', icon: () => '', escapeHtml: String, isLive: () => false,
    diagnoseClosed: () => ({ scope, hint: 'Открой порт на роутере' }), receiverProblem: () => '', receiverStepHtml: () => '',
    addrRow: (label, value) => `${label}=${value}`, pathHtml: String, obsCameraStepHtml: () => '', renderFlowList() {},
  });
  vm.runInContext(src, ctx);
  return vm.runInContext(flow === 'bondcast' ? 'bondcastFlowBody()' : 'otherAppFlowBody()', ctx).map((i) => i.html).join('\n');
}

test('Bondcast: выбора нет, код один, даже если раньше выбрали «дома»', () => {
  for (const saved of [null, 'lan', 'internet']) {
    const html = page({ saved });
    assert.ok(!html.includes('data-netmode'));
    assert.ok(html.includes('qr-internet') && html.includes('Один код и для дома, и для улицы'));
  }
});

test('порт снаружи закрыт: дома работает, старому приложению код с домашним адресом', () => {
  const html = page({ closed: true });
  assert.ok(html.includes('Дома работает, на улице — ещё нет') && html.includes('Открой порт на роутере'));
  assert.ok(html.includes('qr-lan') && !html.includes('is-error') && !html.includes('data-netmode'));
});

test('поломка на этом компьютере остаётся ошибкой', () => {
  const html = page({ closed: true, scope: 'local' });
  assert.ok(html.includes('is-error') && !html.includes('Дома работает'));
});

test('второго адреса в коде нет: выбор остаётся', () => {
  const html = page({ password: null });
  assert.ok(html.includes('data-netmode') && html.includes('qr-lan') && !html.includes('Один код'));
});

test('домашний адрес неизвестен: ни выбора, ни обещаний про дом', () => {
  const html = page({ lan: false });
  assert.ok(!html.includes('data-netmode') && !html.includes('Один код') && html.includes('qr-internet'));
});

test('другому приложению адрес вписывают руками: выбор остаётся', () => {
  const html = page({ flow: 'other-app' });
  assert.ok(html.includes('data-netmode') && html.includes(`srt://${LAN}:10080`));
});
