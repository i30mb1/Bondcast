const test = require('node:test');
const assert = require('node:assert/strict');
const { assess, placeFix, coverRect, parseStreamUrl, pickKbps, isLanHost, fpsFits, framesText, AUDIO_KINDS, STILL_KINDS, WIDGET_URL } = require('./obs-picture-rules');

const CANVAS = { width: 1920, height: 1080 };
const item = (over = {}) => ({
  positionX: 0, positionY: 0, alignment: 5, rotation: 0, scaleX: 1, scaleY: 1,
  sourceWidth: 1280, sourceHeight: 720, cropLeft: 0, cropRight: 0, cropTop: 0, cropBottom: 0,
  boundsType: 'OBS_BOUNDS_NONE', boundsAlignment: 0, boundsWidth: 0, boundsHeight: 0, ...over,
});
const place = (over = {}) => ({ scene: 'A', itemId: 1, transform: item(), alone: true, onAir: false, ...over });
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
  otherVideo: [],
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
    ['CQP', adv({ rate_control: 'CQP', bitrate: 6000, keyint_sec: 2 }, { params: { 'AdvOut.ApplyServiceSettings': 'false' } }), ['cbr']],
    ['звук 64', good({ params: { 'SimpleOutput.ABitrate': '64' } }), ['audio']],
    ['звук 320 на Twitch', good({ params: { 'SimpleOutput.ABitrate': '320' } }), ['audio']],
    ['холст 30', good({ video: { ...good().video, fpsNumerator: 30 } }), ['fps']],
    ['1440p без EB', good({ video: { ...good().video, outputWidth: 2560, outputHeight: 1440 } }), ['size']],
    ['источник из коробки', good({ sources: [goodSource({ settings: { reconnect_delay_sec: 10, restart_on_activate: true, close_when_inactive: false } })] }), ['source:Камера']],
    ['камера в углу', good({ sources: [goodSource({ places: [place()] })] }), ['full:Камера']],
    ['старый OBS', good({ version: '32.1.2' }), ['hevc:Камера']],
  ];
  for (const [name, s, expected] of bad) assert.deepEqual(ids(s), expected, name);
});

test('битрейт: не больше, чем тянет интернет, и не больше, чем нужно', () => {
  const base = { height: 1080, fps: 24, audioKbps: 160 };
  assert.equal(pickKbps({ ...base, uplinkMbps: 50 }).kbps, 6000);
  assert.equal(pickKbps({ ...base, uplinkMbps: null }).kbps, null);
  const slow = pickKbps({ ...base, uplinkMbps: 5 }).kbps;
  assert.ok(slow + 160 <= 5000 * 0.7, `${slow} не влезает в 5 Мбит/с`);
  assert.equal(pickKbps({ ...base, uplinkMbps: 2, lan: true }).kbps, 6000); // свой сервер дома
});

test('после правки битрейта замечание уходит — проверка сама с собой не спорит', () => {
  for (const mbps of [null, 1, 2, 3, 5, 7, 10, 100]) {
    for (const kbps of [500, 1500, 2500, 4500, 6000, 20000]) {
      let s = good({ uplink: mbps && { mbps, at: 0 }, params: { 'SimpleOutput.VBitrate': String(kbps) } });
      const fix = pick(s, 'bitrate');
      if (!fix || fix.measureFirst) continue;
      s = good({ uplink: s.uplink, params: { 'SimpleOutput.VBitrate': fix.ops[0].value } });
      assert.equal(pick(s, 'bitrate'), undefined, `${mbps} Мбит/с, было ${kbps}`);
    }
  }
});

test('отдачу не мерили — битрейт не поднимаем, а просим измерить', () => {
  const slow = { params: { 'SimpleOutput.VBitrate': '2500' } };
  const low = pick(good({ ...slow, uplink: null }), 'bitrate');
  assert.ok(low.measureFirst && !low.ops);
  assert.doesNotMatch(low.then, /с запасом|\d/);
  // Свой сервер дома: интернет ни при чём, мерить нечего.
  const home = { type: 'rtmp_common', name: 'Свой', lan: true, enhanced: false };
  assert.equal(pick(good({ ...slow, uplink: null, service: home }), 'bitrate').ops[0].value, '6000');
  assert.equal(pick(good({ ...slow, uplink: { mbps: 4, at: 0 } }), 'bitrate'), undefined);
});

const blindHowto = (uplink) => pick(adv(null, { uplink }), 'encoder-blind').howto;
test('без битрейта в файле (CRF): CBR наугад не ставим', () => {
  const own = { type: 'rtmp_custom', name: '', lan: false, enhanced: false };
  const crf = (uplink) => adv({ rate_control: 'CRF', crf: 23, keyint_sec: 2 }, { uplink, service: own, params: { 'AdvOut.Encoder': 'obs_x264' } });
  for (const id of ['cbr', 'encoder']) assert.ok(pick(crf(null), id).measureFirst, id);
  assert.deepEqual(pick(crf({ mbps: 5, at: 0 }), 'cbr').ops[0].patch, { rate_control: 'CBR', bitrate: 3300 });
  assert.ok(blindHowto(null).some((l) => /измеришь интернет/.test(l)));
});

test('Twitch: OBS сам включает CBR — не пугаем скачками битрейта', () => {
  const vbr = { rate_control: 'VBR', bitrate: 6000, keyint_sec: 2 };
  assert.deepEqual(ids(adv(vbr)), []);
  assert.deepEqual(ids(adv(vbr, { service: { type: 'rtmp_custom', name: '', lan: false, enhanced: false } })), ['cbr']);
  assert.deepEqual(ids(adv(vbr, { params: { 'AdvOut.ApplyServiceSettings': 'false' } })), ['cbr']);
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

test('в OBS есть другое живое видео — частоту не трогаем, а объясняем', () => {
  const video = { ...good().video, fpsNumerator: 60 };
  const s = good({ otherVideo: ['PS5'], video });
  assert.deepEqual(ids(s), []);
  assert.match(assess(s).notes.find((n) => n.id === 'fps').text, /PS5/);
  // Вторая камера с телефона, про которую пока ничего не известно, — тоже живое видео.
  assert.deepEqual(ids(good({ video, sources: [goodSource(), goodSource({ name: 'Вторая', stream: 'cam2', fps: null })] })), []);
  assert.deepEqual(ids(good({ video })), ['fps']);
});

test('телефон не в эфире — частоту камеры не выдумываем', () => {
  for (const fpsNumerator of [24, 30, 60]) {
    const s = good({ video: { ...good().video, fpsNumerator }, sources: [goodSource({ fps: null })] });
    assert.deepEqual(ids(s), []);
    assert.ok(assess(s).notes.some((n) => n.id === 'fps-wait'));
  }
});

test('какие источники не мешают сменить частоту', () => {
  for (const kind of ['wasapi_output_capture', 'pulse_input_capture', 'coreaudio_input_capture']) assert.ok(AUDIO_KINDS.test(kind), kind);
  for (const kind of ['image_source', 'color_source_v3', 'text_gdiplus_v3', 'text_ft2_source_v2', 'slideshow_v2']) assert.ok(STILL_KINDS.test(kind), kind);
  for (const kind of ['dshow_input', 'v4l2_input', 'av_capture_input', 'decklink-input', 'ndi_source', 'game_capture', 'неизвестный']) {
    assert.ok(!AUDIO_KINDS.test(kind) && !STILL_KINDS.test(kind), kind);
  }
  for (const url of ['http://localhost:8082/', 'http://192.168.1.5:8082/index.html', 'https://streamelements.com/overlay/1/2', 'https://www.donationalerts.com/widget/x']) assert.ok(WIDGET_URL.test(url), url);
  for (const url of ['https://vdo.ninja/?view=x', 'https://evil.example/?u=https://streamelements.com/', 'https://notstreamelements.com/', '']) assert.ok(!WIDGET_URL.test(url), url);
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
  assert.ok(blindHowto({ mbps: 50, at: 0 }).some((l) => l.includes('6000')));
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
      goodSource({ name: 'на экране', settings: { reconnect_delay_sec: 10, restart_on_activate: true, close_when_inactive: false }, places: [place({ onAir: true })] }),
      goodSource({ name: 'спрятана', active: false, places: [place({ scene: 'B' })], settings: { reconnect_delay_sec: 10, restart_on_activate: true, close_when_inactive: false } }),
    ],
  });
  const later = Object.fromEntries(assess(s).items.map((i) => [i.id, i.later]));
  assert.deepEqual(later, { bitrate: true, 'source:на экране': true, 'full:на экране': true, 'source:спрятана': false, 'full:спрятана': false });
  assert.ok(assess(s).notes.some((n) => n.id === 'skipped'));
});

test('камера в сцене: что растянуть, что закрепить на месте, что не трогать', () => {
  assert.equal(placeFix(item(), CANVAS, true).kind, 'full');
  assert.equal(placeFix(item({ sourceWidth: 0, sourceHeight: 0 }), CANVAS, true), null); // ещё не в эфире, размера не знаем
  assert.equal(placeFix(item({ scaleX: 1.5, scaleY: 1.5 }), CANVAS, true).kind, 'pin');
  // Рядом есть другая картинка: не тянем и не закрепляем в углу, а спрашиваем.
  assert.deepEqual(placeFix(item(), CANVAS, false), { kind: 'ask' });
  assert.equal(Math.round(placeFix(item({ scaleX: 1.49, scaleY: 1.49 }), CANVAS, false).values.boundsWidth), Math.round(1.49 * 1280));
  const pip = placeFix(item({ positionX: 30, positionY: 705, scaleX: 0.34, scaleY: 0.34, cropLeft: 100 }), CANVAS, true);
  assert.equal(pip.kind, 'pin');
  assert.ok(!('positionX' in pip.values));
  assert.equal(Math.round(pip.values.boundsWidth), Math.round(0.34 * 1180));
  assert.equal(placeFix(item({ boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 500, boundsHeight: 300 }), CANVAS, true), null);
  assert.equal(placeFix(item({ rotation: 90 }), CANVAS, true), null);
  assert.equal(placeFix(item({ scaleX: -1 }), CANVAS, true), null);
});

test('лестница разрешений: телефон уменьшил кадр — картинка всё равно во весь экран', () => {
  // На слабой сети телефон сам переходит 1080p → 720p → 540p. Камера во весь экран без рамки (как её кладёт OBS
  // на 1080p) от этого сжалась бы в левый верхний угол: правило закрепляет её рамкой холста заранее.
  const full = placeFix(item({ sourceWidth: 1920, sourceHeight: 1080 }), CANVAS, true);
  assert.equal(full.kind, 'pin');
  assert.deepEqual(
    { w: full.values.boundsWidth, h: full.values.boundsHeight, t: full.values.boundsType },
    { w: 1920, h: 1080, t: 'OBS_BOUNDS_SCALE_INNER' },
  );
  // Не закрепили, и кадр уже уменьшился посреди эфира: «растянуть» тем же прямоугольником холста.
  for (const [w, h] of [[1280, 720], [960, 540]]) {
    const fix = placeFix(item({ sourceWidth: w, sourceHeight: h }), CANVAS, true);
    assert.equal(fix.kind, 'full');
    assert.deepEqual(coverRect(item({ ...fix.values, sourceWidth: w, sourceHeight: h })), { x: 0, y: 0, width: 1920, height: 1080 });
  }
  // Закреплённая рамкой картинка любого кадра ложится на весь холст, и править нечего.
  const pinned = { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 };
  for (const [w, h] of [[1920, 1080], [1280, 720], [960, 540]]) {
    assert.equal(placeFix(item({ ...pinned, sourceWidth: w, sourceHeight: h }), CANVAS, true), null);
    assert.deepEqual(coverRect(item({ ...pinned, sourceWidth: w, sourceHeight: h })), { x: 0, y: 0, width: 1920, height: 1080 });
  }
});

test('заглушка под камерой: только где под камерой пусто', () => {
  const bare = place({ visible: true, covered: false });
  const layer = (over, s = {}) => pick(good({ ...s, sources: [goodSource({ places: [bare], ...over })] }), 'layer:Камера');
  assert.ok(layer());
  assert.equal(layer().live, true); // камеру не трогает — можно и в эфире
  // Прямоугольника в пункте нет: его берут у камеры прямо перед правкой — «растянуть» могли
  // сделать в то же нажатие, а могли и отложить до конца эфира.
  assert.deepEqual(layer().ops[0], { type: 'layer', scene: 'A', sceneUuid: undefined, itemId: 1, input: 'Камера', inputUuid: undefined, placeholder: null });
  assert.equal(layer({ places: [{ ...bare, covered: true }] }), undefined); // под камерой игра или своя заглушка
  assert.equal(layer({ places: [{ ...bare, visible: false }] }), undefined); // камера убрана «глазиком»
  assert.equal(layer({ places: [place()] }), undefined); // старый снимок без сведений — молчим
  // Где камера на экране, неизвестно — заставка легла бы мимо камеры.
  assert.equal(layer({ places: [{ ...bare, transform: item({ sourceWidth: 0, sourceHeight: 0 }) }] }), undefined);
  assert.equal(layer({ places: [{ ...bare, transform: item({ rotation: 90 }) }] }), undefined);
  // Своя картинка человека — только под камеру с закреплённым размером: иначе выглянет из-под неё.
  const holder = { placeholder: { name: 'Отошёл', uuid: 'u1' } };
  assert.equal(layer({}, holder).ops[0].placeholder, null);
  assert.doesNotMatch(layer({}, holder).then, /Отошёл/);
  const pinned = { ...bare, transform: item({ boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 }) };
  const own = layer({ places: [pinned] }, holder);
  assert.deepEqual(own.ops[0].placeholder, { name: 'Отошёл', uuid: 'u1' });
  assert.match(own.then, /«Отошёл»/);
});

test('заглушка ложится ровно под картинку камеры', () => {
  const bounds = { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 };
  assert.deepEqual(coverRect(item(bounds)), { x: 0, y: 0, width: 1920, height: 1080 });
  // Телефон стоймя: по краям чёрные поля, и заглушки там быть не должно — а своей чёрной можно во всю рамку.
  assert.deepEqual(coverRect(item({ ...bounds, sourceWidth: 720, sourceHeight: 1280 })), { x: 656.25, y: 0, width: 607.5, height: 1080 });
  assert.deepEqual(coverRect(item({ ...bounds, sourceWidth: 720, sourceHeight: 1280 }), { box: true }), { x: 0, y: 0, width: 1920, height: 1080 });
  assert.deepEqual(coverRect(item({ positionX: 30, positionY: 40, scaleX: 0.5, scaleY: 0.5 })), { x: 30, y: 40, width: 640, height: 360 });
  // Точка положения — середина (выравнивание 0) или правый нижний угол (10).
  assert.deepEqual(coverRect(item({ alignment: 0, positionX: 960, positionY: 540 })), { x: 320, y: 180, width: 1280, height: 720 });
  assert.deepEqual(coverRect(item({ alignment: 10, positionX: 1920, positionY: 1080 })), { x: 640, y: 360, width: 1280, height: 720 });
  // Рамка есть, а размера картинки ещё нет — вся рамка.
  assert.deepEqual(coverRect(item({ ...bounds, boundsWidth: 800, boundsHeight: 450, sourceWidth: 0, sourceHeight: 0 })), { x: 0, y: 0, width: 800, height: 450 });
  // Не знаем — так и говорим, а не весь экран.
  assert.equal(coverRect(item({ sourceWidth: 0, sourceHeight: 0 })), null);
  assert.equal(coverRect(item({ rotation: 90 })), null);
  assert.equal(coverRect(item({ scaleX: -1 })), null);
});

test('ссылки: свой эфир узнаём в любом виде, чужое — нет', () => {
  assert.deepEqual(parseStreamUrl('http://localhost:8080/live/cam_enh.flv'), { stream: 'cam_enh', flv: true });
  assert.deepEqual(parseStreamUrl('srt://1.2.3.4:10080?streamid=#!::r=live/cam,m=request'), { stream: 'cam', flv: false });
  assert.equal(parseStreamUrl('http://example.com/video.mp4'), null);
  assert.ok(isLanHost('192.168.1.5') && isLanHost('localhost') && !isLanHost('live.twitch.tv') && !isLanHost('100.2.3.4'));
});

test('тексты: слова вместо сокращений', () => {
  assert.deepEqual([1, 21, 24, 11, 60, 30000 / 1001].map(framesText), ['1 кадр в секунду', '21 кадр в секунду', '24 кадра в секунду', '11 кадров в секунду', '60 кадров в секунду', '29,97 кадра в секунду']);
  const s = good({
    video: { ...good().video, fpsNumerator: 30, outputWidth: 2560, outputHeight: 1440 },
    params: { 'SimpleOutput.VBitrate': '2500', 'SimpleOutput.StreamEncoder': 'x264', 'SimpleOutput.ABitrate': '64' },
  });
  const text = assess(s).items.map((i) => `${i.title} ${i.why} ${i.then}`).join(' ');
  assert.doesNotMatch(text, /к\/с|кбит\/с/);
  assert.match(text, /видеокарта[^.]*\.[^.]*NVENC/); // название — только рядом с объяснением
});

test('тексты: без битых подстановок', () => {
  const s = good({ video: { ...good().video, fpsNumerator: 30, outputWidth: 2560, outputHeight: 1440 }, params: { 'SimpleOutput.VBitrate': '2500', 'SimpleOutput.StreamEncoder': 'x264', 'SimpleOutput.ABitrate': '64' } });
  for (const i of assess(s).items) {
    assert.ok(i.title && i.why && (i.then || i.howto), i.id);
    assert.doesNotMatch(`${i.title}${i.why}${i.then}`, /undefined|NaN|null/);
  }
});
