const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const express = require('express');
const { createObsPicture, mountObsPicture, TEMP_PROFILE } = require('./obs-picture');
const { createEncoderFile, parseIni } = require('./obs-encoder-file');
const { createFlvFps, snapFps } = require('./stream-fps');
const { measureUplink } = require('./uplink-check');

const KEY = 'live_СЕКРЕТНЫЙ_КЛЮЧ';
const START = Date.now();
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
    dirs: { 'Мой профиль': 'Мой_профиль' }, // профиль → папка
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
    transforms: {}, // где лежит остальное, если не там же, где камера
    hidden: new Set(), // что убрано «глазиком»
    sceneName: 'Эфир',
    extraScenes: [],
    layers: [], // что панель положила под камеру
    ghostCalls: 0, // сколько ещё раз OBS покажет удалённую сцену в списке
    ghosts: [],
    other: {}, // источники, которых нет в сцене с камерой (заставка)
    program: 'Эфир',
    collection: 'Сцены',
    live: true, // телефон в эфире, 24 кадра в секунду
    streaming: false,
    visible: true,
    nvenc: true,
    service: { streamServiceType: 'rtmp_common', streamServiceSettings: { service: 'Twitch', server: 'auto', key: KEY } },
    clock: 0, // сколько панель прождала, мс
    openMs: 1200, // сколько камера открывается после правки источника
    touchedAt: -1e9,
    hung: false,
    gpu: true,
    calls: [],
    fail: null,
  };
  const iniPath = (profile = obs.profile) => path.join(profiles, obs.dirs[profile], 'basic.ini');
  const flush = () => {
    if (obs.profile === TEMP_PROFILE) return;
    fs.mkdirSync(path.dirname(iniPath()), { recursive: true });
    const sections = {};
    for (const [key, value] of Object.entries(obs.params[obs.profile])) {
      const [s, n] = key.split('.');
      (sections[s] = sections[s] || []).push(`${n}=${value}`);
    }
    sections.General = [`Name=${obs.profile}`, ...(sections.General || [])];
    fs.writeFileSync(iniPath(), `\uFEFF${Object.entries(sections).map(([s, l]) => `[${s}]\r\n${l.join('\r\n')}`).join('\r\n\r\n')}\r\n`);
  };
  flush();
  const cur = () => obs.params[obs.profile];
  // Сразу после правки источника OBS ещё отдаёт прежний размер, потом — нулевой, пока не откроет.
  const opening = () => Object.keys(obs.inputs).length > 0 && obs.clock - obs.touchedAt < obs.openMs;
  const sized = (t) => (opening() && obs.clock > obs.touchedAt ? { ...t, sourceWidth: 0, sourceHeight: 0 } : { ...t });
  // Видео пересоздают, пока камера открывается, — настоящий OBS зависает и не отвечает.
  const resetVideo = () => { obs.hung = obs.hung || opening(); };
  // OBS убили посреди записи профиля: файл пуст, и OBS открыл профиль с настройками по
  // умолчанию — ту же папку, если она зовётся как профиль, а иначе новую.
  obs.crash = () => {
    const name = obs.profile;
    const dir = obs.dirs[name];
    fs.writeFileSync(iniPath(), '');
    if (dir !== name) {
      obs.params[dir] = {};
      obs.dirs[dir] = dir;
      obs.dirs[name] = `${dir}2`;
      fs.mkdirSync(path.dirname(iniPath()));
    }
    obs.params[name] = { 'Output.Mode': 'Simple', 'SimpleOutput.VBitrate': '6000', 'SimpleOutput.StreamEncoder': 'x264', 'Audio.SampleRate': '48000', 'Audio.ChannelSetup': 'Stereo' };
    fs.writeFileSync(iniPath(), `[General]\r\nName=${name}\r\n\r\n`);
  };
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
      parameterValue: cur()[`${s}.${n}`] ?? null, defaultParameterValue: `${s}.${n}` === 'SimpleOutput.StreamEncoder' && obs.nvenc ? 'nvenc' : null,
    }),
    SetProfileParameter: ({ parameterCategory: s, parameterName: n, parameterValue: v }) => {
      if (v === null) delete cur()[`${s}.${n}`]; else cur()[`${s}.${n}`] = v;
      flush();
    },
    CreateProfile: ({ profileName }) => {
      if (obs.params[profileName]) throw Object.assign(new Error(''), { code: 601 });
      resetVideo();
      obs.params[profileName] = { 'SimpleOutput.StreamEncoder': 'x264', 'AdvOut.Encoder': 'obs_x264', 'Audio.SampleRate': '48000', 'Audio.ChannelSetup': 'Stereo' };
      obs.profile = profileName;
    },
    SetCurrentProfile: ({ profileName }) => {
      const { 'General.Name': _, ...onDisk } = parseIni(fs.readFileSync(iniPath(profileName), 'utf8')); // профиль OBS читает с диска
      obs.params[profileName] = onDisk;
      assert.equal(cur()['Audio.SampleRate'], obs.params[profileName]['Audio.SampleRate'], 'OBS показал бы окно «Нужен перезапуск»');
      resetVideo();
      obs.profile = profileName;
      if (!obs.gpu && cur()['SimpleOutput.StreamEncoder'] === 'nvenc') cur()['SimpleOutput.StreamEncoder'] = 'x264';
      flush();
    },
    RemoveProfile: ({ profileName }) => { delete obs.params[profileName]; },
    GetVideoSettings: () => ({ ...obs.video }),
    SetVideoSettings: (v) => {
      if (obs.streaming) throw new Error('output active');
      resetVideo();
      Object.assign(obs.video, v);
      if (v.fpsNumerator) Object.assign(cur(), { 'Video.FPSType': '2', 'Video.FPSNum': String(v.fpsNumerator), 'Video.FPSDen': String(v.fpsDenominator) });
      flush();
    },
    GetStreamServiceSettings: () => obs.service,
    GetStreamStatus: () => ({ outputActive: obs.streaming, outputTotalFrames: 0 }),
    GetRecordStatus: () => ({ outputActive: false }),
    GetOutputList: () => ({ outputs: [{ outputActive: obs.streaming }] }),
    // Настоящий OBS ещё миг после RemoveScene отдаёт удалённую сцену в списке (ghosts — сколько раз).
    GetSceneList: () => {
      const ghosts = obs.ghosts.filter((g) => g.left > 0);
      ghosts.forEach((g) => { g.left -= 1; });
      return { scenes: [{ sceneName: obs.sceneName, sceneUuid: 'uuid-scene' }, ...obs.extraScenes, ...ghosts.map((g) => g.scene)] };
    },
    GetCurrentProgramScene: () => ({ currentProgramSceneName: obs.program }),
    GetSceneItemList: ({ sceneName }) => {
      if (sceneName !== obs.sceneName) {
        const scene = obs.extraScenes.find((x) => x.sceneName === sceneName);
        if (!scene) throw Object.assign(new Error(`No source was found by the name of \`${sceneName}\``), { code: 600 });
        return { sceneItems: scene.sceneItems.map((i) => ({ ...i })) };
      }
      return {
        sceneItems: [
          ...Object.keys(obs.inputs).map((sourceName, i) => ({ sourceName, inputKind: kindOf(sourceName), sceneItemId: i + 1, sceneItemIndex: obs.below.has(sourceName) ? -1 : i, sceneItemEnabled: !obs.hidden.has(sourceName), sceneItemTransform: i ? { ...TRANSFORM, ...obs.transforms[sourceName] } : sized(obs.transform) })),
          ...obs.layers.map(({ transform, ...l }) => ({ ...l, inputKind: null, isGroup: false, sceneItemTransform: { ...TRANSFORM, ...transform } })),
        ],
      };
    },
    GetInputKindList: () => ({ inputKinds: ['image_source', 'color_source_v3', 'text_gdiplus_v3', 'ffmpeg_source'] }),
    CreateScene: ({ sceneName }) => {
      if (obs.extraScenes.some((x) => x.sceneName === sceneName)) throw Object.assign(new Error(''), { code: 601 });
      obs.extraScenes.push({ sceneName, sceneUuid: `uuid-${sceneName}`, sceneItems: [] });
      return { sceneUuid: `uuid-${sceneName}` };
    },
    RemoveScene: ({ sceneName }) => {
      if (obs.ghostCalls) obs.ghosts.push({ scene: { sceneName, sceneUuid: `uuid-${sceneName}` }, left: obs.ghostCalls });
      obs.extraScenes = obs.extraScenes.filter((x) => x.sceneName !== sceneName);
      obs.layers = obs.layers.filter((l) => l.sourceName !== sceneName); // OBS убирает и вложенные копии
    },
    CreateInput: ({ sceneName, inputName, inputKind, inputSettings }) => {
      if (obs.inputs[inputName] || obs.other[inputName]) throw Object.assign(new Error(''), { code: 601 });
      obs.other[inputName] = { kind: inputKind, settings: inputSettings };
      const scene = obs.extraScenes.find((x) => x.sceneName === sceneName);
      const sceneItemId = scene.sceneItems.length + 1;
      scene.sceneItems.push({ sourceName: inputName, inputKind, sceneItemId, sceneItemIndex: sceneItemId - 1, sceneItemEnabled: true, sceneItemTransform: TRANSFORM });
      return { inputUuid: `uuid-${inputName}`, sceneItemId };
    },
    RemoveInput: ({ inputName }) => {
      delete obs.other[inputName];
      for (const scene of obs.extraScenes) scene.sceneItems = scene.sceneItems.filter((i) => i.sourceName !== inputName);
    },
    CreateSceneItem: ({ sceneName, sourceName, sceneItemEnabled = true }) => {
      const into = obs.extraScenes.find((x) => x.sceneName === sceneName);
      if (into) { // чужой источник с тем же именем — в свою заставку
        const sceneItemId = into.sceneItems.length + 1;
        into.sceneItems.push({ sourceName, inputKind: obs.other[sourceName].kind, sceneItemId, sceneItemIndex: sceneItemId - 1, sceneItemEnabled: true, sceneItemTransform: TRANSFORM });
        return { sceneItemId };
      }
      assert.equal(sceneName, obs.sceneName, 'кладём только под камеру');
      assert.ok(obs.extraScenes.some((x) => x.sceneName === sourceName), 'кладём сцену, а не что попало');
      const sceneItemId = 100 + obs.layers.length;
      obs.layers.push({ sourceName, sourceUuid: `uuid-${sourceName}`, sceneItemId, sceneItemIndex: 99, sceneItemEnabled });
      return { sceneItemId };
    },
    // Индекс камеры — 0. Как в OBS: слой сверху, поставленный на её место, оказывается под ней,
    // а тот, что уже был под ней, — над ней.
    SetSceneItemIndex: ({ sceneItemId, sceneItemIndex }) => {
      const layer = obs.layers.find((l) => l.sceneItemId === sceneItemId);
      layer.sceneItemIndex = sceneItemIndex + (layer.sceneItemIndex < sceneItemIndex ? 0.5 : -0.5);
    },
    SetSceneItemEnabled: ({ sceneItemId, sceneItemEnabled }) => {
      const layer = obs.layers.find((l) => l.sceneItemId === sceneItemId);
      assert.ok(layer.sceneItemIndex < 0, 'слой включается, только когда уже лежит под камерой');
      layer.sceneItemEnabled = sceneItemEnabled;
    },
    RemoveSceneItem: ({ sceneItemId }) => { obs.layers = obs.layers.filter((l) => l.sceneItemId !== sceneItemId); },
    GetInputDefaultSettings: () => ({ defaultInputSettings: DEFAULTS }),
    GetInputList: ({ inputKind }) => ({
      inputs: [
        ...Object.keys(obs.inputs).map((inputName) => ({ inputName, inputUuid: uuidOf(inputName), inputKind: kindOf(inputName), unversionedInputKind: kindOf(inputName) })),
        ...Object.entries(obs.other).map(([inputName, x]) => ({ inputName, inputUuid: `uuid-${inputName}`, inputKind: x.kind, unversionedInputKind: x.kind.replace(/_v\d+$/, '') })),
      ].filter((x) => !inputKind || x.inputKind === inputKind),
    }),
    GetInputSettings: ({ inputName }) => {
      if (!obs.inputs[inputName]) throw new Error('нет такого источника');
      return { inputSettings: { ...obs.inputs[inputName] } };
    },
    SetInputSettings: ({ inputName, inputSettings, overlay }) => {
      obs.inputs[inputName] = { ...(overlay ? obs.inputs[inputName] : {}), ...inputSettings };
      obs.touchedAt = obs.clock;
    },
    GetSourceActive: () => ({ videoActive: obs.visible }),
    GetSceneItemTransform: ({ sceneName }) => {
      if (sceneName !== obs.sceneName) throw new Error('нет такой сцены');
      return { sceneItemTransform: sized(obs.transform) };
    },
    SetSceneItemTransform: ({ sceneName, sceneItemId, sceneItemTransform: v }) => {
      assert.ok(!('boundsWidth' in v) || v.boundsWidth >= 1, 'OBS не принимает нулевую рамку');
      const layer = obs.layers.find((l) => l.sceneItemId === sceneItemId);
      if (layer) layer.transform = { ...layer.transform, ...v };
      else if (sceneName === obs.sceneName) Object.assign(obs.transform, v);
    },
  };
  obs.call = async (type, data = {}) => {
    obs.calls.push(type);
    if (obs.fail === type) throw new Error('OBS молчит');
    assert.ok(handlers[type], `неизвестный запрос ${type}`);
    const answer = handlers[type](data) || {};
    if (obs.hung) throw Object.assign(new Error(`OBS не ответил на ${type} за 20 с`), { noAnswer: true });
    return answer;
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
    wait: async (ms) => { obs.clock += ms; },
    now: () => START + obs.clock,
    ...extra,
  });
  // Всё, что видит человек в настройках; нулевые рамки без закрепления ничего не значат.
  obs.look = () => {
    const { boundsWidth, boundsHeight, ...transform } = obs.transform;
    return JSON.parse(JSON.stringify({
      params: obs.params, video: obs.video, inputs: obs.inputs, transform, layers: obs.layers, scenes: obs.extraScenes, other: obs.other,
      file: fs.existsSync(obs.encoderPath) ? fs.readFileSync(obs.encoderPath, 'utf8') : null,
    }));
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
  assert.deepEqual(ids(view), ['fps', 'bitrate', 'encoder', 'source:Камера', 'full:Камера', 'layer:Камера']);
  assert.ok(obs.calls.every((c) => c.startsWith('Get')), obs.calls.filter((c) => !c.startsWith('Get')).join());
  assert.equal(fs.existsSync(obs.statePath), false);
});

test('исправить всё → перезапуск панели → вернуть: ровно как было', async (t) => {
  const obs = measured(fakeObs(t));
  const before = obs.look();
  const fixed = await obs.open().fix('all');
  assert.deepEqual(fixed.result, { action: 'fix', done: 6, failed: [], later: 0, busy: null });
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
  // Заглушка ложится и в эфире: под живой камерой её не видно.
  assert.deepEqual([view.result.done, view.result.later, view.result.busy], [1, 5, 'stream']);
  const camera = ({ layers, scenes, other, ...rest }) => rest;
  assert.deepEqual(camera(obs.look()), camera(before));
  assert.equal(obs.layers.length, 1);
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
  const picture = obs.open({ getStreams: async () => ['cam', 'cam_enh'].map((name) => ({ name, cid: name })) });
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

// --- Камера открывается, OBS замирает или падает ---
test('камера ещё открывается — профиль, частоту и размер не трогаем, источники правим последними', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  obs.touchedAt = obs.clock; // телефон только что вышел в эфир
  for (let i = 0; i < 3; i += 1) {
    for (const press of ['fix', 'restore']) {
      obs.calls = [];
      const view = press === 'fix' ? await picture.fix('all') : await picture.restore();
      assert.equal(obs.hung, false, `${press} ${i}`);
      assert.deepEqual(view.result.failed, []);
      assert.equal(obs.calls.filter((c) => /^(Set|Create|Remove)/.test(c)).pop(), 'SetInputSettings', press);
    }
  }
});

test('ждём камеру не дольше 6 секунд, говорим об этом, а без эфира не ждём', async (t) => {
  const obs = fakeObs(t);
  obs.openMs = 1e9; // ссылка битая: эфир есть, а картинки в OBS не будет
  obs.touchedAt = obs.clock - 1;
  const steps = [];
  const picture = obs.open({ wait: async (ms) => { obs.clock += ms; steps.push(picture.step()); } });
  await picture.fix(['source:Камера']);
  assert.ok(obs.clock > 5000 && obs.clock < 7000, String(obs.clock));
  assert.match(steps[0], /Жду, пока OBS откроет камеру «Камера»/);
  assert.equal(picture.step(), null);
  obs.live = false;
  obs.clock = 0;
  await picture.restore();
  assert.ok(obs.clock < 1000, String(obs.clock));
});

test('кодер прежний — профиль не меняем', async (t) => {
  // Простой режим, свой сервер: ключевой кадр OBS возьмёт сам, а вот убрать его — только новым кодером.
  const own = measured(fakeObs(t));
  own.nvenc = false;
  own.service = { streamServiceType: 'rtmp_custom', streamServiceSettings: { server: 'rtmp://192.168.1.5/live' } };
  const before = own.look();
  await own.open().fix('all');
  assert.equal(own.params['Мой профиль']['SimpleOutput.x264Settings'], 'keyint=48');
  assert.ok(!own.calls.includes('CreateProfile'));
  await own.open().restore();
  assert.ok(own.calls.includes('CreateProfile'));
  assert.deepEqual(own.look(), before);
  // Расширенный: в файле поменялись числа, но ничего не добавилось — новый кодер не нужен и для возврата.
  const adv = measured(fakeObs(t, { params: { 'Output.Mode': 'Advanced' } }));
  adv.nvenc = false;
  fs.writeFileSync(adv.encoderPath, '{"bitrate":2500,"rate_control":"CBR","keyint_sec":2}');
  await adv.open().fix('all');
  await adv.open().restore();
  assert.equal(fs.readFileSync(adv.encoderPath, 'utf8'), '{"bitrate":2500,"rate_control":"CBR","keyint_sec":2}');
  assert.ok(!adv.calls.includes('CreateProfile'));
});

// OBS замер на запросе к одной настройке: ответа нет, а выполнит он его, только когда оживёт.
function freezeOn(obs, name) {
  let late = null;
  const obsCall = async (type, data) => {
    if (type !== 'SetProfileParameter' || data.parameterName !== name || data.parameterValue === null || late) return obs.call(type, data);
    late = () => obs.call(type, data);
    throw Object.assign(new Error(`OBS не ответил на ${type} за 20 с`), { noAnswer: true });
  };
  return { obsCall, wakeUp: () => late() };
}

test('OBS не ответил, а потом всё-таки выполнил — прежнее значение не забыто', async (t) => {
  const obs = measured(fakeObs(t, { params: { 'Output.Mode': 'Advanced' } }));
  const before = obs.look();
  const { obsCall, wakeUp } = freezeOn(obs, 'Encoder');
  const picture = obs.open({ obsCall });
  const view = await picture.fix('all');
  assert.ok(view.result.failed.some((f) => /не ответил/.test(f.error)));
  assert.ok(!obs.calls.includes('SetInputSettings')); // OBS молчит — остальным его не мучаем
  // Нажали «Вернуть», пока OBS ещё не выполнил: рано решать, что возвращать нечего.
  const early = await picture.restore();
  assert.ok(early.result.later > 0 && early.saved.some((s) => s.label === 'Кто сжимает видео'));
  await wakeUp();
  assert.equal(obs.params['Мой профиль']['AdvOut.Encoder'], 'obs_nvenc_h264_tex');
  const back = await obs.open().restore();
  assert.deepEqual([back.result.failed, back.saved], [[], []]);
  assert.deepEqual(obs.look(), before);
});

test('OBS замер, пока открыт служебный профиль, — прежний кодер помним, метку за собой убираем', async (t) => {
  const obs = measured(fakeObs(t, { params: { 'Output.Mode': 'Advanced' } }));
  const before = obs.look();
  for (const stuck of [() => obs.profile === TEMP_PROFILE, (data) => data.parameterName === 'BondcastCheck' && data.parameterValue]) {
    let late = null;
    const obsCall = async (type, data) => {
      if (type === 'SetProfileParameter' && !late && stuck(data)) {
        late = () => obs.call(type, data);
        throw Object.assign(new Error('OBS не ответил'), { noAnswer: true });
      }
      // Ожил: запоздалый запрос OBS выполняет раньше новых.
      const run = late;
      if (late) late = () => {};
      if (run) await run();
      return obs.call(type, data);
    };
    await obs.open({ obsCall }).fix('all');
    const { result, saved } = await obs.open({ now: () => START + 20000 }).restore();
    assert.deepEqual([result.failed, saved.filter((s) => s.label !== 'Настройки кодера')], [[], []]);
    obs.touchedAt = -1e9;
    assert.deepEqual(obs.look(), before);
    fs.writeFileSync(obs.statePath, JSON.stringify({ uplink: { mbps: 20, at: START } }));
  }
});

test('OBS не ответил и не выполнил — запись уходит, но не сразу и не вместе с прежней', async (t) => {
  const obs = measured(fakeObs(t));
  let time = Date.now();
  const { obsCall } = freezeOn(obs, 'VBitrate');
  const picture = obs.open({ obsCall, now: () => time });
  await picture.fix(['bitrate']);
  time += 5000;
  assert.equal((await picture.view()).saved.length, 1);
  time += 11000;
  assert.deepEqual((await picture.view()).saved, []);
  // Своя прежняя правка (2500 → 4700) новой неудачной не теряется.
  const twice = measured(fakeObs(t));
  let mbps = 7;
  const first = twice.open({ measureUplink: async () => mbps, getStreams: async () => [] });
  await first.measure();
  await first.fix(['bitrate']);
  const frozen = freezeOn(twice, 'VBitrate');
  mbps = 20;
  const second = twice.open({ obsCall: frozen.obsCall, measureUplink: async () => mbps, getStreams: async () => [], now: () => time });
  await second.measure();
  await second.fix(['bitrate']);
  time += 11000;
  const { saved } = await second.view();
  assert.deepEqual(saved.map((s) => [s.from, s.to, s.mine]), [['2500', '4700', null]]);
  await second.restore();
  assert.equal(twice.params['Мой профиль']['SimpleOutput.VBitrate'], '2500');
});

test('возврат частоты оборвали посередине — следующий доводит до конца', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  await obs.open().fix(['fps']);
  const obsCall = async (type, data) => {
    if (type === 'SetProfileParameter') throw new Error('панель остановили');
    return obs.call(type, data);
  };
  await obs.open({ obsCall }).restore();
  assert.equal(obs.params['Мой профиль']['Video.FPSType'], '2');
  const view = await obs.open().restore();
  assert.deepEqual([view.result.failed, view.saved], [[], []]);
  assert.deepEqual(obs.look(), before);
});

for (const dir of ['Мой_профиль', 'Мой профиль']) test(`OBS убили посреди записи профиля в папке «${dir}» — возвращаем из копии, ключ не трогаем`, async (t) => {
  const obs = measured(fakeObs(t));
  const before = obs.look();
  if (dir !== obs.dirs[obs.profile]) {
    fs.renameSync(path.dirname(obs.encoderPath), path.join(obs.profiles, dir));
    obs.encoderPath = path.join(obs.profiles, dir, 'streamEncoder.json');
    obs.dirs[obs.profile] = dir;
  }
  const folder = path.dirname(obs.encoderPath);
  fs.writeFileSync(path.join(folder, 'service.json'), KEY);
  await obs.open().fix('all');
  await obs.open().restore().catch(() => {}); // копия всегда от последней правки
  await obs.open().fix('all');
  assert.deepEqual(fs.readdirSync(folder).sort(), ['basic.ini', 'basic.ini.bondcast', 'service.json']);
  obs.crash();
  const picture = obs.open();
  const now = obs.look();
  assert.equal((await picture.view()).emptied, 'Мой профиль');
  for (const press of ['restore', 'fix', 'keepMine', 'forgetLost']) assert.equal((await picture[press]('all')).emptied, 'Мой профиль', press);
  assert.deepEqual(obs.look(), now); // новый пустой профиль не правим
  const view = await picture.revive();
  // Своя папка — OBS зовёт профиль, как и её; имя «Мой профиль» уже занял новый, пустой.
  assert.deepEqual([view.result.name, obs.profile], [dir, dir]);
  assert.equal(view.emptied, undefined);
  assert.equal(obs.params[obs.profile]['SimpleOutput.VBitrate'], '2500'); // копия — до последней правки
  assert.equal(fs.readFileSync(path.join(folder, 'service.json'), 'utf8'), KEY);
  obs.video.fpsNumerator = 30; // частоту OBS берёт из профиля сам
  const back = await picture.restore();
  assert.deepEqual([back.result.failed, back.result.mine, back.saved], [[], 0, []]);
  assert.deepEqual(obs.params[obs.profile], before.params['Мой профиль']);
});

test('копия не нужна — «Не нужно» убирает вопрос', async (t) => {
  const obs = measured(fakeObs(t));
  await obs.open().fix(['bitrate']);
  obs.crash();
  const view = await obs.open().dropCopy();
  assert.equal(view.emptied, undefined);
  assert.ok(view.summary);
});

test('служебный профиль остался от убитого OBS — кодер всё равно меняется', async (t) => {
  const obs = fakeObs(t);
  obs.params[TEMP_PROFILE] = {};
  const view = await obs.open().fix(['encoder']);
  assert.deepEqual(view.result.failed, []);
  assert.deepEqual(Object.keys(obs.params), ['Мой профиль']);
});

test('камера ещё не показала картинку — так и говорим, а «Исправить всё» её дожидается', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  assert.deepEqual((await picture.view()).opening, []);
  obs.touchedAt = obs.clock - 1;
  const view = await picture.view();
  assert.deepEqual([view.opening, ids(view).includes('full:Камера')], [['Камера'], false]);
  await picture.fix('all');
  assert.equal(obs.transform.boundsWidth, 1920);
});

test('открыли профиль с другим холстом — положение камеры пересчитал OBS, а не человек', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix(['full:Камера']);
  Object.assign(obs.video, { baseWidth: 1280, baseHeight: 800 }); // так пересчитал настоящий OBS 32.2
  Object.assign(obs.transform, { positionX: -71, positionY: 0, boundsWidth: 1422, boundsHeight: 800, scaleX: 0.74, scaleY: 0.74 });
  const view = await picture.restore();
  assert.deepEqual([view.result.mine, view.result.done, view.saved], [0, 1, []]);
  assert.equal(obs.transform.boundsType, 'OBS_BOUNDS_NONE');
  assert.ok(Math.abs(obs.transform.positionX + 71) < 1, String(obs.transform.positionX));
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

test('заглушка под камерой: своя сцена, слой под камерой, «Вернуть» убирает всё', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  const picture = obs.open();
  let view = await picture.fix(['layer:Камера']);
  assert.deepEqual(view.result.failed, []);
  assert.deepEqual(obs.extraScenes.map((x) => [x.sceneName, x.sceneItems.map((i) => i.inputKind)]), [['Bondcast - нет связи', ['color_source_v3', 'text_gdiplus_v3']]]);
  assert.equal(obs.other['Bondcast - нет связи: надпись'].settings.text, 'Скоро вернусь');
  assert.equal(obs.other['Bondcast - нет связи: фон'].settings.color, 0xFF000000); // как пустой холст
  const [layer] = obs.layers;
  assert.deepEqual([layer.sourceName, layer.sceneItemEnabled, layer.sceneItemIndex < 0], ['Bondcast - нет связи', true, true]);
  // Камера 1280×720 в углу — и заглушка там же, а не на весь экран: растянуть не просили.
  assert.deepEqual([layer.transform.positionX, layer.transform.boundsWidth, layer.transform.boundsHeight], [0, 1280, 720]);
  assert.ok(!ids(view).includes('layer:Камера'));
  assert.ok(ids(view).includes('full:Камера')); // своя заглушка не мешает растянуть камеру
  assert.deepEqual(view.saved.map((s) => [s.label, s.from, s.to]), [['Сцена «Bondcast - нет связи»', 'нет', 'есть'], ['Заглушка под камерой в сцене «Эфир»', 'нет', 'есть']]);
  await picture.fix(['layer:Камера']); // второе нажатие не кладёт вторую
  assert.equal(obs.layers.length, 1);
  view = await picture.fix(['full:Камера']); // камеру растянули — заглушка следом
  assert.deepEqual([layer.transform.boundsWidth, layer.transform.boundsHeight, obs.transform.boundsWidth], [1920, 1080, 1920]);
  assert.ok(!ids(view).includes('layer:Камера'));
  const back = await obs.open().restore();
  assert.deepEqual([back.result.done, back.result.failed], [3, []]);
  assert.deepEqual(obs.look(), before);
});

test('в эфире: «растянуть» ждёт, а заглушка ложится ровно под камеру, какой она есть', async (t) => {
  const obs = measured(fakeObs(t));
  obs.streaming = true;
  const before = obs.look();
  const picture = obs.open();
  let view = await picture.fix('all');
  assert.deepEqual([view.result.done, view.result.failed, ids(view).includes('full:Камера')], [1, [], true]);
  const [layer] = obs.layers;
  assert.deepEqual([obs.transform.boundsType, layer.transform.boundsWidth, layer.transform.boundsHeight], ['OBS_BOUNDS_NONE', 1280, 720]);
  obs.streaming = false;
  view = await picture.fix('all');
  assert.deepEqual([layer.transform.boundsWidth, layer.transform.boundsHeight], [1920, 1080]);
  await picture.restore();
  assert.deepEqual(obs.look(), before);
});

test('камеру убирают из переименованной сцены — заглушка под ней уходит тоже', async (t) => {
  const obs = fakeObs(t);
  const picture = obs.open();
  await picture.fix(['layer:Камера']);
  assert.equal(obs.layers.length, 1);
  obs.sceneName = 'Улица';
  const itemId = Object.keys(obs.inputs).indexOf('Камера') + 1;
  await picture.dropTraces({ scene: 'Улица', sceneUuid: 'uuid-scene', itemId, inputUuid: null, layerOnly: true });
  assert.equal(obs.layers.length, 0);
});

test('«Вернуть»: OBS ещё миг показывает удалённую сцену — ответ без ошибки', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  await obs.open().fix(['layer:Камера']);
  obs.ghostCalls = 3;
  const back = await obs.open().restore();
  assert.deepEqual([back.result.done, back.result.failed, back.saved], [2, [], []]);
  assert.deepEqual(obs.look(), { ...before, layers: [], scenes: [] });
});

test('заглушка из «Заглушки при обрыве»: берём, если в ней только картинки', async (t) => {
  const pinned = { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 };
  for (const [kind, used, transform] of [['image_source', 'Отошёл', pinned], ['ffmpeg_source', 'Bondcast - нет связи', pinned], ['wasapi_input_capture', 'Bondcast - нет связи', pinned], ['image_source', 'Bondcast - нет связи', {}]]) {
    const obs = fakeObs(t);
    Object.assign(obs.transform, transform); // размер камеры не закреплён — своя картинка выглянула бы из-под неё
    obs.extraScenes = [{ sceneName: 'Отошёл', sceneUuid: 'uuid-Отошёл', sceneItems: [{ sourceName: 'Картинка', inputKind: kind, sceneItemId: 1, sceneItemIndex: 0, sceneItemEnabled: true, sceneItemTransform: TRANSFORM }] }];
    const picture = obs.open({ getFallbackScene: () => 'Отошёл' });
    const item = (await picture.view()).items.find((i) => i.id === 'layer:Камера');
    assert.equal(/«Отошёл»/.test(item.then), used === 'Отошёл', kind); // звук или ролик играл бы под камерой весь эфир
    await picture.fix(['layer:Камера']);
    assert.deepEqual(obs.layers.map((l) => l.sourceName), [used], kind);
    await picture.restore();
    assert.deepEqual([obs.layers, obs.extraScenes.map((x) => x.sceneName)], [[], ['Отошёл']], kind); // чужую сцену не удаляем
  }
});

test('заглушку убрали из OBS между проверкой и правкой — кладём свою', async (t) => {
  const obs = fakeObs(t);
  Object.assign(obs.transform, { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 });
  obs.extraScenes = [{ sceneName: 'Отошёл', sceneUuid: 'uuid-Отошёл', sceneItems: [{ sourceName: 'Картинка', inputKind: 'image_source', sceneItemId: 1, sceneItemIndex: 0, sceneItemEnabled: true, sceneItemTransform: TRANSFORM }] }];
  let gone = false;
  const picture = obs.open({
    getFallbackScene: () => 'Отошёл',
    obsCall: (type, data) => {
      if (type === 'GetVideoSettings' && !gone) { // снимок уже прочитал сцены
        gone = true;
        obs.extraScenes = [];
      }
      return obs.call(type, data);
    },
  });
  const view = await picture.fix(['layer:Камера']);
  assert.deepEqual(view.result.failed, []);
  assert.deepEqual(obs.layers.map((l) => l.sourceName), ['Bondcast - нет связи']);
});

test('свою заставку не удаляем, пока она нужна переключателю или лежит в чужой сцене', async (t) => {
  const obs = fakeObs(t);
  let fallback = null;
  const picture = obs.open({ getFallbackScene: () => fallback });
  await picture.fix(['layer:Камера']);
  fallback = 'Bondcast - нет связи'; // человек выбрал её и в «Заглушке при обрыве»
  let back = await picture.restore();
  assert.deepEqual(obs.layers, []);
  assert.match(back.result.failed.map((f) => f.error).join(), /переключатель/);
  assert.deepEqual(back.saved.map((s) => s.label), ['Сцена «Bondcast - нет связи»']);
  fallback = null;
  back = await picture.restore();
  assert.deepEqual([back.result.failed, obs.extraScenes], [[], []]);
});

test('сорвалось посередине — слой не ложится поверх камеры; повтор доделывает тот же слой', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  let refuse = 1;
  const picture = obs.open({ obsCall: (type, data) => (type === 'SetSceneItemIndex' && refuse-- > 0 ? Promise.reject(new Error('OBS отказал')) : obs.call(type, data)) });
  let view = await picture.fix(['layer:Камера']);
  assert.equal(view.result.failed.length, 1);
  assert.deepEqual(obs.layers.map((l) => l.sceneItemEnabled), [false]); // скрыт: зритель видит камеру
  assert.ok(ids(view).includes('layer:Камера')); // скрытая заглушка не в счёт — предлагаем снова
  view = await picture.fix(['layer:Камера']);
  assert.deepEqual([view.result.failed, obs.layers.map((l) => [l.sceneItemId, l.sceneItemEnabled, l.sceneItemIndex < 0])], [[], [[100, true, true]]]);
  const back = await obs.open().restore();
  assert.deepEqual(back.result.failed, []);
  assert.deepEqual(obs.look(), before);
});

test('сорвалось, когда слой уже под камерой, — повтор не поднимает его над ней', async (t) => {
  const obs = fakeObs(t);
  let refuse = 1;
  const picture = obs.open({
    obsCall: (type, data) => (type === 'SetSceneItemTransform' && data.sceneItemId === 100 && refuse-- > 0 ? Promise.reject(new Error('OBS отказал')) : obs.call(type, data)),
  });
  await picture.fix(['layer:Камера']);
  const view = await picture.fix(['layer:Камера']);
  assert.deepEqual([view.result.failed, obs.layers.map((l) => [l.sceneItemEnabled, l.sceneItemIndex < 0])], [[], [[true, true]]]);
});

test('«Вернуть»: слой не убрался — он идёт за камерой обратно в угол', async (t) => {
  const obs = fakeObs(t);
  await obs.open().fix(['layer:Камера', 'full:Камера']);
  assert.equal(obs.layers[0].transform.boundsWidth, 1920);
  let refuse = 1;
  const back = await obs.open({ obsCall: (type, data) => (type === 'RemoveSceneItem' && refuse-- > 0 ? Promise.reject(new Error('OBS отказал')) : obs.call(type, data)) }).restore();
  assert.equal(back.result.failed.length, 2); // слой, а с ним и сцена под ним
  assert.deepEqual([obs.transform.boundsType, obs.layers[0].transform.boundsWidth], ['OBS_BOUNDS_NONE', 1280]);
});

test('сорвалось посередине — «Вернуть» убирает скрытый слой', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  const picture = obs.open({ obsCall: (type, data) => (type === 'SetSceneItemIndex' ? Promise.reject(new Error('OBS отказал')) : obs.call(type, data)) });
  await picture.fix(['layer:Камера']);
  await obs.open().restore();
  assert.deepEqual(obs.look(), before);
});

test('свою заставку не удаляем, пока она в эфире или лежит в другой сцене', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  await obs.open().fix(['layer:Камера']);
  obs.program = 'Bondcast - нет связи';
  let back = await obs.open().restore();
  assert.match(back.result.failed.map((f) => f.error).join(), /в эфире/);
  assert.deepEqual(obs.extraScenes.map((x) => x.sceneName), ['Bondcast - нет связи']);
  obs.program = 'Эфир';
  obs.extraScenes.push({ sceneName: 'Другая', sceneUuid: 'uuid-Другая', sceneItems: [{ sourceName: 'Bondcast - нет связи', inputKind: null, sceneItemId: 1, sceneItemIndex: 0, sceneItemEnabled: true, sceneItemTransform: TRANSFORM }] });
  back = await obs.open().restore();
  assert.match(back.result.failed.map((f) => f.error).join(), /лежит в сцене «Другая»/);
  obs.extraScenes = obs.extraScenes.filter((x) => x.sceneName !== 'Другая');
  back = await obs.open().restore();
  assert.deepEqual(back.result.failed, []);
  assert.deepEqual(obs.look(), before);
});

test('чужой источник с именем заставки остаётся, одна заставка на все нажатия', async (t) => {
  const obs = fakeObs(t);
  obs.other['Bondcast - нет связи: фон'] = { kind: 'image_source', settings: { file: 'мой.png' } };
  const before = obs.look();
  const picture = obs.open();
  await picture.fix(['layer:Камера']);
  assert.deepEqual(obs.extraScenes[0].sceneItems.map((i) => i.sourceName), ['Bondcast - нет связи: фон', 'Bondcast - нет связи: надпись']);
  obs.layers = []; // слой убрали руками, сцена осталась
  const view = await picture.fix(['layer:Камера']);
  assert.deepEqual([view.result.failed, obs.extraScenes.length, obs.layers.length], [[], 1, 1]); // вторую сцену не заводим
  await obs.open().restore();
  assert.deepEqual(obs.look(), before); // чужой «фон» на месте
});

test('в эфире «Вернуть» убирает заглушку со сцены, которой сейчас нет на экране', async (t) => {
  const obs = fakeObs(t);
  const before = obs.look();
  await obs.open().fix(['layer:Камера']);
  obs.streaming = true;
  obs.program = 'Другая';
  obs.visible = false;
  const back = await obs.open().restore();
  assert.deepEqual([back.result.done, back.result.failed], [2, []]);
  assert.deepEqual(obs.look(), before);
});

test('под камерой: закрывает только картинка во всё её место и не убранная «глазиком»', async (t) => {
  for (const [what, transform, hidden, offered] of [
    ['фон на весь экран', { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 }, false, false],
    ['тот же фон, убран', { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 }, true, true],
    ['логотип в углу', { positionX: 1700, positionY: 900, scaleX: 0.1, scaleY: 0.1 }, false, true],
    ['размер неизвестен', { rotation: 30 }, false, false],
  ]) {
    const obs = fakeObs(t);
    obs.inputs['Фон'] = {};
    obs.kinds['Фон'] = 'image_source';
    obs.below.add('Фон');
    obs.transforms['Фон'] = transform;
    if (hidden) obs.hidden.add('Фон');
    assert.equal(ids(await obs.open().view()).includes('layer:Камера'), offered, what);
  }
});

test('сцена с камерой вложена в другую, а там под ней фон — заглушка не нужна', async (t) => {
  const obs = fakeObs(t);
  const nest = (under) => [{ sceneName: 'Общая', sceneUuid: 'uuid-Общая', sceneItems: [
    ...(under ? [{ sourceName: 'Фон', inputKind: 'image_source', sceneItemId: 1, sceneItemIndex: 0, sceneItemEnabled: true, sceneItemTransform: TRANSFORM }] : []),
    { sourceName: 'Эфир', inputKind: null, sceneItemId: 2, sceneItemIndex: 1, sceneItemEnabled: true, sceneItemTransform: TRANSFORM },
  ] }];
  obs.extraScenes = nest(true);
  assert.ok(!ids(await obs.open().view()).includes('layer:Камера'));
  obs.extraScenes = nest(false);
  assert.ok(ids(await obs.open().view()).includes('layer:Камера'));
});

test('заглушку убрали руками — возвращать нечего', async (t) => {
  const obs = fakeObs(t);
  await obs.open().fix(['layer:Камера']);
  obs.layers = [];
  const back = await obs.open().restore();
  assert.deepEqual(back.result.failed, []);
  assert.equal(back.result.done, 1); // осталась только своя сцена
  assert.deepEqual([back.saved, obs.extraScenes], [[], []]);
});
