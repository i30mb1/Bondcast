const test = require('node:test');
const assert = require('node:assert/strict');
const { isVersionNewer, readUpdateProgress } = require('./update');

test('1.10.0 новее всех установленных копий, а не «меньше 1.9»', () => {
  for (const old of ['1.0.3', '1.6.0', '1.6.1', '1.7.0', '1.8.0', '1.9.0', '1.9.1', '1.9.2', '1.9.3', '1.9.4']) {
    assert.equal(isVersionNewer('1.10.0', old), true, old);
    assert.equal(isVersionNewer(old, '1.10.0'), false, old);
  }
  assert.equal(isVersionNewer('1.10.0', '1.10.0'), false);
  assert.equal(isVersionNewer('1.10.0', 'dev'), false);
});

test('«перезапускаю» от уже стоящей версии ничего не ждёт', () => {
  const report = { status: 'restarting', percent: 100, message: '1.10.0' };
  assert.equal(readUpdateProgress(report, '1.10.0').status, 'idle');
  assert.equal(readUpdateProgress(report, '1.9.4').status, 'restarting'); // прежняя панель ещё жива
});

test('ход установки доходит как есть, пустое — «ничего не идёт»', () => {
  assert.deepEqual(readUpdateProgress({ status: 'downloading', percent: 37 }, '1.9.4'), { status: 'downloading', percent: 37, message: '' });
  assert.deepEqual(readUpdateProgress({ status: 'error', percent: 900, message: 'restart-failed' }, '1.9.4'),
    { status: 'error', percent: 100, message: 'restart-failed' });
  assert.equal(readUpdateProgress(undefined, '1.9.4').status, 'idle');
});
