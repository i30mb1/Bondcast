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
const outside = ['outside-verdict.js', 'outside.js'].map((name) => fs.readFileSync(path.join(__dirname, 'public', name), 'utf8'));
const src = [
  ...outside,
  cut('const NUM =', '// --- Почему порт закрыт'),
  cut('// --- Куда подключаться', '// Точечно обновляет шаги'),
  cut('const PLAY_URL', 'function inviteFlowBody'),
].join('\n');

const LAN = '192.168.31.133';
const OUT = '203.0.113.7';

function page({ password = 'k7m2pqrs', saved = null, flow = 'bondcast', lan = true, closed = false, scope = 'network', probe = {}, facts = null, seen = false, live = false } = {}) {
  const host = (address, kind) => ({
    scope: kind, mobileSrtlaHost: address, qrDataUrl: `qr-${kind}`, obsSrtUrl: `srt://${address}:10080`,
    bondcastUri: bondcastLink({ address, name: 'phone', password, homes: kind === 'internet' && lan ? [LAN] : [], outside: kind === 'lan' ? OUT : null }),
  });
  const ports = [5000, 10080, 4455, 1935, 8080].map((port) => ({ port, proto: port === 5000 || port === 10080 ? 'udp' : 'tcp', label: 'Приём', optional: port === 4455, note: '' }));
  ports.push({ port: 5000, proto: 'tcp', label: 'Данные' });
  const ctx = vm.createContext({
    localStorage: { getItem: (k) => (k === 'bondcast_net_mode' ? saved : null), setItem() {} },
    activeFlowId: flow, hostsLoaded: true, currentStreamName: 'phone', latestStreams: [], PORTS_TO_CHECK: ports,
    latestHosts: [...(lan ? [host(LAN, 'lan')] : []), host(OUT, 'internet')],
    latestPortResults: ports.map((meta) => ({ meta, data: { reachable: !closed, conclusive: true, ...probe[`${meta.port}/${meta.proto}`] } })),
    recheckingPorts: new Set(), OBS_WEBSOCKET_HOWTO: '', RESTART: '', icon: () => '', escapeHtml: String, isLive: () => live,
    setInterval() {}, detailsHtml: (title) => `[${title}]`, forwardingHowtoHtml: () => '',
    diagnoseClosed: () => ({ scope, hint: 'Открой порт на роутере' }), receiverProblem: () => '', receiverStepHtml: () => '',
    addrRow: (label, value) => `${label}=${value}`, pathHtml: String, obsCameraStepHtml: () => '', renderFlowList() {},
  });
  vm.runInContext(src, ctx);
  if (facts) ctx.setOutsideFacts(facts);
  if (seen) vm.runInContext("seenLive.add('phone')", ctx);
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

// --- Честный порт ---

const SILENT = { reachable: true, conclusive: false }; // UDP: отказа нет, ответа тоже
const REFUSED = { reachable: false, conclusive: true, verdict: 'refused' };
const TCP_SHUT = { reachable: false, conclusive: true, verdict: 'timeout' };
const port5000 = (udp, tcp, more = {}) => page({ probe: { '5000/udp': udp, '5000/tcp': tcp }, ...more });

test('молчание по UDP не даёт галочки', () => {
  const html = port5000(SILENT, { error: 'x', code: 'probe-silent' });
  assert.ok(html.includes('С улицы — ещё не проверено') && html.includes('Выйди в эфир без Wi-Fi'));
  assert.ok(!html.includes('порт 5000 открыт'));
  // У других приложений правило то же.
  const other = page({ flow: 'other-app', saved: 'internet', probe: { '10080/udp': SILENT } });
  assert.ok(other.includes('С улицы — ещё не проверено') && !other.includes('порт 10080 открыт'));
});

test('TCP рядом с UDP: вероятно, не уверен, поставь оба', () => {
  assert.ok(port5000(SILENT, {}).includes('С улицы, скорее всего, работает'));
  assert.ok(port5000(SILENT, TCP_SHUT).includes('Дома работает, на улице — не уверен'));
  const both = port5000(REFUSED, {});
  assert.ok(both.includes('Поставь в правиле роутера «TCP и UDP»') && !both.includes('Дома работает, на улице — ещё нет'));
});

test('проверочный сайт молчит — так и сказано', () => {
  const html = port5000({ error: 'нет ответа', code: 'probe-silent' }, { error: 'нет ответа', code: 'probe-silent' });
  assert.ok(html.includes('Проверочный сайт не отвечает. С портом это не связано'));
});

test('эфир через сотовую — твёрдое доказательство', () => {
  const html = port5000(SILENT, TCP_SHUT, { facts: { proof: { agoMs: 2 * 86400000 } } });
  assert.ok(html.includes('С улицы работает · проверено эфиром 2 дн. назад'));
});

test('VPN, мобильный интернет и новый адрес видны, пока проба молчит', () => {
  const quiet = [{ error: 'x', code: 'probe-silent' }, { error: 'x', code: 'probe-silent' }];
  assert.ok(port5000(...quiet, { facts: { vpn: true, vpnLater: true } }).includes('Включён VPN'));
  assert.ok(port5000(...quiet, { facts: { mobile: true } }).includes('Компьютер на мобильном интернете'));
  assert.ok(port5000(...quiet, { facts: { changed: true, phoneKnows: false } }).includes('Адрес дома сменился'));
  assert.ok(!port5000(...quiet, { facts: { changed: true, phoneKnows: true } }).includes('Адрес дома сменился'));
  assert.ok(!port5000(...quiet, { facts: { vpn: true, behindVpn: true } }).includes('Включён VPN'), 'приём уже идёт мимо VPN');
});

test('сервис на компьютере лежит — роутер ни при чём, даже если UDP промолчал', () => {
  const html = port5000(SILENT, {}, { scope: 'local' });
  assert.ok(html.includes('is-error') && !html.includes('скорее всего'));
});

test('обрыв после эфира шагов установки не раскрывает', () => {
  assert.ok(page().includes('Установи Bondcast'));
  const html = page({ seen: true });
  assert.ok(html.includes('Телефон уже подключался') && html.includes('data-toggle-setup') && !html.includes('Установи Bondcast'));
  assert.ok(page({ live: true }).includes('Телефон подключён'));
});

test('кнопка названа так же, как в приложении', () => {
  const html = page();
  assert.ok(html.includes('«В эфир»') && html.includes('«Сканировать QR»') && !html.includes('«Стримить»'));
});
