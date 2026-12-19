const test = require('node:test');
const assert = require('node:assert/strict');
const { assess, placeFix, parseStreamUrl, pickKbps, isLanHost, fpsFits } = require('./obs-picture-rules');

const CANVAS = { width: 1920, height: 1080 };
const item = (over = {}) => ({
  positionX: 0, positionY: 0, alignment: 5, rotation: 0, scaleX: 1, scaleY: 1,
  sourceWidth: 1280, sourceHeight: 720, cropLeft: 0, cropRight: 0, cropTop: 0, cropBottom: 0,
  boundsType: 'OBS_BOUNDS_NONE', boundsAlignment: 0, boundsWidth: 0, boundsHeight: 0, ...over,
});
const goodSource = (over = {}) => ({
  name: 'Камера', stream: 'cam', flv: true, codec: 'HEVC', fps: 24, active: true, places: [],
  settings: { reconnect_delay_sec: 1, restart_on_activate: false, close_when_inactive: false }, ...over,
});
// Настроенный OBS: Twitch, простой режим, NVENC 6000, 1080p24.
const good = (over = {}) => ({
  version: '32.2.1',
  mode: 'Simple',
  nvenc: true,
  encoderFile: null,
  video: { fpsNumerator: 24, fpsDenominator: 1, baseWidth: 1920, baseHeight: 1080, outputWidth: 1920, outputHeight: 1080 },
  service: { type: 'rtmp_common', name: 'Twitch', lan: false, enhanced: false },
  busy: { stream: false, record: false, other: false, skippedShare: 0 },
  sources: [goodSource()],
  capture: [],
  uplink: { mbps: 50, at: 0 },
  ...over,
  params: { 'SimpleOutput.VBitrate': '6000', 'SimpleOutput.ABitrate': '160', 'SimpleOutput.StreamEncoder': 'nvenc', 'SimpleOutput.UseAdvanced': 'false', ...over.params },
});
const adv = (data, over = {}) => good({
  mode: 'Advanced',
  encoderFile: data && { data },
  ...over,
  params: { 'AdvOut.Encoder': 'obs_nvenc_h264_tex', 'AdvOut.TrackIndex': '1', 'AdvOut.Track1Bitrate': '160', 'AdvOut.ApplyServiceSettings': 'true', ...over.params },
});
const ids = (s) => assess(s).items.map((i) => i.id);
const pick = (s, id) => assess(s).items.find((i) => i.id === id);

test('настроенный OBS — ни одного замечания', () => {
  assert.deepEqual(ids(good()), []);
  assert.deepEqual(ids(adv({ rate_control: 'CBR', bitrate: 6000 })), []);
});

test('набор плохих профилей: каждый недостаток пойман, лишнего нет', () => {
  const bad = [
    ['битрейт 2500', good({ params: { 'SimpleOutput.VBitrate': '2500' } }), ['bitrate']],
    ['процессор вместо видеокарты', good({ params: { 'SimpleOutput.StreamEncoder': 'x264' } }), ['encoder']],
    ['процессор, но видеокарты нет', good({ nvenc: false, params: { 'SimpleOutput.StreamEncoder': 'x264' } }), []],
    ['CQP', adv({ rate_control: 'CQP', bitrate: 6000 }), ['cbr']],
    ['звук 64', good({ params: { 'SimpleOutput.ABitrate': '64' } }), ['audio']],
    ['звук 320 на Twitch', good({ params: { 'SimpleOutput.ABitrate': '320' } }), ['audio']],
    ['холст 30', good({ video: { ...good().video, fpsNumerator: 30 } }), ['fps']],
    ['1440p без EB', good({ video: { ...good().video, outputWidth: 2560, outputHeight: 1440 } }), ['size']],
    ['источник из коробки', good({ sources: [goodSource({ settings: { reconnect_delay_sec: 10, restart_on_activate: true, close_when_inactive: false } })] }), ['source:Камера']],
    ['камера в углу', good({ sources: [goodSource({ places: [{ scene: 'A', itemId: 1, transform: item() }] })] }), ['full:Камера']],
    ['старый OBS', good({ version: '32.1.2' }), ['hevc:Камера']],
  ];
  for (const [name, s, expected] of bad) assert.deepEqual(ids(s), expected, name);
});

test('битрейт: не больше, чем тянет интернет, и не больше, чем нужно', () => {
  const base = { height: 1080, fps: 24, audioKbps: 160 };
  assert.deepEqual(pickKbps({ ...base, uplinkMbps: 50 }), { kbps: 6000, careful: false });
  assert.deepEqual(pickKbps({ ...base, uplinkMbps: null }), { kbps: 4500, careful: true });
  const slow = pickKbps({ ...base, uplinkMbps: 5 }).kbps;
  assert.ok(slow + 160 <= 5000 * 0.7, `${slow} не влезает в 5 Мбит/с`);
  assert.equal(pickKbps({ ...base, uplinkMbps: 2, lan: true }).kbps, 6000); // свой сервер дома
});

test('после правки битрейта замечание уходит — проверка сама с собой не спорит', () => {
  for (const mbps of [null, 1, 2, 3, 5, 7, 10, 100]) {
    for (const kbps of [500, 1500, 2500, 4500, 6000, 20000]) {
      let s = good({ uplink: mbps && { mbps, at: 0 }, params: { 'SimpleOutput.VBitrate': String(kbps) } });
      const fix = pick(s, 'bitrate');
      if (!fix) continue;
      s = good({ uplink: s.uplink, params: { 'SimpleOutput.VBitrate': fix.ops[0].value } });
      assert.equal(pick(s, 'bitrate'), undefined, `${mbps} Мбит/с, было ${kbps}`);
    }
  }
});

test('свой сервер или другой сервис: правил Twitch не навязываем', () => {
  const own = { type: 'rtmp_custom', name: '', lan: false, enhanced: false };
  assert.equal(pick(good({ service: own, params: { 'SimpleOutput.ABitrate': '320' } }), 'audio'), undefined);
  const big = { ...good().video, outputWidth: 2560, outputHeight: 1440 };
  assert.ok(!ids(good({ service: { type: 'rtmp_common', name: 'YouTube - RTMPS', lan: false, enhanced: false }, video: big, params: { 'SimpleOutput.VBitrate': '12000' } })).includes('size'));
  assert.equal(pick(good({ params: { 'SimpleOutput.VBitrate': '9000' } }), 'bitrate'), undefined); // больше нужного — не наше дело
});

test('Enhanced Broadcasting: кодер, битрейт, размер и звук не трогаем', () => {
  const s = good({
    service: { type: 'rtmp_common', name: 'Twitch', lan: false, enhanced: true },
    video: { ...good().video, outputWidth: 2560, outputHeight: 1440 },
    params: { 'SimpleOutput.VBitrate': '2500', 'SimpleOutput.StreamEncoder': 'x264', 'SimpleOutput.ABitrate': '64' },
  });
  assert.deepEqual(ids(s), []);
  assert.ok(assess(s).notes.some((n) => n.id === 'eb'));
});

test('в сцене захват игры — 24 к/с не советуем, а объясняем', () => {
  const s = good({ capture: ['Игра'], video: { ...good().video, fpsNumerator: 60 } });
  assert.deepEqual(ids(s), []);
  assert.ok(assess(s).notes.some((n) => n.id === 'fps'));
});

test('частоты: 24 на 48 и 23,976 на 24 ложатся ровно, 24 на 30 — нет', () => {
  assert.ok(fpsFits(24, 48) && fpsFits(48, 24) && fpsFits(60, 30) && fpsFits(24000 / 1001, 24));
  assert.ok(!fpsFits(30, 24) && !fpsFits(60, 24) && !fpsFits(60, 50));
  assert.equal(pick(good({ video: { ...good().video, fpsNumerator: 24 }, sources: [goodSource({ fps: 30 })] }), 'fps').ops[0].num, 30);
});

test('свой сервер: ключевой кадр сам не появится', () => {
  const own = { type: 'rtmp_custom', name: '', lan: false, enhanced: false };
  assert.deepEqual(pick(adv({ bitrate: 6000 }, { service: own }), 'keyint').ops, [{ type: 'encoderFile', patch: { keyint_sec: 2 }, fresh: false }]);
  const x264 = pick(good({ nvenc: false, service: own, params: { 'SimpleOutput.StreamEncoder': 'x264', 'SimpleOutput.UseAdvanced': 'true', 'SimpleOutput.x264Settings': 'keyint=250 bframes=2' } }), 'keyint');
  assert.equal(x264.ops[1].value, 'bframes=2 keyint=48');
  const nvenc = pick(good({ service: own }), 'keyint'); // в простом режиме OBS такого поля не даёт
  assert.ok(nvenc.howto.length && !nvenc.ops);
});

test('расширенный режим без доступа к файлу: инструкция, а не выдуманные числа', () => {
  const s = adv(null, { params: { 'AdvOut.Encoder': 'obs_x264' } });
  assert.deepEqual(ids(s), ['encoder-blind']);
  assert.ok(pick(s, 'encoder-blind').howto.some((l) => l.includes('6000')));
});

test('не задан битрейт: до OBS 32 это 2500, с 32 — 6000', () => {
  const p = { params: { 'AdvOut.Encoder': 'obs_x264' }, nvenc: false };
  assert.ok(ids(adv({}, { ...p, version: '31.1.2', sources: [] })).includes('bitrate'));
  assert.ok(!ids(adv({}, { ...p })).includes('bitrate'));
});

test('во время эфира сейчас можно только то, что не мигнёт', () => {
  const s = good({
    busy: { stream: true, record: false, other: false, skippedShare: 0.05 },
    params: { 'SimpleOutput.VBitrate': '2500' },
    sources: [
      goodSource({ name: 'на экране', settings: { reconnect_delay_sec: 10, restart_on_activate: true, close_when_inactive: false }, places: [{ scene: 'A', itemId: 1, transform: item() }] }),
      goodSource({ name: 'спрятана', active: false, settings: { reconnect_delay_sec: 10, restart_on_activate: true, close_when_inactive: false } }),
    ],
  });
  const later = Object.fromEntries(assess(s).items.map((i) => [i.id, i.later]));
  assert.deepEqual(later, { bitrate: true, 'source:на экране': true, 'full:на экране': false, 'source:спрятана': false });
  assert.ok(assess(s).notes.some((n) => n.id === 'skipped'));
});

test('камера в сцене: что растянуть, что закрепить на месте, что не трогать', () => {
  assert.equal(placeFix(item(), CANVAS).kind, 'full');
  assert.equal(placeFix(item({ sourceWidth: 0, sourceHeight: 0 }), CANVAS).kind, 'full'); // камера ещё не в эфире
  assert.equal(placeFix(item({ scaleX: 1.5, scaleY: 1.5 }), CANVAS).kind, 'pin');
  const pip = placeFix(item({ positionX: 30, positionY: 705, scaleX: 0.34, scaleY: 0.34, cropLeft: 100 }), CANVAS);
  assert.equal(pip.kind, 'pin');
  assert.ok(!('positionX' in pip.values));
  assert.equal(Math.round(pip.values.boundsWidth), Math.round(0.34 * 1180));
  assert.equal(placeFix(item({ boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 500, boundsHeight: 300 }), CANVAS), null);
  assert.equal(placeFix(item({ rotation: 90 }), CANVAS), null);
  assert.equal(placeFix(item({ scaleX: -1 }), CANVAS), null);
});

test('ссылки: свой эфир узнаём в любом виде, чужое — нет', () => {
  assert.deepEqual(parseStreamUrl('http://localhost:8080/live/cam_enh.flv'), { stream: 'cam_enh', flv: true });
  assert.deepEqual(parseStreamUrl('srt://1.2.3.4:10080?streamid=#!::r=live/cam,m=request'), { stream: 'cam', flv: false });
  assert.equal(parseStreamUrl('http://example.com/video.mp4'), null);
  assert.ok(isLanHost('192.168.1.5') && isLanHost('localhost') && !isLanHost('live.twitch.tv') && !isLanHost('100.2.3.4'));
});

test('тексты: без битых подстановок', () => {
  const s = good({ video: { ...good().video, fpsNumerator: 30, outputWidth: 2560, outputHeight: 1440 }, params: { 'SimpleOutput.VBitrate': '2500', 'SimpleOutput.StreamEncoder': 'x264', 'SimpleOutput.ABitrate': '64' } });
  for (const i of assess(s).items) {
    assert.ok(i.title && i.why && (i.then || i.howto), i.id);
    assert.doesNotMatch(`${i.title}${i.why}${i.then}`, /undefined|NaN|null/);
  }
});
