// Мемы за баллы: имена, привязка к наградам, загрузка, список для телефона и путь файла через контейнер telemetry.
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const express = require('express');
const { createMemes, mountMemes, sha256 } = require('./memes');
const { fileKind, packFrames, squeeze } = require('./memes-convert');
const { findReward } = require('./memes-match');
const { createMemesUpload, mountMemesUpload, cleanName } = require('./memes-upload');
const { mountMemesRemote, panelKey } = require('./memes-remote');
const { ownPageOnly } = require('./own-page');
const telemetry = require('../telemetry/memes');

const PASSWORD = 'k7m2pqrs';
const logger = { log() {} };
const reward = (id, title, more) => ({ id, title, cost: 100, enabled: true, ...more });
const mp3 = (text = 'a') => Buffer.concat([Buffer.from('ID3'), Buffer.from(text)]);
const gif = (text = 'a') => Buffer.from(`GIF89a${text}`);
const mp4 = (text = 'a') => Buffer.concat([Buffer.from([0, 0, 0, 24]), Buffer.from(`ftypisom${text}`)]);
const wait = async (done) => { for (let i = 0; i < 200 && !done(); i++) await new Promise((r) => { setTimeout(r, 5); }); assert.ok(done()); };

// Вместо ffmpeg: по содержимому видно, что «получилось».
async function fakeConvert(file, kind) {
  const text = fs.readFileSync(file, 'latin1');
  if (text.includes('broken')) throw Object.assign(new Error('x'), { said: 'Файл не читается' });
  const sound = { data: Buffer.from(`wav ${text}`), ms: 2300 };
  if (kind === 'mp3') return { sound, frames: null, cut: false };
  if (text.includes('only-sound')) return { sound, frames: null, cut: false };
  return { sound: kind === 'mp4' ? sound : null, frames: { data: Buffer.from(`pack ${text}`), ms: kind === 'gif' ? 700 : 4000 }, cut: false };
}

const open = (dir, more) => { const memes = createMemes({ dir, convert: fakeConvert, logger, ...more }); memes.open(); return memes; };
const settled = (memes) => wait(() => !memes.view().busy);

async function stand(t, { rewards = [reward('r1', 'Вжух'), reward('r2', 'Бум')], maxFile, ...more } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'memes-'));
  const memes = open(dir, more);
  const app = express();
  app.use(express.json());
  mountMemesRemote(app, { memes, getPassword: async () => PASSWORD });
  app.use('/api', ownPageOnly);
  mountMemes(app, memes);
  mountMemesUpload(app, createMemesUpload({ memes, logger, maxFile }));
  const web = await new Promise((resolve) => { const w = http.createServer(app).listen(0, '127.0.0.1', () => resolve(w)); });
  t.after(() => { web.closeAllConnections(); web.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  const url = `http://127.0.0.1:${web.address().port}/api/memes`;
  if (rewards) memes.forPhone({ rewards, have: 0 });
  const s = {
    dir, memes, url,
    send: async (name, body, query = {}) => {
      const res = await fetch(`${url}/files?${new URLSearchParams({ name, ...query })}`, { method: 'POST', headers: { 'content-type': 'application/octet-stream' }, body });
      return { status: res.status, ...(await res.json()) };
    },
    post: async (what, body) => { const res = await fetch(`${url}/${what}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) }); return { status: res.status, data: await res.json() }; },
    // Кто при какой награде: { r1: ['Вжух.mp3'], loose: [[…]] }
    who: () => {
      const v = memes.view();
      return { ...Object.fromEntries(v.rewards.filter((r) => r.meme).map((r) => [r.id, r.meme.files.map((f) => f.name + (f.check ? '?' : ''))])), loose: v.loose.map((g) => g.files.map((f) => f.name)) };
    },
    disk: (name) => fs.readdirSync(path.join(dir, name)).length,
  };
  return s;
}

test('вид файла — по содержимому', () => {
  const kinds = {
    mp3: [mp3(), Buffer.from([0xff, 0xfb, 0x90, 0])], gif: [gif()], jpg: [Buffer.from([0xff, 0xd8, 0xff, 0xe0])], png: [Buffer.from('\x89PNG\r\n\x1a\n', 'latin1')], ogg: [Buffer.from('OggS')],
    wav: [Buffer.from('RIFF0000WAVEfmt ')], webp: [Buffer.from('RIFF0000WEBPVP8 ')], m4a: [Buffer.from('0000ftypM4A ')], mov: [Buffer.from('0000ftypqt  '), Buffer.from('0000moov')], mp4: [mp4()],
    webm: [Buffer.concat([Buffer.from([0x1a, 0x45, 0xdf, 0xa3]), Buffer.from('....webm')])],
  };
  for (const [kind, heads] of Object.entries(kinds)) for (const head of heads) assert.equal(fileKind(head), kind);
  const moving = Buffer.from('RIFF0000WEBPVP8X0000\x02');
  for (const bad of ['', '<svg xmlns=', '#EXTM3U\nhttp://x', 'ffconcat version 1.0', '0000ftypheic', '\x1a\x45\xdf\xa3....matroska', moving]) assert.equal(fileKind(Buffer.from(bad, 'latin1')), null, String(bad));
});

test('имя файла находит свою награду', () => {
  const rewards = ['Вжух!', '🔥 Ёлки-палки 🔥', '100 отжиманий', '2. Танец', 'Смех злодея'].map((title, i) => reward(`r${i}`, title));
  const find = (name) => { const f = findReward(name, rewards); return f.reward && f.reward + (f.exact ? '' : '?'); };
  assert.equal(find('вжух.mp3'), 'r0');
  assert.equal(find('01 - ВЖУХ.gif'), 'r0');
  assert.equal(find('елки_палки.mp4'), 'r1');
  assert.equal(find('Ёлки-палки.mp3'.normalize('NFD')), 'r1');
  assert.equal(find('танец.webm'), 'r3');
  assert.equal(find('100 отжиманий.mp3'), 'r2');
  assert.equal(find('смех злодея финал 2.mp3'), 'r4?');
  assert.equal(find('смех злодей.mp3'), 'r4?');
  for (const name of ['вжухнуть.mp3', 'ух.mp3', '01.mp3', '🔥.gif']) assert.equal(find(name), null, name);
  // Точно подходят две — решает человек.
  assert.deepEqual(findReward('Бум.mp3', [reward('a', 'Бум 💥'), reward('b', 'бум')]), { reward: null, exact: false, several: true });
});

test('соседние одинаковые кадры — один шаг, повтор — тот же кадр', () => {
  const [a, b] = [Buffer.from('aa'), Buffer.from('bbb')];
  const { frames, steps } = squeeze([a, a, b, a], [0, 50, 100, 150], 220);
  assert.deepEqual(steps, [{ end: 100, frame: 0 }, { end: 150, frame: 1 }, { end: 220, frame: 0 }]);
  const pack = packFrames({ width: 640, height: 360, steps, frames });
  // Те же байты обязан читать телефон (feature/memes).
  assert.equal(pack.toString('hex'), ['42434650', '01', '00', '0280', '0168', '00000003', '00000002',
    '0000006400000000', '0000009600000001', '000000dc00000000', '0000003a00000002', '0000003c00000003', '6161', '626262'].join(''));
});

test('звук и гифка с одним именем — один мем', async (t) => {
  const s = await stand(t);
  assert.equal((await s.send('Вжух.mp3', mp3())).status, 200);
  await s.send('вжух.gif', gif());
  await settled(s.memes);
  assert.deepEqual(s.who(), { r1: ['Вжух.mp3', 'вжух.gif'], loose: [] });
  const { memes, version } = s.memes.forPhone({ rewards: null, have: 0 });
  assert.deepEqual(memes, [{
    reward: 'r1', title: 'Вжух', durationMs: 2300, gainDb: 0,
    sound: { sha256: sha256(`wav ${mp3()}`), size: 8 }, frames: { sha256: sha256(`pack ${gif()}`), size: 12 },
  }]);
  assert.equal(version, sha256(JSON.stringify(memes)));
});

test('сколько длится мем', async (t) => {
  const s = await stand(t, { rewards: [reward('r1', 'Гифка'), reward('r2', 'Видео'), reward('r3', 'Немое')] });
  await s.send('Гифка.gif', gif());
  await s.send('Видео.mp4', mp4());
  await s.send('Видео.mp3', mp3('separate'));
  await settled(s.memes);
  const { memes } = s.memes.forPhone({ rewards: null, have: 0 });
  assert.deepEqual(memes.map((m) => m.durationMs), [3500, 2300]); // пять целых кругов по 0,7 с; длина звука
  assert.equal(memes[1].sound.sha256, sha256(`wav ${mp3('separate')}`)); // отдельный звук важнее звука видео
});

test('файлы раньше наград: привяжутся, когда телефон их пришлёт', async (t) => {
  const s = await stand(t, { rewards: null });
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  assert.match(s.memes.view().status.text, /^Откройте Bondcast на телефоне и войдите в Twitch/);
  assert.deepEqual(s.memes.forPhone({ rewards: null, have: 0 }).memes, []);
  assert.equal(s.memes.forPhone({ rewards: [reward('r1', 'Вжух')], have: 0 }).memes.length, 1);
  // Неизвестный список прежний не трогает, переименованная награда файл не теряет.
  s.memes.forPhone({ rewards: null, have: 0 });
  s.memes.forPhone({ rewards: [reward('r1', 'Свист')], have: 0 });
  assert.deepEqual(s.who(), { r1: ['Вжух.mp3'], loose: [] });
});

test('похожее имя — с пометкой, точное его вытесняет', async (t) => {
  const s = await stand(t);
  await s.send('вжух финал.mp3', mp3('1'));
  assert.deepEqual(s.who(), { r1: ['вжух финал.mp3?'], loose: [] });
  await s.send('вжух.mp3', mp3('2'));
  assert.deepEqual(s.who(), { r1: ['вжух.mp3'], loose: [['вжух финал.mp3']] });
  // Место занято точным — следующий похожий ждёт человека.
  await s.send('01 вжух.mp3', mp3('3'));
  assert.equal(s.who().r1.length, 1);
});

test('выбор человека автоматика не меняет', async (t) => {
  const s = await stand(t);
  const { id } = await s.send('Вжух.mp3', mp3('1'));
  await s.post('assign', { files: [id], reward: 'r2' });
  s.memes.forPhone({ rewards: [reward('r1', 'Вжух'), reward('r2', 'Бум')], have: 0 });
  assert.deepEqual(s.who(), { r2: ['Вжух.mp3'], loose: [] });
  await s.send('Бум.mp3', mp3('2'));
  assert.deepEqual(s.who(), { r2: ['Вжух.mp3'], loose: [['Бум.mp3']] });
  // Убрали от награды — сам обратно не возвращается.
  await s.post('assign', { files: [id], reward: null });
  s.memes.forPhone({ rewards: [reward('r1', 'Вжух'), reward('r2', 'Бум')], have: 0 });
  assert.deepEqual(s.who(), { r2: ['Бум.mp3'], loose: [['Вжух.mp3']] });
});

test('тот же файл ещё раз — ничего нового, новая запись с тем же именем — замена', async (t) => {
  const s = await stand(t);
  const first = await s.send('Вжух.mp3', mp3('1'));
  await s.post('assign', { files: [first.id], reward: 'r2' });
  await s.post('gain', { files: [first.id], gainDb: -6 });
  assert.equal((await s.send('Вжух.mp3', mp3('1'))).id, first.id);
  await s.send('вжух.MP3', mp3('2'));
  await settled(s.memes);
  assert.deepEqual(s.who(), { r2: ['вжух.MP3'], loose: [] });
  assert.equal(s.memes.forPhone({ rewards: null, have: 0 }).memes[0].gainDb, -6);
  assert.deepEqual([s.disk('orig'), s.disk('ready'), s.disk('tmp')], [1, 1, 0]);
});

test('во весь кадр: помнит награда, а не файл; звуку без картинки незачем', async (t) => {
  const s = await stand(t);
  const told = () => s.memes.forPhone({ rewards: null, have: 0 });
  const { id } = await s.send('Вжух.mp3', mp3('1'));
  await settled(s.memes);
  const before = told();
  assert.equal('full' in before.memes[0], false);
  await s.post('full', { reward: 'r1', full: true });
  assert.deepEqual(told(), before);
  await s.send('Вжух.gif', gif('1'), { reward: 'r1' });
  await settled(s.memes);
  assert.equal(told().memes[0].full, true);
  assert.notEqual(told().version, before.version);
  // Другая картинка на том же месте — по-прежнему во весь кадр, а прежняя на другой награде — как все.
  const old = s.memes.view().rewards.find((r) => r.id === 'r1').meme.files.find((f) => f.name === 'Вжух.gif');
  await s.send('другая.gif', gif('2'), { reward: 'r1' });
  await s.post('assign', { files: [old.id], reward: 'r2' });
  await settled(s.memes);
  assert.deepEqual(told().memes.map((m) => [m.reward, Boolean(m.full)]), [['r1', true], ['r2', false]]);
  // Переживает перезапуск и переезд на новую награду.
  const again = open(s.dir);
  assert.deepEqual(again.view().rewards.map((r) => r.full), [true, false]);
  s.memes.moveReward(['r1'], 'r2');
  assert.deepEqual(s.memes.view().rewards.map((r) => r.full), [false, true]);
  await s.post('full', { reward: 'r2', full: false });
  assert.equal(told().memes.some((m) => m.full), false);
  for (const full of ['да', 1, null, undefined]) assert.equal((await s.post('full', { reward: 'r1', full })).status, 400);
  assert.equal((await s.post('full', { reward: 'нет', full: true })).status, 404);
});

test('своё место: помнит награда, во весь кадр — вместо него, без картинки телефону незачем', async (t) => {
  const s = await stand(t);
  const told = () => s.memes.forPhone({ rewards: null, have: 0 });
  const seen = () => s.memes.view().rewards.map((r) => [r.full, r.place]);
  const place = { x: 1, y: 0, size: 0.3 };
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  const before = told();
  const res = await s.post('place', { reward: 'r1', place: { ...place, лишнее: 1 } });
  assert.deepEqual([res.status, res.data.rewards[0].place, res.data.rewards[1].place], [200, place, null]);
  assert.deepEqual(told(), before);
  await s.send('Вжух.gif', gif());
  await settled(s.memes);
  const { version, memes } = told();
  assert.deepEqual(memes[0].place, place);
  assert.equal('full' in memes[0], false);
  await s.post('place', { reward: 'r1', place: { ...place, x: 0.5 } });
  assert.notEqual(told().version, version);
  // С эффектом на лицах картинки нет — и места тоже, но оно не забыто.
  await s.post('face', { reward: 'r1', look: 'vomit', everyone: true });
  assert.equal('place' in told().memes[0], false);
  await s.post('face', { reward: 'r1', look: null });
  await s.post('place', { reward: 'r1', place });
  assert.deepEqual(told().memes[0].place, place);
  // Место и «во весь кадр» вытесняют друг друга; выключить «во весь кадр» — место не вернёт и не сотрёт.
  await s.post('full', { reward: 'r1', full: true });
  assert.deepEqual([seen()[0], 'place' in told().memes[0], told().memes[0].full], [[true, null], false, true]);
  await s.post('place', { reward: 'r1', place });
  await s.post('full', { reward: 'r1', full: false });
  assert.deepEqual([seen()[0], 'full' in told().memes[0]], [[false, place], false]);
  assert.deepEqual(open(s.dir).view().rewards.map((r) => r.place), [place, null]);
  // Переезд на новую награду: её прежний выбор уступает.
  await s.post('full', { reward: 'r2', full: true });
  s.memes.moveReward(['r1'], 'r2');
  assert.deepEqual(seen(), [[false, null], [false, place]]);
  s.memes.moveReward(['r1'], 'r2'); // повтор ничего не портит
  assert.deepEqual(seen(), [[false, null], [false, place]]);
  await s.post('full', { reward: 'r1', full: true });
  s.memes.moveReward(['r1'], 'r2');
  assert.deepEqual(seen(), [[false, null], [true, null]]);
  await s.post('place', { reward: 'r2', place });
  await s.post('place', { reward: 'r2', place: null });
  assert.deepEqual(seen()[1], [false, null]);
  // Награду удалили — место забыто.
  await s.post('place', { reward: 'r2', place });
  s.memes.forgetReward('r2');
  s.memes.forPhone({ rewards: [reward('r2', 'Бум')], have: 0 });
  assert.equal(open(s.dir).view().rewards[0].place, null);
});

test('место в кадре: только числа в своих пределах', async (t) => {
  const s = await stand(t);
  const place = { x: 0, y: 1, size: 0.1 };
  await s.post('place', { reward: 'r1', place });
  const bad = [undefined, 'центр', 5, true, [], {}, { x: 0, y: 0 }, { ...place, x: '0' }, { ...place, x: null }, { ...place, x: -0.01 }, { ...place, y: 1.01 }, { ...place, size: 0.09 }, { ...place, size: 1.1 }];
  for (const where of bad) assert.equal((await s.post('place', { reward: 'r1', place: where })).status, 400, JSON.stringify(where));
  const huge = await fetch(`${s.url}/place`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{"reward":"r1","place":{"x":1e999,"y":0,"size":1}}' });
  assert.equal(huge.status, 400);
  assert.equal((await s.post('place', { reward: 'нет', place })).status, 404);
  assert.deepEqual(s.memes.view().rewards[0].place, place);
});

test('читать вслух: файл не нужен, с мемом — после него, помнит награда', async (t) => {
  const s = await stand(t);
  const told = () => s.memes.forPhone({ rewards: null, have: 0 });
  const before = told();
  assert.deepEqual(before.memes, []);
  await s.post('speak', { reward: 'r1', speak: true });
  assert.deepEqual(told().memes, [{ reward: 'r1', title: 'Вжух', durationMs: 0, gainDb: 0, sound: null, frames: null, speak: true }]);
  assert.notEqual(told().version, before.version);
  assert.deepEqual([s.memes.bound(), s.memes.view().rewards[0].speak, s.memes.view().rewards[0].meme], [['r1'], true, null]);
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  assert.deepEqual(told().memes.map((m) => [m.durationMs, m.sound.size, m.speak]), [[2300, 8, true]]);
  assert.deepEqual(s.memes.bound(), ['r1']);
  // Переживает перезапуск и переезд на новую награду.
  assert.deepEqual(open(s.dir).view().rewards.map((r) => r.speak), [true, false]);
  s.memes.moveReward(['r1'], 'r2');
  assert.deepEqual(s.memes.view().rewards.map((r) => r.speak), [false, true]);
  await s.post('speak', { reward: 'r2', speak: false });
  assert.equal('speak' in told().memes[0], false);
  for (const speak of ['да', 1, null, undefined]) assert.equal((await s.post('speak', { reward: 'r1', speak })).status, 400);
  assert.equal((await s.post('speak', { reward: 'нет', speak: true })).status, 404);
});

test('эффект на лицах: файл не нужен, свой звук остаётся, картинка не мешает', async (t) => {
  const s = await stand(t);
  const told = () => s.memes.forPhone({ rewards: null, have: 0 }).memes;
  await s.post('face', { reward: 'r1', look: 'vomit', everyone: true });
  assert.deepEqual(told(), [{ reward: 'r1', title: 'Вжух', durationMs: 5000, gainDb: 0, sound: null, frames: null, face: { look: 'vomit', everyone: true } }]);
  assert.deepEqual(s.memes.bound(), ['r1']);
  await s.send('Вжух.mp4', mp4('1'));
  await settled(s.memes);
  assert.equal(told()[0].sound.size > 0, true);
  assert.equal(told()[0].frames, null);
  assert.equal(told()[0].durationMs, 5000);
  // Переживает перезапуск и переезд, а выключенный возвращает картинку.
  assert.deepEqual(open(s.dir).view().rewards[0].face, { look: 'vomit', everyone: true });
  s.memes.moveReward(['r1'], 'r2');
  assert.deepEqual(s.memes.view().rewards.map((r) => Boolean(r.face)), [false, true]);
  await s.post('face', { reward: 'r2', look: null });
  assert.equal(Boolean(told()[0].frames), true);
  assert.equal('face' in told()[0], false);
  for (const body of [{ look: 'нет', everyone: true }, { look: 'vomit' }, {}]) assert.equal((await s.post('face', { reward: 'r1', ...body })).status, 400);
  assert.equal((await s.post('face', { reward: 'нет', look: 'vomit', everyone: true })).status, 404);
});

test('телефон узнаёт каждый эффект по его имени', async (t) => {
  const s = await stand(t);
  for (const look of ['vomit', 'rainbow', 'hole', 'gum', 'midas', 'crazy', 'rage', 'cry', 'tipsy']) {
    assert.equal((await s.post('face', { reward: 'r1', look, everyone: false })).status, 200);
    assert.deepEqual(s.memes.forPhone({ rewards: null, have: 0 }).memes[0].face, { look, everyone: false });
  }
});

test('эффект собирают из частей: телефону — выбранные, без выбора — как раньше', async (t) => {
  const s = await stand(t);
  const told = () => s.memes.forPhone({ rewards: null, have: 0 }).memes[0].face;
  const rage = { reward: 'r1', look: 'rage', everyone: true };
  await s.post('face', rage);
  assert.deepEqual(told(), { look: 'rage', everyone: true });
  await s.post('face', { ...rage, parts: ['horns', 'steam', 'horns'] });
  assert.deepEqual(told(), { look: 'rage', everyone: true, parts: ['steam', 'horns'] });
  assert.deepEqual(open(s.dir).view().rewards[0].face.parts, ['steam', 'horns']);
  await s.post('face', { ...rage, parts: [] });
  assert.deepEqual(told().parts, []);
  for (const parts of [['wings'], 'horns', null, [1]]) assert.equal((await s.post('face', { ...rage, parts })).status, 400);
  assert.equal((await s.post('face', { ...rage, look: 'cry', parts: ['horns'] })).status, 400);
});

test('заменить и выбрать файл — по кнопке, имя не важно', async (t) => {
  const s = await stand(t);
  const { id } = await s.send('Вжух.gif', gif('1'));
  await s.send('Бум.gif', gif('2'), { replace: id });
  await s.send('что угодно.mp3', mp3(), { reward: 'r2' });
  assert.deepEqual(s.who(), { r1: ['Бум.gif'], r2: ['что угодно.mp3'], loose: [] });
  assert.equal((await s.send('x.mp3', mp3(), { reward: 'нет' })).status, 404);
  assert.equal((await s.send('x.mp3', mp3(), { replace: id })).status, 404);
});

test('видео без картинки — это звук', async (t) => {
  const s = await stand(t);
  await s.send('Вжух.mp4', mp4('only-sound'));
  await s.send('Вжух.gif', gif());
  await settled(s.memes);
  const [meme] = s.memes.forPhone({ rewards: null, have: 0 }).memes;
  assert.ok(meme.sound && meme.frames);
  assert.deepEqual(s.memes.view().rewards[0].meme.files.map((f) => f.look).sort(), ['audio', 'image']);
});

test('ошибка видна у самого файла, остальные работают', async (t) => {
  const s = await stand(t);
  await s.send('Вжух.mp3', mp3('broken'));
  await s.send('Бум.mp3', mp3());
  await settled(s.memes);
  const [bad, good] = s.memes.view().rewards.map((r) => r.meme.files[0]);
  assert.deepEqual([bad.error, good.error], ['Файл не читается', null]);
  assert.deepEqual(s.memes.forPhone({ rewards: null, have: 0 }).memes.map((m) => m.reward), ['r2']);
});

test('одно содержимое у двух наград готовится один раз и удаляется с последним', async (t) => {
  const s = await stand(t);
  const a = await s.send('Вжух.mp3', mp3());
  const b = await s.send('Бум.mp3', mp3());
  await settled(s.memes);
  assert.deepEqual([s.disk('orig'), s.disk('ready')], [1, 1]);
  await s.post('remove', { files: [a.id] });
  assert.equal(s.disk('orig'), 1);
  await s.post('remove', { files: [b.id] });
  assert.deepEqual([s.disk('orig'), s.disk('ready'), s.memes.used()], [0, 0, 0]);
});

test('после перезапуска всё на месте, недоделанное доделывается', async (t) => {
  const s = await stand(t);
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  const before = s.memes.forPhone({ rewards: null, have: 1 });
  fs.rmSync(path.join(s.dir, 'ready'), { recursive: true });
  fs.writeFileSync(path.join(s.dir, 'orig', 'лишний'), 'x');
  fs.writeFileSync(path.join(s.dir, 'tmp', 'обрывок'), 'x');
  const again = open(s.dir);
  await settled(again);
  assert.deepEqual(again.forPhone({ rewards: null, have: 1 }), before);
  assert.deepEqual([s.disk('orig'), s.disk('tmp')], [1, 0]);
  // Испорченный список — не повод стирать файлы человека.
  fs.writeFileSync(path.join(s.dir, 'memes.json'), '{');
  open(s.dir);
  assert.equal(s.disk('orig'), 1);
  open(s.dir);
  assert.equal(s.disk('orig'), 1);
});

test('удалили и загрузили снова, пока файл готовился, — готовится заново', async (t) => {
  const waiting = [];
  const convert = (file, kind) => new Promise((resolve, reject) => { waiting.push({ done: () => fakeConvert(file, kind).then(resolve, reject), fail: () => reject(new Error('файла нет')) }); });
  const s = await stand(t, { convert });
  const { id } = await s.send('Вжух.mp3', mp3());
  await s.post('remove', { files: [id] });
  await s.send('Вжух.mp3', mp3());
  waiting.shift().fail(); // исходник исчез у ffmpeg из-под рук
  await wait(() => waiting.length);
  waiting.shift().done();
  await settled(s.memes);
  assert.equal(s.memes.view().rewards[0].meme.files[0].status, 'ready');
});

test('счётчик отданного не записался — панель живёт', async (t) => {
  const s = await stand(t);
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  const { memes } = s.memes.forPhone({ rewards: null, have: 0 });
  fs.mkdirSync(path.join(s.dir, 'rewards.json.tmp')); // писать некуда
  s.memes.delivered(memes[0].sound.sha256);
  assert.equal(s.memes.view().status.text, 'Телефон забрал 1 из 1');
});

test('награды больше нет — и подтверждать нечего', async (t) => {
  const s = await stand(t);
  await s.send('вжух финал.mp3', mp3());
  assert.equal(s.memes.view().rewards[0].meme.files[0].check, true);
  s.memes.forPhone({ rewards: [reward('r9', 'Другое')], have: 0 });
  const [group] = s.memes.view().loose;
  assert.deepEqual([group.why, group.files[0].check], ['Этой награды больше нет в Twitch', false]);
});

test('строка состояния', async (t) => {
  const s = await stand(t);
  const text = () => s.memes.view().status.text;
  assert.match(text(), /Назовите файлы как награды/);
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  assert.match(text(), /ещё не забрал/);
  s.memes.forPhone({ rewards: null, have: 0 });
  assert.equal(text(), 'Телефон забрал 0 из 1');
  s.memes.forPhone({ rewards: null, have: 1 });
  assert.equal(text(), 'Телефон забрал 1 из 1');
  // Пока телефон качает, о себе он молчит — считаем отданное сами.
  await s.send('Бум.mp3', mp3('2'));
  await s.send('Бум.gif', gif());
  await settled(s.memes);
  const { memes } = s.memes.forPhone({ rewards: null, have: 1 });
  s.memes.delivered(memes[1].sound.sha256);
  assert.equal(text(), 'Телефон забрал 1 из 2');
  s.memes.delivered(memes[1].frames.sha256);
  s.memes.delivered(memes[0].sound.sha256);
  assert.equal(text(), 'Телефон забрал 2 из 2');
  // Всё отдали, а он снова с нуля — приложение переставили.
  s.memes.forPhone({ rewards: null, have: 0 });
  assert.equal(text(), 'Телефон забрал 0 из 2');
});

test('лишнее не принимаем и на диске не оставляем', async (t) => {
  const s = await stand(t, { maxFile: 300000, maxTotal: 400000 });
  const big = (n, c = 'a') => Buffer.concat([mp3(), Buffer.alloc(n, c)]);
  assert.deepEqual(Object.values(await s.send('x.svg', '<svg onload=alert(1)>')).slice(0, 1), [415]);
  assert.equal((await s.send('x.mp3', Buffer.alloc(200000, 'z'))).status, 415); // большой, а понятно по началу
  assert.equal((await s.send('x.mp3', big(350000))).status, 413);
  assert.equal((await s.send('пусто.mp3', '')).status, 400);
  assert.equal((await s.send('', mp3())).status, 400);
  assert.equal((await s.send('1.mp3', big(150000))).status, 200);
  await settled(s.memes);
  assert.match((await s.send('2.mp3', big(150000, 'b'))).error, /Место для мемов кончилось/);
  assert.deepEqual([s.disk('orig'), s.disk('tmp')], [1, 0]);
  assert.equal(cleanName('C:\\fakepath\\..\\Вж\u202Eух\n.mp3'), 'Вжух.mp3');
  assert.match(cleanName(`${'я'.repeat(300)}.mp3`), /^я{196}\.mp3$/);
});

test('оборванная загрузка следов не оставляет', async (t) => {
  const s = await stand(t);
  await new Promise((resolve) => {
    const req = http.request(`${s.url}/files?name=x.mp3`, { method: 'POST', headers: { 'content-type': 'application/octet-stream', 'content-length': 100000 } });
    req.on('error', resolve);
    req.write(mp3());
    setTimeout(() => req.destroy(new Error('обрыв')), 50);
  });
  await wait(() => s.disk('tmp') === 0);
  assert.deepEqual([s.disk('orig'), s.memes.view().loose], [0, []]);
});

test('исходник отдаём с нашим типом, чужим сайтам — отказ', async (t) => {
  const s = await stand(t);
  const { id } = await s.send('Вжух.html', mp3('<script>'));
  const res = await fetch(`${s.url}/files/${id}/source`, { headers: { range: 'bytes=0-2' } });
  assert.deepEqual([res.status, res.headers.get('content-type'), res.headers.get('x-content-type-options'), await res.text()], [206, 'audio/mpeg', 'nosniff', 'ID3']);
  assert.match(res.headers.get('content-security-policy'), /sandbox/);
  assert.equal((await fetch(`${s.url}/files/..%2f..%2fmemes.json/source`)).status, 404);
  const foreign = { origin: 'http://evil.example' };
  assert.equal((await fetch(`${s.url}/remove`, { method: 'POST', headers: { ...foreign, 'content-type': 'application/json' }, body: JSON.stringify({ files: [id] }) })).status, 403);
  assert.equal((await fetch(`${s.url}/files?name=a.mp3`, { method: 'POST', headers: { ...foreign, 'content-type': 'application/octet-stream' }, body: mp3() })).status, 403);
  assert.equal((await fetch(`${s.url}/remove`, { method: 'POST', body: JSON.stringify({ files: [id] }) })).status, 415);
  for (const gainDb of [1, -21, 'x', null]) assert.equal((await s.post('gain', { files: [id], gainDb })).status, 400);
});

test('ключ для панели на обеих сторонах один и не тот, что у пульта', () => {
  assert.equal(panelKey(PASSWORD), telemetry.panelKey(PASSWORD));
  assert.notEqual(panelKey(PASSWORD), require('./obs-remote').panelKey(PASSWORD));
});

test('telemetry получает список и файл с нужного места', async (t) => {
  const s = await stand(t);
  await s.send('Вжух.mp3', mp3());
  await settled(s.memes);
  const seen = await telemetry.askPanel(`${s.url}/remote/list`, PASSWORD, { rewards: null, have: 0 });
  assert.equal(seen.state, 'ready');
  const { sha256: sha, size } = seen.memes[0].sound;
  const ask = async (offset, id = sha, password = PASSWORD) => {
    const res = await telemetry.openPanel(`${s.url}/remote/file`, password, { sha256: id, offset });
    const chunks = [];
    for await (const c of res) chunks.push(c);
    return [res.statusCode, Buffer.concat(chunks).toString()];
  };
  const whole = `wav ${mp3()}`;
  assert.deepEqual(await ask(0), [200, whole]);
  assert.deepEqual(await ask(3), [200, whole.slice(3)]);
  assert.deepEqual(await ask(size), [200, '']);
  assert.equal(s.memes.view().status.text, 'Телефон забрал 1 из 1');
  assert.equal((await ask(size + 1))[0], 416);
  // Исходники и всё остальное из папки телефону не отдаём.
  for (const id of [crypto.randomBytes(32).toString('hex'), sha256(mp3()), '../memes.json']) assert.equal((await ask(0, id))[0], 410);
  assert.equal((await ask(0, sha, 'другой'))[0], 403);
  assert.equal(await telemetry.askPanel(`${s.url}/remote/list`, 'другой', { rewards: null, have: 0 }), null);
  const headers = { 'content-type': 'application/json', 'x-bondcast-key': panelKey(PASSWORD), origin: 'http://evil.example' };
  assert.equal((await fetch(`${s.url}/remote/list`, { method: 'POST', headers, body: '{"rewards":[],"have":0}' })).status, 403);
});
