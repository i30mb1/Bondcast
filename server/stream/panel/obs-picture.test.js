const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { createObsPicture, TEMP_PROFILE } = require('./obs-picture');
const { createEncoderFile } = require('./obs-encoder-file');
const { createFlvFps, snapFps } = require('./stream-fps');
const { measureUplink } = require('./uplink-check');

const KEY = 'live_СЕКРЕТНЫЙ_КЛЮЧ';
const TRANSFORM = {
  positionX: 0, positionY: 0, alignment: 5, rotation: 0, scaleX: 1, scaleY: 1, sourceWidth: 1280, sourceHeight: 720,
  cropLeft: 0, cropRight: 0, cropTop: 0, cropBottom: 0, boundsType: 'OBS_BOUNDS_NONE', boundsAlignment: 0, boundsWidth: 0, boundsHeight: 0,
};
const DEFAULTS = { reconnect_delay_sec: 10, restart_on_activate: true, is_local_file: true };

// OBS понарошку: помнит профиль, сцены и ведёт себя в нужных местах как настоящий
// (создание профиля, отказ менять частоту в эфире, возврат неподходящего кодера).
function fakeObs(t, over = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'picture-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const profiles = path.join(dir, 'profiles');
  const obs = {
    dir,
    profiles,
    encoderPath: path.join(profiles, 'Мой_профиль', 'streamEncoder.json'),
    profile: 'Мой профиль',
    params: {
      'Мой профиль': {
        'Output.Mode': 'Simple', 'SimpleOutput.VBitrate': '2500', 'SimpleOutput.ABitrate': '160', 'SimpleOutput.StreamEncoder': 'x264',
        'AdvOut.Encoder': 'obs_x264', 'AdvOut.TrackIndex': '1', 'AdvOut.Track1Bitrate': '160', 'AdvOut.ApplyServiceSettings': 'true',
        'Video.FPSType': '0', 'Video.FPSCommon': '30', 'Video.BaseCX': '1920', 'Video.BaseCY': '1080', 'Video.OutputCX': '1920', 'Video.OutputCY': '1080',
        'Audio.SampleRate': '44100', 'Audio.ChannelSetup': 'Stereo', ...over.params,
      },
    },
    video: { fpsNumerator: 30, fpsDenominator: 1, baseWidth: 1920, baseHeight: 1080, outputWidth: 1920, outputHeight: 1080 },
    inputs: { 'Камера': { input: 'http://localhost:8080/live/cam.flv', is_local_file: false, close_when_inactive: true } },
    transform: { ...TRANSFORM },
    streaming: false,
    visible: true,
    gpu: true,
    calls: [],
    fail: null,
  };
  const flush = () => {
    if (obs.profile === TEMP_PROFILE) return;
    fs.mkdirSync(path.dirname(obs.encoderPath), { recursive: true });
    const sections = {};
    for (const [key, value] of Object.entries(obs.params[obs.profile])) {
      const [s, n] = key.split('.');
      (sections[s] = sections[s] || []).push(`${n}=${value}`);
    }
    sections.General = [`Name=${obs.profile}`, ...(sections.General || [])];
    fs.writeFileSync(path.join(path.dirname(obs.encoderPath), 'basic.ini'), `\uFEFF${Object.entries(sections).map(([s, l]) => `[${s}]\r\n${l.join('\r\n')}`).join('\r\n\r\n')}\r\n`);
  };
  flush();
  const cur = () => obs.params[obs.profile];
  const handlers = {
    GetVersion: () => ({ obsVersion: '32.2.1' }),
    GetProfileList: () => ({ currentProfileName: obs.profile, profiles: Object.keys(obs.params) }),
    GetSceneCollectionList: () => ({ currentSceneCollectionName: 'Сцены' }),
    GetProfileParameter: ({ parameterCategory: s, parameterName: n }) => ({
      parameterValue: cur()[`${s}.${n}`] ?? null, defaultParameterValue: `${s}.${n}` === 'SimpleOutput.StreamEncoder' ? 'nvenc' : null,
    }),
    SetProfileParameter: ({ parameterCategory: s, parameterName: n, parameterValue: v }) => {
      if (v === null) delete cur()[`${s}.${n}`]; else cur()[`${s}.${n}`] = v;
      flush();
    },
    CreateProfile: ({ profileName }) => { obs.params[profileName] = {}; obs.profile = profileName; },
    SetCurrentProfile: ({ profileName }) => {
      assert.equal(cur()['Audio.SampleRate'], '44100', 'OBS показал бы окно «Нужен перезапуск»');
      obs.profile = profileName;
      if (!obs.gpu && cur()['SimpleOutput.StreamEncoder'] === 'nvenc') cur()['SimpleOutput.StreamEncoder'] = 'x264';
      flush();
    },
    RemoveProfile: ({ profileName }) => { delete obs.params[profileName]; },
    GetVideoSettings: () => ({ ...obs.video }),
    SetVideoSettings: (v) => {
      if (obs.streaming) throw new Error('output active');
      Object.assign(obs.video, v);
      if (v.fpsNumerator) Object.assign(cur(), { 'Video.FPSType': '2', 'Video.FPSNum': String(v.fpsNumerator), 'Video.FPSDen': String(v.fpsDenominator) });
      flush();
    },
    GetStreamServiceSettings: () => ({ streamServiceType: 'rtmp_common', streamServiceSettings: { service: 'Twitch', server: 'auto', key: KEY } }),
    GetStreamStatus: () => ({ outputActive: obs.streaming, outputTotalFrames: 0 }),
    GetRecordStatus: () => ({ outputActive: false }),
    GetOutputList: () => ({ outputs: [{ outputActive: obs.streaming }] }),
    GetSceneList: () => ({ scenes: [{ sceneName: 'Эфир' }] }),
    GetSceneItemList: () => ({ sceneItems: Object.keys(obs.inputs).map((sourceName, i) => ({ sourceName, inputKind: 'ffmpeg_source', sceneItemId: i + 1, sceneItemEnabled: true, sceneItemTransform: obs.transform })) }),
    GetInputDefaultSettings: () => ({ defaultInputSettings: DEFAULTS }),
    GetInputList: () => ({ inputs: Object.keys(obs.inputs).map((inputName) => ({ inputName })) }),
    GetInputSettings: ({ inputName }) => {
      if (!obs.inputs[inputName]) throw new Error('нет такого источника');
      return { inputSettings: { ...obs.inputs[inputName] } };
    },
    SetInputSettings: ({ inputName, inputSettings, overlay }) => { obs.inputs[inputName] = { ...(overlay ? obs.inputs[inputName] : {}), ...inputSettings }; },
    GetSourceActive: () => ({ videoActive: obs.visible }),
    GetSceneItemTransform: () => ({ sceneItemTransform: { ...obs.transform } }),
    SetSceneItemTransform: ({ sceneItemTransform: v }) => {
      assert.ok(!('boundsWidth' in v) || v.boundsWidth >= 1, 'OBS не принимает нулевую рамку');
      Object.assign(obs.transform, v);
    },
  };
  obs.call = async (type, data = {}) => {
    obs.calls.push(type);
    if (obs.fail === type) throw new Error('OBS молчит');
    assert.ok(handlers[type], `неизвестный запрос ${type}`);
    return handlers[type](data) || {};
  };
  obs.logs = [];
  obs.statePath = path.join(dir, 'data', 'obs-picture.json');
  obs.open = (extra = {}) => createObsPicture({
    obsCall: obs.call,
    logger: { log: (...a) => obs.logs.push(a.join(' ')) },
    statePath: obs.statePath,
    encoderFile: createEncoderFile({ dir: profiles }),
    measureUplink: async () => 20,
    wait: async () => {},
    ...extra,
  });
  // Всё, что видит человек в настройках; нулевые рамки без закрепления ничего не значат.
  obs.look = () => {
    const { boundsWidth, boundsHeight, ...transform } = obs.transform;
    return JSON.parse(JSON.stringify({ params: obs.params, video: obs.video, inputs: obs.inputs, transform, file: fs.existsSync(obs.encoderPath) ? fs.readFileSync(obs.encoderPath, 'utf8') : null }));
  };
  return obs;
}
const ids = (v) => v.items.map((i) => i.id);

test('без нажатия в OBS уходят только запросы на чтение', async (t) => {
  const obs = fakeObs(t);
  const view = await obs.open().view();
  assert.deepEqual(ids(view), ['fps', 'bitrate', 'encoder', 'source:Камера', 'full:Камера']);
  assert.ok(obs.calls.every((c) => c.startsWith('Get')), obs.calls.filter((c) => !c.startsWith('Get')).join());
  assert.equal(fs.existsSync(obs.statePath), false);
});

test('исправить всё → перезапуск панели → вернуть: ровно как было', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  const fixed = await obs.open().fix('all');
  assert.deepEqual(fixed.result, { action: 'fix', done: 5, failed: [], later: 0 });
  assert.deepEqual(ids(fixed), []);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.StreamEncoder'], 'nvenc');
  assert.deepEqual(Object.keys(obs.params), ['Мой профиль']); // служебный профиль убран
  const back = await obs.open().restore();
  assert.deepEqual(back.result.failed, []);
  assert.deepEqual(back.saved, []);
  assert.deepEqual(obs.look(), before); // и незаданные значения снова не заданы
});

test('расширенный режим: файл кодера правится и возвращается байт в байт, а не было — удаляется', async (t) => {
  for (const text of ['{"bitrate":2500,"preset":"veryfast","rate_control":"VBR"}', null]) {
    const obs = fakeObs(t, { params: { 'Output.Mode': 'Advanced' } });
    if (text) fs.writeFileSync(obs.encoderPath, text);
    const before = obs.look();
    const fixed = await obs.open().fix('all');
    assert.deepEqual(fixed.result.failed, []);
    const file = JSON.parse(fs.readFileSync(obs.encoderPath, 'utf8'));
    assert.deepEqual(file, { rate_control: 'CBR', bitrate: text ? 4500 : 6000, keyint_sec: 2 }); // настройки x264 видеокарте не достались
    assert.equal(obs.params['Мой профиль']['AdvOut.Encoder'], 'obs_nvenc_h264_tex');
    await obs.open().restore();
    assert.deepEqual(obs.look(), before);
  }
});

test('папка не от этого OBS — файл не трогаем и честно говорим', async (t) => {
  const obs = fakeObs(t, { params: { 'Output.Mode': 'Advanced' } });
  fs.writeFileSync(obs.encoderPath, '{"bitrate":2500}');
  const real = createEncoderFile({ dir: obs.profiles });
  const view = await obs.open({ encoderFile: { ...real, hasMark: () => false } }).fix(['bitrate']);
  assert.equal(view.result.failed.length, 1);
  assert.equal(fs.readFileSync(obs.encoderPath, 'utf8'), '{"bitrate":2500}');
  assert.deepEqual(view.saved, []);
});

test('человек сам поменял после нас — молча не затираем', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix('all');
  obs.params['Мой профиль']['SimpleOutput.VBitrate'] = '8000';
  let view = await picture.restore();
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '8000');
  assert.deepEqual(view.saved.map((s) => [s.label, s.from, s.mine]), [['Битрейт', '2500', '8000']]);
  assert.equal(obs.video.fpsNumerator, 30); // остальное вернулось
  obs.params['Мой профиль']['SimpleOutput.VBitrate'] = '7000'; // и ещё раз — показываем свежее
  assert.equal((await picture.view()).saved[0].mine, '7000');
  obs.params['Мой профиль']['SimpleOutput.VBitrate'] = '8000';
  const copy = fs.readFileSync(obs.statePath);
  view = await picture.keepMine();
  assert.deepEqual(view.saved, []);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '8000');
  fs.writeFileSync(obs.statePath, copy);
  await obs.open().restore({ force: true }); // «Вернуть и это»
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '2500');
});

test('исправили дважды — «как было» остаётся самым первым', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix(['bitrate']);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '4500');
  await picture.measure(); // 20 Мбит/с — теперь можно больше
  const view = await picture.fix(['bitrate']);
  assert.deepEqual(view.saved.map((s) => [s.from, s.to]), [['2500', '6000']]);
  await picture.restore();
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '2500');
});

test('в эфире меняется только безопасное, остальное ждёт', async (t) => {
  const obs = fakeObs(t);
  obs.streaming = true;
  const before = obs.look();
  const picture = obs.open();
  const view = await picture.fix('all');
  assert.deepEqual([view.result.done, view.result.later, view.result.failed.length], [1, 4, 0]);
  assert.equal(obs.transform.boundsWidth, 1920);
  const now = obs.look();
  assert.deepEqual([now.params, now.video, now.inputs], [before.params, before.video, before.inputs]);
  obs.streaming = false;
  await picture.fix('all');
  obs.streaming = true;
  const back = await picture.restore();
  assert.equal(back.result.done, 1);
  assert.ok(back.result.later > 0 && back.saved.length > 0);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '4500');
});

test('улучшение картинки сменило ссылку — возврат её не трогает', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix('all');
  obs.inputs['Камера'].input = 'http://localhost:8080/live/cam_enh.flv';
  await picture.restore();
  assert.deepEqual(obs.inputs['Камера'], { input: 'http://localhost:8080/live/cam_enh.flv', is_local_file: false, close_when_inactive: true });
});

test('видеокарта не подошла — говорим и не делаем вид, что поменяли', async (t) => {
  const obs = fakeObs(t);
  obs.gpu = false;
  const view = await obs.open().fix(['encoder']);
  assert.match(view.result.failed[0].error, /видеокарта не подошла/);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.StreamEncoder'], 'x264');
  assert.deepEqual(view.saved, []);
});

test('панель остановили посреди смены профиля — доделывает при следующем чтении', async (t) => {
  const obs = fakeObs(t);
  obs.fail = 'SetCurrentProfile';
  await assert.rejects(obs.open().fix(['encoder']));
  assert.equal(obs.profile, TEMP_PROFILE);
  obs.fail = null;
  const view = await obs.open().view();
  assert.equal(obs.profile, 'Мой профиль');
  assert.deepEqual(Object.keys(obs.params), ['Мой профиль']);
  assert.deepEqual(view.saved.map((s) => s.label), ['Кто сжимает видео']);
});

test('другой профиль открыт — его настройки не трогаем, запас бережём', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix(['bitrate', 'fps']);
  obs.params['Второй'] = { ...obs.params['Мой профиль'], 'SimpleOutput.VBitrate': '3000' };
  obs.profile = 'Второй';
  const view = await picture.restore();
  assert.equal(obs.params['Второй']['SimpleOutput.VBitrate'], '3000');
  assert.equal(view.saved.length, 2);
  assert.ok(view.saved.every((s) => s.elsewhere === 'профиль «Мой профиль»'));
});

test('источник удалили — возврат не спотыкается', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix('all');
  obs.inputs = {};
  const view = await picture.restore();
  assert.deepEqual(view.result.failed, []);
  assert.deepEqual(view.saved, []);
});

test('ключ трансляции не попадает ни в ответ, ни в файл, ни в журнал', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  const out = JSON.stringify([await picture.view(), await picture.fix('all')]) + obs.logs.join() + fs.readFileSync(obs.statePath, 'utf8');
  assert.ok(!out.includes(KEY));
  assert.ok(!obs.calls.includes('SetStreamServiceSettings'));
});

test('в эфире отдачу не меряем', async (t) => {
  const obs = fakeObs(t);
  await assert.rejects(obs.open({ getStreams: async () => [{ name: 'cam' }] }).measure(), /Идёт эфир/);
});

// --- Частота кадров эфира ---
function flvTag(type, ts, body) {
  const head = Buffer.alloc(11);
  head[0] = type;
  head.writeUIntBE(body.length, 1, 3);
  head.writeUIntBE(ts & 0xffffff, 4, 3);
  head[7] = ts >>> 24;
  return Buffer.concat([head, body, Buffer.alloc(4)]);
}
test('частота по .flv: считаем кадры, а не настройки кодека и звук', () => {
  for (const [fps, start] of [[24, 0], [30, 0xfffff0], [60, 5000]]) {
    const push = createFlvFps();
    const tags = [Buffer.alloc(13), flvTag(9, start, Buffer.from([0x90, 0x68, 0x76, 0x63, 0x31, 0]))];
    for (let i = 0; i < fps * 2; i += 1) {
      tags.push(flvTag(9, start + Math.round((i * 1000) / fps), Buffer.from([0x93, 0x68, 0x76, 0x63, 0x31, 1, 2])));
      tags.push(flvTag(8, start + Math.round((i * 1000) / fps), Buffer.from([0xaf, 1, 0])));
    }
    const all = Buffer.concat(tags);
    let got = null;
    for (let i = 0; i < all.length && !got; i += 97) got = push(all.subarray(i, i + 97)); // куски как из сети
    assert.equal(snapFps(got), fps);
  }
  assert.equal(snapFps(37), null);
});

test('отдача: считаем подтверждённое сервером', async () => {
  const perChunk = 100; // 6 потоков × 256 КБ за 100 мс ≈ 126 Мбит/с
  const doFetch = async () => {
    await new Promise((r) => { setTimeout(r, perChunk); });
    return { ok: true, arrayBuffer: async () => null };
  };
  const mbps = await measureUplink({ doFetch, warmupMs: 200, measureMs: 800 });
  assert.ok(mbps > 85 && mbps < 140, String(mbps));
  await assert.rejects(measureUplink({ doFetch: async () => { throw new Error('нет сети'); }, warmupMs: 10, measureMs: 50 }), /нет связи/);
});
