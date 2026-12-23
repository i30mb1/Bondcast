// launch-obs.ps1 на выдуманной папке OBS: что меняет в настройках связи и когда не трогает вовсе.
// Вместо OBS — ping под именем obs64.exe, вместо панели — свой сервер.
const test = require('node:test');
const assert = require('node:assert/strict');
const { spawn } = require('child_process');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');

const SCRIPT = path.join(__dirname, '..', 'launch-obs.ps1');
const PING = 'C:\\Windows\\System32\\PING.EXE';
const skip = process.platform !== 'win32' && 'скрипт для Windows';
const opts = { skip, timeout: 60000 };
const KEY = 'ab'.repeat(32);

async function stand(t, { wanted = true, config, ini, key = KEY } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'launch-obs-'));
  const bin = path.join(dir, 'app', 'bin', '64bit');
  fs.mkdirSync(bin, { recursive: true });
  const exe = path.join(bin, 'obs64.exe');
  fs.copyFileSync(PING, exe);
  const cfg = path.join(dir, 'cfg');
  const json = path.join(cfg, 'plugin_config', 'obs-websocket', 'config.json');
  fs.mkdirSync(cfg);
  if (config !== undefined) {
    fs.mkdirSync(path.dirname(json), { recursive: true });
    fs.writeFileSync(json, typeof config === 'string' ? config : JSON.stringify(config));
  }
  if (ini) fs.writeFileSync(path.join(cfg, 'global.ini'), ini);
  const keyFile = path.join(dir, 'obs-link.key');
  if (key) fs.writeFileSync(keyFile, key);
  const said = [];
  const panel = http.createServer((req, res) => {
    let body = '';
    req.on('data', (d) => { body += d; }).on('end', () => {
      said.push({ ...JSON.parse(body), key: req.headers['x-bondcast-key'], origin: req.headers.origin });
      res.writeHead(wanted ? 200 : 409, { 'content-type': 'application/json' });
      res.end('{}');
    });
  });
  await new Promise((r) => { panel.listen(0, '127.0.0.1', r); });
  const kids = [];
  t.after(async () => {
    panel.close();
    kids.forEach((k) => k.kill());
    // «OBS» ещё секунду держит свою папку.
    for (let i = 0; i < 20; i += 1) {
      try { fs.rmSync(dir, { recursive: true, force: true }); return; } catch (e) { await new Promise((r) => { setTimeout(r, 300); }); }
    }
  });
  const q = (s) => `'${s.replace(/'/g, "''")}'`;
  const run = ({ url = '', wait = 10, extra = true } = {}) => new Promise((resolve) => {
    const params = extra ? `-ObsExe ${q(exe)} -ConfigDir ${q(cfg)} -KeyFile ${q(keyFile)} -PanelUrl 'http://127.0.0.1:${panel.address().port}' -ObsArgs '-n','2','127.0.0.1' -WaitSec ${wait}` : '';
    const ps = spawn('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', `& ${q(SCRIPT)} ${url && q(url)} ${params}; exit $LASTEXITCODE`], { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
    let out = '';
    ps.stdout.on('data', (d) => { out += d; });
    ps.stderr.on('data', (d) => { out += d; });
    ps.on('close', (code) => resolve({ code, out }));
  });
  return {
    dir, exe, said, run, json,
    read: () => JSON.parse(fs.readFileSync(json, 'utf8')),
    ini: () => fs.readFileSync(path.join(cfg, 'global.ini'), 'utf8'),
    openObs: (sec) => { const k = spawn(exe, ['-n', String(sec + 1), '127.0.0.1'], { windowsHide: true }); kids.push(k); return k; },
  };
}
const steps = (s) => s.said.map((x) => x.step);
const OFF = { alerts_enabled: false, auth_required: true, first_load: false, server_enabled: false, server_password: 'своёСлово"1', server_port: 4455, extra: { a: [1] } };

test('OBS закрыт, связь выключена: включает, пароль человека оставляет, прочее не трогает', opts, async (t) => {
  const s = await stand(t, { config: OFF });
  const { code, out } = await s.run();
  assert.equal(code, 0, out);
  assert.equal(out.trim(), '', 'пароль и вообще ничего не печатает');
  assert.deepEqual(s.read(), { ...OFF, server_enabled: true });
  assert.deepEqual(steps(s), ['begin', 'link']);
  assert.deepEqual({ ...s.said[1] }, { step: 'link', port: 4455, password: 'своёСлово"1', running: false, key: KEY, origin: undefined });
  assert.deepEqual(JSON.parse(fs.readFileSync(`${s.json}.before-bondcast`, 'utf8')), OFF);
  assert.notEqual(fs.readFileSync(s.json)[0], 0xef);
});

test('OBS ещё не открывали: файл создаётся со случайным паролем', opts, async (t) => {
  const a = await stand(t);
  const b = await stand(t);
  await Promise.all([a.run(), b.run()]);
  const c = a.read();
  assert.deepEqual({ ...c, server_password: '' }, { server_enabled: true, auth_required: true, first_load: false, server_port: 4455, server_password: '' });
  assert.match(c.server_password, /^[A-Za-z0-9]{20}$/);
  assert.notEqual(c.server_password, b.read().server_password);
  assert.equal(a.said[1].password, c.server_password);
});

test('связь была выключена и без пароля — включаем уже с паролем: порт видно всей сети', opts, async (t) => {
  const s = await stand(t, { config: { ...OFF, auth_required: false, server_password: '' } });
  await s.run();
  assert.equal(s.read().auth_required, true);
  assert.match(s.read().server_password, /^[A-Za-z0-9]{20}$/);
});

test('связь уже работает без пароля — файл не меняется', opts, async (t) => {
  const s = await stand(t, { config: { ...OFF, server_enabled: true, auth_required: false } });
  const before = fs.readFileSync(s.json);
  await s.run();
  assert.deepEqual(fs.readFileSync(s.json), before);
  assert.equal(s.said[1].password, '');
});

test('OBS открыт и связь включена: только передаёт пароль', opts, async (t) => {
  const s = await stand(t, { config: { ...OFF, server_enabled: true, server_port: 4466 } });
  s.openObs(20);
  const before = fs.readFileSync(s.json);
  const { code } = await s.run();
  assert.equal(code, 0);
  assert.deepEqual(fs.readFileSync(s.json), before);
  assert.deepEqual(steps(s), ['begin', 'link']);
  assert.equal(s.said[1].running, true);
  assert.equal(s.said[1].port, 4466);
});

test('OBS открыт, связь выключена: просит закрыть, файл трогает только после', opts, async (t) => {
  const s = await stand(t, { config: OFF });
  const obs = s.openObs(60);
  const done = s.run({ wait: 30 });
  while (!steps(s).includes('close')) await new Promise((r) => { setTimeout(r, 100); });
  await new Promise((r) => { setTimeout(r, 1500); });
  assert.deepEqual(s.read(), OFF, 'пока OBS открыт, файл прежний');
  obs.kill();
  await done;
  assert.deepEqual(steps(s), ['begin', 'close', 'link']);
  assert.equal(s.read().server_enabled, true);
});

test('OBS так и не закрыли: файл цел', opts, async (t) => {
  const s = await stand(t, { config: OFF });
  s.openObs(30);
  await s.run({ wait: 2 });
  assert.deepEqual(steps(s), ['begin', 'close', 'close_timeout']);
  assert.deepEqual(s.read(), OFF);
});

test('кнопку не нажимали (чужой сайт открыл ссылку) — настройки не меняются, OBS запускается', opts, async (t) => {
  const s = await stand(t, { config: OFF, wanted: false });
  const { code } = await s.run();
  assert.equal(code, 0);
  assert.deepEqual(s.read(), OFF);
  assert.deepEqual(steps(s), ['begin']);
});

test('ключа панели нет — панели ничего не шлём и OBS не настраиваем', opts, async (t) => {
  const s = await stand(t, { config: OFF, key: null });
  await s.run();
  assert.deepEqual(s.said, []);
  assert.deepEqual(s.read(), OFF);
});

test('испорченный файл настроек не перезаписываем', opts, async (t) => {
  const s = await stand(t, { config: '{"server_enabled": tru' });
  await s.run();
  assert.deepEqual(steps(s), ['begin', 'bad_config']);
  assert.equal(fs.readFileSync(s.json, 'utf8'), '{"server_enabled": tru');
});

test('OBS постарше держит связь в global.ini', opts, async (t) => {
  const s = await stand(t, { ini: '\uFEFF[General]\r\nName=Имя=x\r\n\r\n[OBSWebSocket]\r\nFirstLoad=false\r\nServerEnabled=false\r\nServerPort=4455\r\nAuthRequired=true\r\nServerPassword=ab=c\r\nAlertsEnabled=false\r\n\r\n[Basic]\r\nServerEnabled=false\r\n' });
  await s.run();
  const text = s.ini();
  assert.equal(s.said[1].password, 'ab=c');
  assert.ok(text.startsWith('\uFEFF[General]\r\nName=Имя=x\r\n'));
  const [, part] = /\[OBSWebSocket\]\r\n([^[]*)/.exec(text);
  assert.deepEqual(part.trim().split('\r\n').sort(), ['AlertsEnabled=false', 'AuthRequired=true', 'FirstLoad=false', 'ServerEnabled=true', 'ServerPassword=ab=c', 'ServerPort=4455']);
  assert.ok(text.includes('[Basic]\r\nServerEnabled=false'));
  assert.ok(!fs.existsSync(s.json));
});

test('вместе со ссылкой параметры проверки не принимаются', opts, async (t) => {
  const s = await stand(t, { config: OFF });
  const { code } = await s.run({ url: 'bondcast-obs://connect' });
  assert.equal(code, 1);
  assert.deepEqual(s.said, []);
  assert.deepEqual(s.read(), OFF);
});
