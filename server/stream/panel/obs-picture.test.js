const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const express = require('express');
const { createObsPicture, mountObsPicture, TEMP_PROFILE } = require('./obs-picture');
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
    kinds: {}, // вид источника, если это не медиаисточник
    uuids: {}, // переименованный источник остаётся собой
    below: new Set(), // что лежит под камерой
    hidden: new Set(), // что убрано «глазиком»
    sceneName: 'Эфир',
    extraScenes: [],
    collection: 'Сцены',
    live: true, // телефон в эфире, 24 кадра в секунду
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
  const kindOf = (name) => obs.kinds[name] || 'ffmpeg_source';
  const uuidOf = (name) => obs.uuids[name] || `uuid-${name}`;
  obs.renameInput = (from, to) => {
    obs.uuids[to] = uuidOf(from);
    obs.inputs = Object.fromEntries(Object.entries(obs.inputs).map(([k, v]) => [k === from ? to : k, v]));
  };
  const handlers = {
    GetVersion: () => ({ obsVersion: '32.2.1' }),
    GetProfileList: () => ({ currentProfileName: obs.profile, profiles: Object.keys(obs.params) }),
    GetSceneCollectionList: () => ({ currentSceneCollectionName: obs.collection, sceneCollections: [obs.collection] }),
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
    GetSceneList: () => ({ scenes: [{ sceneName: obs.sceneName, sceneUuid: 'uuid-scene' }, ...obs.extraScenes] }),
    GetSceneItemList: ({ sceneName }) => ({
      sceneItems: sceneName !== obs.sceneName ? obs.extraScenes.find((x) => x.sceneName === sceneName).sceneItems
        : Object.keys(obs.inputs).map((sourceName, i) => ({ sourceName, inputKind: kindOf(sourceName), sceneItemId: i + 1, sceneItemIndex: obs.below.has(sourceName) ? -1 : i, sceneItemEnabled: !obs.hidden.has(sourceName), sceneItemTransform: i ? TRANSFORM : obs.transform })),
    }),
    GetInputDefaultSettings: () => ({ defaultInputSettings: DEFAULTS }),
    GetInputList: ({ inputKind }) => ({
      inputs: Object.keys(obs.inputs).map((inputName) => ({ inputName, inputUuid: uuidOf(inputName), inputKind: kindOf(inputName), unversionedInputKind: kindOf(inputName) }))
        .filter((x) => !inputKind || x.inputKind === inputKind),
    }),
    GetInputSettings: ({ inputName }) => {
      if (!obs.inputs[inputName]) throw new Error('нет такого источника');
      return { inputSettings: { ...obs.inputs[inputName] } };
    },
    SetInputSettings: ({ inputName, inputSettings, overlay }) => { obs.inputs[inputName] = { ...(overlay ? obs.inputs[inputName] : {}), ...inputSettings }; },
    GetSourceActive: () => ({ videoActive: obs.visible }),
    GetSceneItemTransform: ({ sceneName }) => {
      if (sceneName !== obs.sceneName) throw new Error('нет такой сцены');
      return { sceneItemTransform: { ...obs.transform } };
    },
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
    getStreams: async () => (obs.live ? [{ name: 'cam', cid: '1', video: { codec: 'HEVC' } }] : []),
    measureFps: async () => 24,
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
// Отдача уже измерена: 20 Мбит/с, хватает на 6000.
function measured(obs) {
  fs.mkdirSync(path.dirname(obs.statePath), { recursive: true });
  fs.writeFileSync(obs.statePath, JSON.stringify({ uplink: { mbps: 20, at: Date.now() } }));
  return obs;
}

test('без нажатия в OBS уходят только запросы на чтение', async (t) => {
  const obs = fakeObs(t);
  const view = await obs.open().view();
  assert.deepEqual(ids(view), ['fps', 'bitrate', 'encoder', 'source:Камера', 'full:Камера']);
  assert.ok(obs.calls.every((c) => c.startsWith('Get')), obs.calls.filter((c) => !c.startsWith('Get')).join());
  assert.equal(fs.existsSync(obs.statePath), false);
});

test('исправить всё → перезапуск панели → вернуть: ровно как было', async (t) => {
  const obs = measured(fakeObs(t));
  const before = obs.look();
  const fixed = await obs.open().fix('all');
  assert.deepEqual(fixed.result, { action: 'fix', done: 5, failed: [], later: 0, busy: null });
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
    const obs = measured(fakeObs(t, { params: { 'Output.Mode': 'Advanced' } }));
    if (text) fs.writeFileSync(obs.encoderPath, text);
    const before = obs.look();
    const fixed = await obs.open().fix('all');
    assert.deepEqual(fixed.result.failed, []);
    const file = JSON.parse(fs.readFileSync(obs.encoderPath, 'utf8'));
    assert.deepEqual(file, { rate_control: 'CBR', bitrate: 6000, keyint_sec: 2 }); // настройки x264 видеокарте не достались
    assert.equal(obs.params['Мой профиль']['AdvOut.Encoder'], 'obs_nvenc_h264_tex');
    await obs.open().restore();
    assert.deepEqual(obs.look(), before);
  }
});

test('папка не от этого OBS — файл не трогаем и честно говорим', async (t) => {
  const obs = measured(fakeObs(t, { params: { 'Output.Mode': 'Advanced' } }));
  fs.writeFileSync(obs.encoderPath, '{"bitrate":2500}');
  const real = createEncoderFile({ dir: obs.profiles });
  const view = await obs.open({ encoderFile: { ...real, hasMark: () => false } }).fix(['bitrate']);
  assert.equal(view.result.failed.length, 1);
  assert.equal(fs.readFileSync(obs.encoderPath, 'utf8'), '{"bitrate":2500}');
  assert.deepEqual(view.saved, []);
});

test('человек сам поменял после нас — молча не затираем', async (t) => {
  const obs = measured(fakeObs(t));
  const picture = obs.open();
  await picture.fix('all');
  obs.params['Мой профиль']['SimpleOutput.VBitrate'] = '8000';
  let view = await picture.restore();
  assert.equal(view.result.mine, 1);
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
  obs.live = false;
  let mbps = 7;
  const picture = obs.open({ measureUplink: async () => mbps });
  await picture.measure();
  await picture.fix(['bitrate']);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '4700');
  mbps = 20; // интернет стал быстрее — теперь можно больше
  await picture.measure();
  const view = await picture.fix(['bitrate']);
  assert.deepEqual(view.saved.map((s) => [s.from, s.to]), [['2500', '6000']]);
  await picture.restore();
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '2500');
});

test('отдачу не мерили — «Исправить всё» битрейт не трогает', async (t) => {
  const obs = fakeObs(t);
  const view = await obs.open().fix('all');
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '2500');
  assert.deepEqual(view.items.map((i) => [i.id, i.canFix, i.measureFirst]), [['bitrate', false, true]]);
});

test('в эфире сцену на экране не двигаем ни туда, ни обратно, остальное ждёт', async (t) => {
  const obs = measured(fakeObs(t));
  obs.streaming = true;
  const before = obs.look();
  const picture = obs.open();
  let view = await picture.fix('all');
  assert.deepEqual([view.result.done, view.result.later, view.result.busy], [0, 5, 'stream']);
  assert.deepEqual(obs.look(), before);
  obs.visible = false; // стример ушёл на другую сцену
  view = await picture.fix('all');
  assert.deepEqual([view.result.done, view.result.later, view.result.failed.length], [2, 3, 0]);
  assert.equal(obs.transform.boundsWidth, 1920);
  obs.visible = true;
  const back = await picture.restore();
  assert.equal(obs.transform.boundsWidth, 1920);
  assert.equal(back.result.done, 0);
  assert.ok(back.result.later > 0 && back.saved.length > 0);
  obs.streaming = false;
  await picture.restore();
  assert.deepEqual(obs.look(), before);
});

test('сцену вывели на экран, пока панель читала OBS, — не дёргаем', async (t) => {
  const obs = fakeObs(t);
  obs.streaming = true;
  obs.visible = false;
  let reads = 0;
  const obsCall = async (type, data) => {
    // Первый раз занятость читает снимок, второй — проверка перед самой правкой.
    if (type === 'GetOutputList') obs.visible = (reads += 1) > 1;
    return obs.call(type, data);
  };
  const view = await obs.open({ obsCall }).fix(['full:Камера', 'source:Камера']);
  assert.equal(view.result.done, 0);
  assert.ok(view.result.failed.length === 2 && view.result.failed.every((f) => /на экране/.test(f.error)));
  assert.equal(obs.transform.boundsType, 'OBS_BOUNDS_NONE');
  assert.deepEqual(view.saved, []);
});

test('камера лежит поверх игры или фона — на весь экран не разворачиваем', async (t) => {
  for (const [kind, hidden] of [['game_capture'], ['dshow_input'], ['color_source_v3'], ['browser_source'], ['game_capture', true]]) {
    const obs = fakeObs(t);
    obs.inputs['Другое'] = {};
    obs.kinds['Другое'] = kind;
    if (hidden) obs.hidden.add('Другое');
    const view = await obs.open().fix('all');
    assert.deepEqual(view.result.failed, []);
    assert.equal(obs.transform.boundsType, 'OBS_BOUNDS_NONE', kind);
    assert.ok(view.notes.some((n) => n.id === 'small:Камера'), kind);
  }
});

test('надписи и виджеты поверх камеры растянуть её не мешают, а под ней — мешают', async (t) => {
  for (const [kind, settings] of [['text_gdiplus_v3', {}], ['browser_source', { url: 'http://localhost:8082/' }]]) {
    for (const below of [false, true]) {
      const obs = fakeObs(t);
      obs.inputs['Надпись'] = settings;
      obs.kinds['Надпись'] = kind;
      if (below) obs.below.add('Надпись');
      assert.equal(ids(await obs.open().view()).includes('full:Камера'), !below, `${kind} ${below}`);
    }
  }
});

test('сцена с камерой вложена в другую — тоже не разворачиваем', async (t) => {
  const obs = fakeObs(t);
  obs.extraScenes = [{ sceneName: 'Игра', sceneItems: [{ sourceName: 'Эфир', inputKind: null, isGroup: false, sceneItemId: 1, sceneItemEnabled: true, sceneItemTransform: TRANSFORM }] }];
  assert.ok(!ids(await obs.open().view()).includes('full:Камера'));
});

test('звук в сцене камере не мешает', async (t) => {
  const obs = fakeObs(t);
  obs.inputs['Микрофон'] = {};
  obs.kinds['Микрофон'] = 'wasapi_input_capture';
  assert.ok(ids(await obs.open().view()).includes('full:Камера'));
});

test('частота: другое живое видео, даже скрытое, — не предлагаем', async (t) => {
  for (const [kind, settings, offered] of [
    ['dshow_input', {}, false],
    ['game_capture', {}, false],
    ['browser_source', { url: 'https://vdo.ninja/?view=x' }, false],
    ['ffmpeg_source', { input: 'srt://1.2.3.4:9000', is_local_file: false }, false],
    ['ffmpeg_source', { local_file: 'intro.mp4' }, true],
    ['browser_source', { url: 'http://localhost:8082/' }, true],
    ['wasapi_output_capture', {}, true],
    ['image_source', {}, true],
  ]) {
    const obs = fakeObs(t);
    obs.inputs['Другое'] = settings;
    obs.kinds['Другое'] = kind;
    obs.hidden.add('Другое');
    assert.equal(ids(await obs.open().view()).includes('fps'), offered, `${kind} ${JSON.stringify(settings)}`);
  }
});

test('телефон не в эфире — 60 кадров в OBS остаются', async (t) => {
  const obs = fakeObs(t);
  obs.live = false;
  obs.video.fpsNumerator = 60;
  await obs.open().fix('all');
  assert.equal(obs.video.fpsNumerator, 60);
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
  const obs = measured(fakeObs(t));
  const picture = obs.open();
  await picture.fix(['bitrate', 'fps']);
  obs.params['Второй'] = { ...obs.params['Мой профиль'], 'SimpleOutput.VBitrate': '3000' };
  obs.profile = 'Второй';
  const view = await picture.restore();
  assert.equal(obs.params['Второй']['SimpleOutput.VBitrate'], '3000');
  assert.equal(view.saved.length, 2);
  assert.ok(view.saved.every((s) => s.elsewhere === 'профиль «Мой профиль»'));
});

test('источник и сцену переименовали — возвращаем по uuid', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  await obs.open().fix('all');
  obs.renameInput('Камера', 'Телефон');
  obs.sceneName = 'Улица';
  const view = await obs.open().restore();
  assert.deepEqual([view.result.failed, view.saved], [[], []]);
  assert.deepEqual(obs.look(), { ...before, inputs: { 'Телефон': before.inputs['Камера'] } });
});

test('вместо удалённого источника завели другой с тем же именем — его не трогаем', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix(['source:Камера']);
  obs.uuids['Камера'] = 'uuid-новый';
  const now = obs.look();
  const view = await picture.restore();
  assert.deepEqual(obs.look(), now);
  assert.ok(view.saved.every((s) => s.lost));
});

test('переименовали и исправили ещё раз — «как было» одно, самое первое', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix(['source:Камера']);
  obs.renameInput('Камера', 'Телефон');
  obs.inputs['Телефон'].restart_on_activate = true;
  await picture.fix(['source:Телефон']);
  const { saved } = await picture.view();
  assert.equal(new Set(saved.map((s) => s.label)).size, saved.length);
  await picture.restore();
  assert.equal(obs.inputs['Телефон'].close_when_inactive, true);
});

test('коллекцию сцен переименовали — узнаём её по источникам', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  await obs.open().fix(['source:Камера', 'full:Камера']);
  obs.collection = 'Лето';
  const view = await obs.open().restore();
  assert.deepEqual(view.saved, []);
  assert.deepEqual(obs.look(), before);
});

test('источник удалили — говорим и помним, пока не попросят забыть', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  const picture = obs.open();
  await picture.fix('all');
  const cam = obs.inputs['Камера'];
  obs.inputs = {};
  let view = await picture.restore();
  assert.match(view.result.failed.map((f) => f.title).join(), /«Камера» больше нет/);
  assert.ok(view.saved.length > 0 && view.saved.every((s) => s.lost));
  assert.equal(obs.video.fpsNumerator, 30); // остальное вернулось
  obs.inputs = { 'Камера': cam }; // Ctrl+Z в OBS
  assert.ok((await picture.forgetLost()).saved.length > 0); // забывать уже нечего
  view = await picture.restore();
  assert.deepEqual([view.result.failed, view.saved], [[], []]);
  assert.deepEqual(obs.look(), before);
  await picture.fix(['source:Камера']);
  obs.inputs = {};
  assert.deepEqual((await picture.forgetLost()).saved, []);
});

test('«Оставить моё» не забывает прежнее у источника, которого сейчас нет', async (t) => {
  const obs = measured(fakeObs(t));
  const picture = obs.open();
  await picture.fix('all');
  obs.params['Мой профиль']['SimpleOutput.VBitrate'] = '8000';
  obs.inputs['Камера'].reconnect_delay_sec = 5;
  await picture.restore();
  const cam = obs.inputs['Камера'];
  obs.inputs = {};
  const view = await picture.keepMine();
  assert.ok(view.saved.length > 0 && view.saved.every((s) => s.lost));
  obs.inputs = { 'Камера': cam };
  await picture.restore({ force: true });
  assert.equal(obs.inputs['Камера'].reconnect_delay_sec ?? 10, 10);
  assert.equal(obs.params['Мой профиль']['SimpleOutput.VBitrate'], '8000');
});

test('OBS замолчал посреди возврата — прежние значения на месте', async (t) => {
  for (const request of ['GetSceneItemTransform', 'GetInputSettings', 'SetInputSettings', 'SetVideoSettings']) {
    const obs = fakeObs(t);
    const before = obs.look();
    await obs.open().fix('all');
    let silent = false;
    const obsCall = async (type, data) => {
      if (silent && type === request) throw new Error('OBS не ответил');
      const answer = await obs.call(type, data);
      // Последнее чтение снимка — медиаисточники; первым после него идёт возврат.
      if (type === 'GetSourceActive' || type === 'GetOutputList') silent = true;
      return answer;
    };
    await obs.open({ obsCall }).restore().catch(() => {});
    await obs.open().restore();
    assert.deepEqual(obs.look(), before, request);
  }
});

test('возвращать нечего — итог пустой, страница так и скажет', async (t) => {
  const obs = fakeObs(t);
  const before = { ...obs.inputs['Камера'] };
  const picture = obs.open();
  await picture.fix(['source:Камера']);
  obs.inputs['Камера'] = before;
  const { result } = await picture.restore();
  assert.deepEqual(result, { action: 'restore', done: 0, failed: [], later: 0, mine: 0, busy: null });
});

test('профиль удалили — говорим, а «Забыть» убирает запись', async (t) => {
  const obs = measured(fakeObs(t));
  const picture = obs.open();
  await picture.fix(['bitrate']);
  obs.params['Второй'] = { ...obs.params['Мой профиль'], 'SimpleOutput.VBitrate': '3000' };
  obs.profile = 'Второй';
  delete obs.params['Мой профиль'];
  const view = await picture.restore();
  assert.match(view.result.failed[0].title, /Профиля «Мой профиль» больше нет/);
  assert.deepEqual(view.saved.map((s) => [Boolean(s.lost), s.canAdopt, s.elsewhere]), [[true, true, null]]);
  assert.deepEqual((await picture.forgetLost()).saved, []);
  assert.equal(obs.params['Второй']['SimpleOutput.VBitrate'], '3000');
});

test('профиль переименовали — «Вернуть сюда» возвращает в открытый, но чужих чисел не затирает', async (t) => {
  for (const [now, expected] of [['6000', '2500'], ['3000', '3000']]) {
    const obs = measured(fakeObs(t));
    const picture = obs.open();
    await picture.fix(['bitrate']);
    obs.params['Новое имя'] = { ...obs.params['Мой профиль'], 'SimpleOutput.VBitrate': now };
    obs.profile = 'Новое имя';
    delete obs.params['Мой профиль'];
    await picture.restore({ adopt: true });
    assert.equal(obs.params['Новое имя']['SimpleOutput.VBitrate'], expected);
  }
});

test('испорченный запас не затираем, а откладываем', async (t) => {
  const obs = measured(fakeObs(t));
  fs.writeFileSync(obs.statePath, '{"entries": [');
  await obs.open().fix(['source:Камера']);
  assert.equal(fs.readFileSync(`${obs.statePath}.bad`, 'utf8'), '{"entries": [');
});

// --- Кто может нажать кнопку ---
test('чужой сайт кнопки не нажмёт, своя страница — по любому адресу', async (t) => {
  const pressed = [];
  const spy = (name) => async () => { pressed.push(name); return {}; };
  const app = express();
  app.use(express.json());
  mountObsPicture(app, { fix: spy('fix'), restore: spy('restore'), keepMine: spy('keepMine'), forgetLost: spy('forgetLost'), measure: spy('measure') });
  const server = http.createServer(app);
  await new Promise((done) => { server.listen(0, '127.0.0.1', done); });
  t.after(() => server.close());
  const { port } = server.address();
  const send = (name, body, headers = {}) => new Promise((done, reject) => {
    const req = http.request({ host: '127.0.0.1', port, method: 'POST', path: `/api/obs/picture/${name}`, headers: { 'Content-Type': 'application/json', Host: `localhost:${port}`, ...headers } }, (res) => {
      res.resume();
      res.on('end', () => done(res.statusCode));
    });
    req.on('error', reject);
    req.end(body);
  });

  const evil = { Origin: 'https://evil.example' };
  for (const [name, body] of [['restore', '{"restore":true}'], ['fix', '{"all":true}'], ['measure', '{"measure":true}']]) {
    assert.equal(await send(name, 'x', { ...evil, 'Content-Type': 'text/plain' }), 403, name);
    assert.equal(await send(name, body, evil), 403, name);
    assert.equal(await send(name, body, { Origin: 'null' }), 403, name);
    assert.equal(await send(name, body, { Origin: `http://localhost:${port + 1}`, 'Sec-Fetch-Site': 'same-site' }), 403, name);
    assert.equal(await send(name, body, { 'Sec-Fetch-Site': 'cross-site' }), 403, name);
    assert.equal(await send(name, body, { 'Content-Type': 'text/plain' }), 415, name);
    assert.equal(await send(name, '{}'), 400, name); // пустой запрос ничего не делает
  }
  assert.deepEqual(pressed, []);
  for (const host of ['localhost', '127.0.0.1', '192.168.1.5', 'my-pc']) {
    assert.equal(await send('restore', '{"restore":true}', { Host: `${host}:8081`, Origin: `http://${host}:8081` }), 200, host);
  }
  // За обратным прокси Host другой, но браузер сам подтверждает, что страница своя.
  assert.equal(await send('restore', '{"keepMine":true}', { Origin: 'https://panel.example', 'Sec-Fetch-Site': 'same-origin' }), 200);
  assert.equal(await send('restore', '{"forgetLost":true}'), 200); // скрипт с самого компьютера
  assert.deepEqual(pressed, ['restore', 'restore', 'restore', 'restore', 'keepMine', 'forgetLost']);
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
  // Быстрый интернет: обещали не больше 30 МБ — столько и уходит.
  let sent = 0;
  await measureUplink({
    warmupMs: 200,
    measureMs: 5000,
    doFetch: async (url, { body }) => {
      sent += body.length;
      await new Promise((r) => { setTimeout(r, 5); });
      return { ok: true, arrayBuffer: async () => null };
    },
  });
  assert.ok(sent > 20e6 && sent <= 30e6, String(sent));
  await assert.rejects(measureUplink({ doFetch: async () => { throw new Error('нет сети'); }, warmupMs: 10, measureMs: 50 }), /нет связи/);
});
