const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const { bondcastLink } = require('./bondcast-link');

const base = { address: '203.0.113.7', name: 'phone', password: 'k7m2pqrs' };

test('код через интернет несёт внешний адрес и домашний', () => {
  assert.equal(
    bondcastLink({ ...base, homes: ['192.168.31.133', '10.0.0.5'] }),
    'bondcast://config?host=203.0.113.7&srtlaHost=203.0.113.7&srtlaPort=5000&port=10080&name=phone&bonding=1&telemetry=k7m2pqrs&home=192.168.31.133,10.0.0.5',
  );
});

test('домашнего адреса нет — код прежний, байт в байт', () => {
  const before = 'bondcast://config?host=203.0.113.7&srtlaHost=203.0.113.7&srtlaPort=5000&port=10080&name=phone&bonding=1&telemetry=k7m2pqrs';
  assert.equal(bondcastLink(base), before);
  assert.equal(bondcastLink({ ...base, homes: ['203.0.113.7', '8.8.8.8', 'мусор'] }), before);
});

test('домашний код несёт и внешний адрес, старому приложению он не мешает', () => {
  const before = 'bondcast://config?host=192.168.31.133&srtlaHost=192.168.31.133&srtlaPort=5000&port=10080&name=phone&bonding=1&telemetry=k7m2pqrs';
  const home = { ...base, address: '192.168.31.133' };
  assert.equal(bondcastLink({ ...home, outside: '203.0.113.7' }), `${before}&outside=203.0.113.7`);
  assert.equal(bondcastLink(home), before);
  assert.ok(!bondcastLink({ ...home, password: null, outside: '203.0.113.7' }).includes('outside='));
});

test('без пароля домашний адрес не даём: телефону нечем его проверить', () => {
  const link = bondcastLink({ ...base, password: null, homes: ['192.168.31.133'] });
  assert.ok(!link.includes('home=') && !link.includes('telemetry='));
});

test('все модули панели попадают в образ', () => {
  const dockerfile = fs.readFileSync(path.join(__dirname, 'Dockerfile'), 'utf8');
  const own = [...fs.readFileSync(path.join(__dirname, 'server.js'), 'utf8').matchAll(/require\('\.\/([\w-]+)'\)/g)].map((m) => m[1]);
  for (const name of own) assert.ok(dockerfile.includes(`${name}.js`), `${name}.js нет в Dockerfile`);
});
