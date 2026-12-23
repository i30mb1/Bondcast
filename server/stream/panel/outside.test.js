// Дорога с улицы: вывод из проб, внешний адрес, доказательство эфиром и «слушает ли порт этот компьютер».
const test = require('node:test');
const assert = require('node:assert/strict');
const { outsideVerdict } = require('./public/outside-verdict');
const { createOutside, PROOF_MS } = require('./outside');
const { portListening } = require('./host-dial');

const SILENT = { reachable: true, conclusive: false };
const REFUSED = { reachable: false, conclusive: true };
const OPEN = { reachable: true, conclusive: true };
const id = (facts) => outsideVerdict(facts).id;

test('вывод: UDP доказывает только отказ', () => {
  assert.equal(id({}), 'checking');
  assert.equal(id({ udp: SILENT }), 'unknown');
  assert.equal(id({ udp: SILENT, tcp: { error: 'x' } }), 'unknown');
  assert.equal(id({ udp: SILENT, tcp: OPEN }), 'likely');
  assert.equal(id({ udp: SILENT, tcp: REFUSED }), 'unsure');
  assert.equal(id({ udp: REFUSED, tcp: OPEN }), 'tcp-only');
  assert.equal(id({ udp: REFUSED, tcp: REFUSED }), 'closed');
  assert.equal(id({ udp: { error: 'x', code: 'probe-silent' }, tcp: OPEN }), 'no-answer');
  assert.match(outsideVerdict({ udp: { error: 'x', code: 'probe-silent' } }).text, /Проверочный сайт не отвечает/);
  // Приёмник лежит: отказ по TCP — про него, а не про роутер.
  assert.equal(id({ udp: SILENT, tcp: { ...REFUSED, local: { running: false } } }), 'unknown');
});

test('вывод: эфир через сотовую твёрже пробы, но свежий отказ новее эфира', () => {
  const proof = { agoMs: 60000 };
  assert.equal(id({ udp: SILENT, tcp: REFUSED, proof }), 'proved');
  assert.equal(id({ proof }), 'proved');
  assert.equal(id({ udp: { ...REFUSED, agoMs: 1000 }, proof }), 'closed');
  assert.equal(id({ udp: { ...REFUSED, agoMs: 90000 }, proof }), 'proved');
});

function setup({ stored = '203.0.113.7', fresh = stored, rep = {} } = {}) {
  const saved = {};
  const env = { time: 1000, fresh, saved };
  env.outside = createOutside({
    storedIps: [stored].filter(Boolean), lanIp: '192.168.1.5', behindVpn: false,
    isPrivate: (ip) => ip.startsWith('192.168.'),
    publicIp: async () => env.fresh,
    reputation: async (ip) => rep[ip] || null,
    memory: { get: (k) => saved[k], set: (k, v) => { saved[k] = v; } },
    now: () => env.time,
  });
  return env;
}

test('адрес: свежий важнее снятого при запуске, но не выход VPN', async () => {
  assert.equal((await setup().outside.address()).changed, false);
  const moved = await setup({ fresh: '198.51.100.9' }).outside.address();
  assert.deepEqual([moved.address, moved.changed, moved.vpnLater], ['198.51.100.9', true, false]);
  for (const flags of [{ vpnLikely: true }, { hostingLikely: true }]) {
    const vpn = await setup({ fresh: '198.51.100.9', rep: { '198.51.100.9': flags } }).outside.address();
    assert.deepEqual([vpn.address, vpn.changed, vpn.vpnLater], ['203.0.113.7', false, true]);
  }
  // Свой сервер в дата-центре переехал на другой адрес — это не VPN.
  const vps = await setup({ fresh: '198.51.100.9', rep: { '198.51.100.9': { hostingLikely: true }, '203.0.113.7': { hostingLikely: true } } }).outside.address();
  assert.equal(vps.changed, true);
  // Интернета нет: остаёмся на том, что знали; снят был домашний — берём свежий.
  assert.equal((await setup({ fresh: null }).outside.address()).address, '203.0.113.7');
  assert.equal((await setup({ stored: '192.168.1.5', fresh: '198.51.100.9' }).outside.address()).address, '198.51.100.9');
});

test('доказательство живёт, пока адрес прежний, и не вечно; самого адреса на диске нет', async () => {
  const env = setup();
  assert.equal((await env.outside.facts()).proof, null);
  await env.outside.noteProof();
  env.time += 5000;
  assert.deepEqual((await env.outside.facts()).proof, { agoMs: 5000 });
  assert.ok(!JSON.stringify(env.saved).includes('203.0.113'));
  env.fresh = '198.51.100.9';
  assert.equal((await env.outside.facts()).proof, null);
  env.fresh = '203.0.113.7';
  env.time += PROOF_MS;
  assert.equal((await env.outside.facts()).proof, null);
});

test('телефон знает новый адрес, когда открыли код или пришёл эфир с улицы', async () => {
  const env = setup();
  assert.equal((await env.outside.facts()).phoneKnows, true, 'сравнивать ещё не с чем');
  env.outside.notePhoneKnows('203.0.113.7');
  env.fresh = '198.51.100.9';
  assert.equal((await env.outside.facts()).phoneKnows, false);
  await env.outside.noteProof();
  assert.equal((await env.outside.facts()).phoneKnows, true);
});

test('порт слушает: при VPN первым — адрес сетевой карты', async () => {
  const ask = (answers, bindIp = '0.0.0.0', insideContainer = true) => {
    const asked = [];
    return portListening(5000, { bindIp, insideContainer, dial: async (host) => { asked.push(host); return answers[host]; } }).then((value) => ({ value, asked }));
  };
  const D = 'host.docker.internal';
  // Тот самый ложный диагноз: на карте слушает, а host.docker.internal отказывает.
  assert.deepEqual(await ask({ '192.168.1.5': true, [D]: false }, '192.168.1.5'), { value: true, asked: ['192.168.1.5'] });
  assert.equal((await ask({ '192.168.1.5': false, [D]: true }, '192.168.1.5')).value, true); // OBS слушает не там
  assert.equal((await ask({ '192.168.1.5': false, [D]: false }, '192.168.1.5')).value, false);
  assert.equal((await ask({ '192.168.1.5': null, [D]: false }, '192.168.1.5')).value, null, 'карта молчит — не знаем');
  assert.deepEqual(await ask({ [D]: false }), { value: false, asked: [D] });
  assert.equal((await ask({ [D]: 'no-host' })).value, null);
  assert.equal((await ask({ [D]: 'no-host', '127.0.0.1': true }, '0.0.0.0', false)).value, true);
});
