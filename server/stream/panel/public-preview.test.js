// Предпросмотр не должен молча оставаться без картинки или звука. Файл — для браузера,
// поэтому выполняем его в песочнице.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const src = fs.readFileSync(path.join(__dirname, 'public', 'preview-tracks.js'), 'utf8');
const BOTH = { video: { codec: 'HEVC' }, audio: { codec: 'AAC' } };
const FULL = { videoWidth: 1920, webkitAudioDecodedByteCount: 5000 };
const DARK = { videoWidth: 0, webkitAudioDecodedByteCount: 5000 };
const MUTE = { videoWidth: 1920, webkitAudioDecodedByteCount: 0 };

function open() {
  const clock = { ms: 0 };
  const page = vm.createContext({ now: () => clock.ms });
  vm.runInContext(src, page);
  const tracks = vm.runInContext('createPreviewTracks(now)', page);
  // Секунды, на которых сторож просит переподключиться.
  const restarts = (stream, video, seconds) => {
    const out = [];
    for (let i = 0; i < seconds; i++) {
      clock.ms += 1000;
      if (tracks.lost(stream, video)) { out.push(clock.ms / 1000); tracks.started(); }
    }
    return out;
  };
  return { tracks, restarts };
}

test('обе дорожки на месте — не трогаем', () => {
  assert.deepEqual(open().restarts(BOTH, FULL, 60), []);
});

test('в эфире есть картинка или звук а в окне нет — переподключаемся всё реже', () => {
  for (const video of [DARK, MUTE]) assert.deepEqual(open().restarts(BOTH, video, 60), [6, 18, 42]);
});

test('дорожка нашлась — терпение снова обычное', () => {
  const { restarts } = open();
  assert.deepEqual(restarts(BOTH, DARK, 20), [6, 18]);
  assert.deepEqual(restarts(BOTH, FULL, 10), []);
  assert.deepEqual(restarts(BOTH, DARK, 1), [31]);
});

test('эфир без звука или без картинки — не пропажа', () => {
  assert.deepEqual(open().restarts({ video: BOTH.video, audio: null }, MUTE, 60), []);
  assert.deepEqual(open().restarts({ video: null, audio: BOTH.audio }, DARK, 60), []);
  assert.deepEqual(open().restarts(undefined, DARK, 60), []);
});

test('браузер не считает звук — судим только по картинке', () => {
  assert.deepEqual(open().restarts(BOTH, { videoWidth: 1920 }, 60), []);
  assert.deepEqual(open().restarts(BOTH, { videoWidth: 0 }, 7), [6]);
});

test('страница подключает проверку раньше app.js', () => {
  const html = fs.readFileSync(path.join(__dirname, 'public', 'index.html'), 'utf8');
  assert.ok(html.indexOf('preview-tracks.js') > 0 && html.indexOf('preview-tracks.js') < html.indexOf('"app.js"'));
});
