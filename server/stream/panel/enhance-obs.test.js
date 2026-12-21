const test = require('node:test');
const assert = require('node:assert');
const {
  enhanceOptions, enhanceEnv, parseWorkerLog, obsTarget, workerSummary, streamUrlRe, createEnhanceObs, FALLBACK_AFTER_MS,
} = require('./enhance-obs');

test('настройки: только цель и плавность, старые значения — как авто', () => {
  assert.deepEqual(enhanceOptions({}), { target: 'auto', smooth: false });
  for (const target of ['same', '1080', 'auto', 'мусор', undefined]) {
    assert.equal(enhanceOptions({ target }).target, 'auto', String(target));
  }
  assert.deepEqual(enhanceOptions({ target: '2160', smooth: true, style: 'sharp', clean: 1, preclean: true }), { target: '2160', smooth: true });
  assert.equal(enhanceOptions({ smooth: 'true' }).smooth, false);
});

test('лог воркера: последнее STATE или STATS и ошибка', () => {
  const log = [
    '2026-12-21 10:41:05,999 INFO STATE state=pass in=1920x1080 out=0x0',
    '2026-12-21 10:41:28,707 INFO STATE state=enhance in=1280x720 out=1920x1080',
    '2026-12-21 10:41:33,192 INFO STATS state=enhance fps=24.0 in=1280x720 out=1920x1080 mode=vsr gpu_ms=3.9 frame_ms=4.0 lag_ms=48',
  ].join('\n');
  const r = parseWorkerLog(log);
  assert.equal(r.state, 'enhance');
  assert.deepEqual([r.inWidth, r.inHeight, r.outWidth, r.outHeight], [1280, 720, 1920, 1080]);
  assert.deepEqual(r.stats, { fps: 24, mode: 'vsr', gpuMs: 3.9, frameMs: 4, lagMs: 48 });
  assert.equal(r.lastError, null);

  const after = parseWorkerLog(`${log}\n2026-12-21 10:41:52,102 INFO STATE state=hold in=1920x1080 out=1920x1080`);
  assert.equal(after.state, 'hold');
  assert.equal(after.stats.fps, 24); // цифры — от последней STATS

  const err = parseWorkerLog(`${log}\n2026-12-21 10:42:00,000 ERROR сессия упала: boom`);
  assert.match(err.lastError, /сессия упала: boom/);
  assert.equal(parseWorkerLog('').state, null);
  // Старый воркер (без state=) — состояния нет: панель всё равно просит обновить образ.
  assert.equal(parseWorkerLog('x INFO STATS fps=24.0 in=1280x720 out=1920x1080 mode=HIGH gpu_ms=2 frame_ms=3 lag_ms=1').state, null);
});

test('куда смотреть OBS', () => {
  // 720p — улучшенный поток есть: переключаем; уже переключён — не трогаем.
  assert.equal(obsTarget({ state: 'enhance', enhLive: true, sourceLive: true, pointed: false }), 'enh');
  assert.equal(obsTarget({ state: 'enhance', enhLive: true, sourceLive: true, pointed: true }), null);
  // Воркер только открыл выход, SRS его ещё не показал — ждём.
  assert.equal(obsTarget({ state: 'enhance', enhLive: false, sourceLive: true, pointed: false }), null);
  // 1080p — ничего не трогаем, OBS и так на исходном.
  assert.equal(obsTarget({ state: 'pass', enhLive: false, sourceLive: true, pointed: false }), null);
  // Вернулся 1080p или видеокарта не успевает — назад сразу, выход ещё жив (передышка).
  for (const state of ['hold', 'pass', 'slow']) {
    assert.equal(obsTarget({ state, enhLive: true, sourceLive: true, pointed: true }), 'source', state);
  }
  // Воркер молча пропал: ждём FALLBACK_AFTER_MS, только при живом исходном.
  assert.equal(obsTarget({ state: 'wait', enhLive: false, sourceLive: true, pointed: true, missingMs: 1000 }), null);
  assert.equal(obsTarget({ state: 'wait', enhLive: false, sourceLive: true, pointed: true, missingMs: FALLBACK_AFTER_MS }), 'source');
  assert.equal(obsTarget({ state: null, enhLive: false, sourceLive: false, pointed: true, missingMs: 60000 }), null);
});

test('строка состояния для новичка', () => {
  assert.equal(workerSummary('pass'), 'pass');
  assert.equal(workerSummary('hold'), 'pass');
  assert.equal(workerSummary('enhance'), 'enhance');
  assert.equal(workerSummary('slow'), 'slow');
  assert.equal(workerSummary('wait'), null);
  assert.equal(workerSummary(null), null);
});

test('ссылка на поток: FLV, HLS, SRT — и не задевает чужие', () => {
  const re = streamUrlRe('test');
  assert.ok(re.test('http://127.0.0.1:8080/live/test.flv'));
  assert.ok(re.test('http://h/live/test.m3u8'));
  assert.ok(re.test('srt://h:10080?streamid=#!::r=live/test,m=request'));
  assert.ok(!re.test('http://h/live/test_enh.flv'));
  assert.ok(!re.test('http://h/live/test2.flv'));
});

// Маленький OBS в памяти: медиаисточник без кадра (только что сменили ссылку) — нулевой
// ширины, как настоящий OBS 32.2.1; кадр приходит через frameAfter опросов.
function fakeObs({ frameAfter = 2, failOn = null } = {}) {
  const inputs = new Map();
  const filters = new Map();
  const removed = new Set(); // настоящий OBS освобождает имя убранного источника не сразу
  const scenes = new Map([['Эфир', []], ['Вторая', []]]);
  let nextId = 1;
  const calls = [];
  const polls = new Map();
  const addItem = (sceneName, sourceName, enabled = true) => {
    const items = scenes.get(sceneName);
    const item = { sceneItemId: nextId++, sourceName, sceneItemEnabled: enabled, sceneItemIndex: items.length, transform: { positionX: 10, positionY: 20, scaleX: 0.5, scaleY: 0.5, boundsType: 'OBS_BOUNDS_NONE', boundsWidth: 0, boundsHeight: 0 } };
    items.push(item);
    return item;
  };
  const reindex = (items) => items.forEach((it, i) => { it.sceneItemIndex = i; });
  inputs.set('Камера', { settings: { input: 'http://h:8080/live/test.flv', hw_decode: true }, muted: false });
  inputs.set('Чужое', { settings: { input: 'http://h:8080/live/other.flv' }, muted: false });
  addItem('Эфир', 'Камера');
  addItem('Эфир', 'Чужое');
  addItem('Вторая', 'Камера');
  const find = (sceneName, id) => scenes.get(sceneName).find((i) => i.sceneItemId === id);
  const obsCall = async (type, d = {}) => {
    calls.push([type, d]);
    if (failOn && failOn(type, d, calls)) throw new Error(`OBS отказал: ${type}`);
    switch (type) {
      case 'GetSourceFilterList': return { filters: (filters.get(d.sourceName) || []).map((f) => ({ ...f })) };
      case 'CreateSourceFilter': {
        const list = filters.get(d.sourceName) || [];
        list.push({ filterName: d.filterName, filterKind: d.filterKind, filterSettings: d.filterSettings, filterEnabled: true });
        filters.set(d.sourceName, list);
        return {};
      }
      case 'SetSourceFilterEnabled':
        filters.get(d.sourceName).find((f) => f.filterName === d.filterName).filterEnabled = d.filterEnabled;
        return {};
      case 'GetInputList': return { inputs: [...inputs.keys()].map((inputName) => ({ inputName })) };
      case 'GetInputSettings': return { inputSettings: { ...inputs.get(d.inputName).settings } };
      case 'SetInputSettings':
        Object.assign(inputs.get(d.inputName).settings, d.inputSettings);
        polls.set(d.inputName, 0);
        return {};
      case 'GetSceneList': return { scenes: [...scenes.keys()].map((sceneName) => ({ sceneName })) };
      case 'GetGroupList': return { groups: [] };
      case 'GetSceneItemList': return { sceneItems: scenes.get(d.sceneName).map((i) => ({ ...i })) };
      case 'CreateInput':
        if (inputs.has(d.inputName) || removed.has(d.inputName)) throw new Error('A source already exists by that input name.');
        inputs.set(d.inputName, { settings: { ...d.inputSettings }, muted: false });
        polls.set(d.inputName, 0);
        return { sceneItemId: addItem(d.sceneName, d.inputName, d.sceneItemEnabled).sceneItemId };
      case 'CreateSceneItem': return { sceneItemId: addItem(d.sceneName, d.sourceName, d.sceneItemEnabled).sceneItemId };
      case 'SetSceneItemIndex': {
        const items = scenes.get(d.sceneName);
        const item = find(d.sceneName, d.sceneItemId);
        items.splice(items.indexOf(item), 1);
        items.splice(d.sceneItemIndex, 0, item);
        reindex(items);
        return {};
      }
      case 'GetSceneItemTransform': {
        const item = find(d.sceneName, d.sceneItemId);
        const n = polls.has(item.sourceName) ? polls.get(item.sourceName) : frameAfter;
        polls.set(item.sourceName, n + 1);
        return { sceneItemTransform: { ...item.transform, sourceWidth: n >= frameAfter ? 1920 : 0, width: 1, height: 1 } };
      }
      case 'SetSceneItemTransform': find(d.sceneName, d.sceneItemId).transform = { ...d.sceneItemTransform }; return {};
      case 'SetSceneItemEnabled': find(d.sceneName, d.sceneItemId).sceneItemEnabled = d.sceneItemEnabled; return {};
      case 'SetInputMute': inputs.get(d.inputName).muted = d.inputMuted; return {};
      case 'GetInputMute': return { inputMuted: inputs.get(d.inputName).muted };
      case 'GetInputVolume': return { inputVolumeMul: 0.5 };
      case 'GetInputAudioTracks': return { inputAudioTracks: { 1: true } };
      case 'GetInputAudioSyncOffset': return { inputAudioSyncOffset: 0 };
      case 'SetInputVolume': case 'SetInputAudioTracks': case 'SetInputAudioSyncOffset': return {};
      case 'RemoveInput':
        if (!inputs.has(d.inputName)) throw new Error('600 нет такого');
        inputs.delete(d.inputName);
        removed.add(d.inputName);
        filters.delete(d.inputName);
        for (const items of scenes.values()) {
          for (let i = items.length - 1; i >= 0; i--) if (items[i].sourceName === d.inputName) items.splice(i, 1);
          reindex(items);
        }
        return {};
      default: throw new Error(`не умею ${type}`);
    }
  };
  return { obsCall, inputs, scenes, calls, filters };
}

const noSleep = async () => {};

test('переключение с мостом: мост под камерой в каждой сцене, со старой ссылкой, потом убран', async () => {
  const obs = fakeObs();
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.equal(ctl.state.obs, 'switched');
  assert.equal(ctl.state.pointedAt, 'test_enh');
  assert.deepEqual(ctl.state.inputs, ['Камера']);
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test_enh.flv');
  assert.equal(obs.inputs.get('Чужое').settings.input, 'http://h:8080/live/other.flv');
  assert.ok(![...obs.inputs.keys()].some((n) => n.includes('мост')), 'мост убран');

  const types = obs.calls.map(([t]) => t);
  const created = obs.calls.find(([t]) => t === 'CreateInput')[1];
  assert.equal(created.inputSettings.input, 'http://h:8080/live/test.flv', 'мост смотрит старую ссылку');
  assert.equal(created.inputSettings.hw_decode, true, 'настройки источника скопированы');
  // Мост лёг под камеру (её индекс) в обеих сценах и с её местом на экране.
  const idx = obs.calls.filter(([t]) => t === 'SetSceneItemIndex').map(([, d]) => [d.sceneName, d.sceneItemIndex]);
  assert.deepEqual(idx, [['Эфир', 0], ['Вторая', 0]]);
  const tr = obs.calls.find(([t]) => t === 'SetSceneItemTransform')[1].sceneItemTransform;
  assert.equal(tr.positionX, 10);
  assert.ok(!('sourceWidth' in tr) && !('width' in tr));
  // Порядок: мост показал кадр → смена ссылки → звук моста → ждём кадр камеры → мост убран.
  const order = ['CreateInput', 'SetInputSettings', 'RemoveInput'].map((t) => types.lastIndexOf(t));
  assert.deepEqual([...order].sort((a, b) => a - b), order);
  const unmute = obs.calls.findIndex(([t, d]) => t === 'SetInputMute' && d.inputMuted === false);
  assert.ok(unmute > types.indexOf('SetInputSettings') && unmute < types.lastIndexOf('RemoveInput'));
  const cameraPolls = obs.calls.filter(([t, d], i) => t === 'GetSceneItemTransform' && i > types.indexOf('SetInputSettings') && d.sceneItemId === 1);
  assert.ok(cameraPolls.length >= 3, 'ждали, пока у камеры будет кадр');
});

test('звук камеры выключен человеком — мост тоже молчит', async () => {
  const obs = fakeObs();
  obs.inputs.get('Камера').muted = true;
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.ok(!obs.calls.some(([t, d]) => t === 'SetInputMute' && d.inputMuted === false));
});

test('1080p: OBS не трогаем вовсе', async () => {
  const obs = fakeObs();
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'pass', live: new Set(['test']) });
  assert.ok(!obs.calls.some(([t]) => /^(Set|Create|Remove)/.test(t)));
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
});

test('передышка: назад на исходный, пока улучшенный ещё жив', async () => {
  const obs = fakeObs();
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  await ctl.tick({ source: 'test', workerState: 'hold', live: new Set(['test', 'test_enh']) });
  assert.equal(ctl.state.pointedAt, null);
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
  // Второй мост — со ссылкой на улучшенный: он показывает то, что видели до смены.
  const bridges = obs.calls.filter(([t]) => t === 'CreateInput').map(([, d]) => d.inputSettings.input);
  assert.deepEqual(bridges, ['http://h:8080/live/test.flv', 'http://h:8080/live/test_enh.flv']);
});

test('выключили улучшение — OBS назад; без моста тоже работает', async () => {
  const obs = fakeObs();
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep, bridge: false });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.ok(!obs.calls.some(([t]) => t === 'CreateInput'));
  await ctl.tick({ source: null, workerState: null, live: new Set(['test']) });
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
  assert.equal(ctl.state.obs, 'idle');
});

test('мост, оставшийся от прерванного переключения, убирается первым тиком', async () => {
  const obs = fakeObs();
  obs.inputs.set('Камера · мост', { settings: { input: 'http://h:8080/live/test.flv' }, muted: true });
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'pass', live: new Set(['test']) });
  assert.ok(!obs.inputs.has('Камера · мост'));
});

test('медиаисточника с потоком нет — not_found, OBS не перебираем каждый тик', async () => {
  const obs = fakeObs();
  obs.inputs.get('Камера').settings.input = 'http://h:8080/live/zzz.flv';
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.equal(ctl.state.obs, 'not_found');
  const n = obs.calls.length;
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.equal(obs.calls.filter(([t]) => t === 'GetInputSettings').length, obs.calls.slice(0, n).filter(([t]) => t === 'GetInputSettings').length);
});

test('OBS не отвечает — unreachable с текстом ошибки', async () => {
  const ctl = createEnhanceObs({ obsCall: async () => { throw new Error('OBS не ответил'); }, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.equal(ctl.state.obs, 'unreachable');
  assert.equal(ctl.state.error, 'OBS не ответил');
});

// Тик, задержанный на первом же ожидании кадра, — чтобы влезть посреди переключения.
function gatedSleep() {
  let open;
  const gate = new Promise((r) => { open = r; });
  let first = true;
  const sleep = async () => {
    if (first) {
      first = false;
      await gate;
    }
  };
  return { sleep, open: () => open() };
}

test('панель перезапустили, OBS на _enh, воркер в pass — первый же тик возвращает OBS, без моста на мёртвый поток', async () => {
  const obs = fakeObs();
  obs.inputs.get('Камера').settings.input = 'http://h:8080/live/test_enh.flv';
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'pass', live: new Set(['test']) });
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
  assert.equal(ctl.state.pointedAt, null);
  assert.equal(ctl.state.obs, 'idle');
  assert.ok(!obs.calls.some(([t]) => t === 'CreateInput'), 'мост с мёртвого _enh не строим');
});

test('панель перезапустили, OBS на _enh, старый воркер ещё работает — OBS не трогаем, но помним', async () => {
  const obs = fakeObs();
  obs.inputs.get('Камера').settings.input = 'http://h:8080/live/test_enh.flv';
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: null, live: new Set(['test', 'test_enh']) });
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test_enh.flv');
  assert.equal(ctl.state.pointedAt, 'test_enh');
  assert.equal(ctl.state.obs, 'switched');
});

test('улучшение выключено, а OBS после перезапуска панели на _enh — тик возвращает', async () => {
  const obs = fakeObs();
  obs.inputs.get('Камера').settings.input = 'http://h:8080/live/test_enh.flv';
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: null, workerState: null, live: new Set(['test']) });
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
});

test('выключение возвращает все источники на _enh, даже если панель их не помнит', async () => {
  const obs = fakeObs();
  obs.inputs.get('Камера').settings.input = 'http://h:8080/live/test_enh.flv';
  obs.inputs.get('Чужое').settings.input = 'srt://h:10080?streamid=#!::r=live/other_enh,m=request';
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.releaseAll('улучшение выключено', new Set(['test', 'other']));
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
  assert.equal(obs.inputs.get('Чужое').settings.input, 'srt://h:10080?streamid=#!::r=live/other,m=request');
  assert.equal(ctl.state.pointedAt, null);
});

test('выключили посреди переключения — дожидаемся его и возвращаем OBS', async () => {
  const obs = fakeObs();
  const g = gatedSleep();
  const warns = [];
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: g.sleep, logger: { log: (_, level, text) => { if (level === 'warn') warns.push(text); } } });
  let running = true; // контейнер воркера
  const read = () => ({ source: running ? 'test' : null, workerState: running ? 'enhance' : null, live: new Set(running ? ['test', 'test_enh'] : ['test']) });
  const tick = ctl.tick(read);
  await new Promise((r) => setImmediate(r));
  // /api/enhance/disconnect: под тем же замком — OBS назад, потом гасим воркер.
  const off = ctl.withLock(async ({ releaseAll }) => {
    await releaseAll('улучшение выключено', new Set(['test', 'test_enh']));
    running = false;
  });
  g.open();
  await Promise.all([tick, off]);
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
  // Оба перехода — с мостом: имя первого OBS ещё держит, у второго своё.
  assert.equal(obs.calls.filter(([t]) => t === 'CreateInput').length, 2);
  assert.deepEqual(warns, []);
  // Следующий тик читает уже выключенное — и OBS не трогает.
  await ctl.tick(read);
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test.flv');
  assert.equal(ctl.state.pointedAt, null);
});

test('два тика сразу — переключение одно', async () => {
  const obs = fakeObs();
  const g = gatedSleep();
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: g.sleep });
  const args = { source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) };
  const a = ctl.tick(args);
  await new Promise((r) => setImmediate(r));
  const b = ctl.tick(args);
  g.open();
  await Promise.all([a, b]);
  assert.equal(obs.calls.filter(([t]) => t === 'CreateInput').length, 1);
  assert.equal(obs.calls.filter(([t]) => t === 'SetInputSettings').length, 1);
});

test('мост несёт фильтры камеры в том же порядке, выключенные — выключены', async () => {
  const obs = fakeObs();
  obs.filters.set('Камера', [
    { filterName: 'Цвет', filterKind: 'color_filter_v2', filterSettings: { color_multiply: 65280 }, filterEnabled: true },
    { filterName: 'Тише', filterKind: 'gain_filter', filterSettings: { db: -30 }, filterEnabled: false },
  ]);
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  const made = obs.calls.filter(([t, d]) => t === 'CreateSourceFilter' && d.sourceName.startsWith('Камера · мост')).map(([, d]) => [d.filterName, d.filterKind, d.filterSettings]);
  assert.deepEqual(made, [['Цвет', 'color_filter_v2', { color_multiply: 65280 }], ['Тише', 'gain_filter', { db: -30 }]]);
  assert.ok(obs.calls.some(([t, d]) => t === 'SetSourceFilterEnabled' && d.filterName === 'Тише' && d.filterEnabled === false));
  // Фильтры легли до того, как мост стал видимым.
  const types = obs.calls.map(([t]) => t);
  assert.ok(types.lastIndexOf('CreateSourceFilter') < types.indexOf('SetSceneItemEnabled'));
  assert.equal(obs.filters.get('Камера').length, 2, 'у камеры фильтры на месте');
});

test('мост лёг наполовину (OBS отказал) — убран, камера всё равно переключена', async () => {
  const obs = fakeObs({ failOn: (t, d) => t === 'SetSceneItemTransform' && d.sceneName === 'Вторая' });
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.ok(![...obs.inputs.keys()].some((n) => n.includes('мост')));
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test_enh.flv');
});

test('чужой мост со старой ссылкой не переключаем', async () => {
  const obs = fakeObs();
  obs.inputs.set('Другая · мост', { settings: { input: 'http://h:8080/live/test.flv' }, muted: true });
  const ctl = createEnhanceObs({ obsCall: obs.obsCall, sleep: noSleep });
  ctl.state.cleaned = true; // первый тик уже был — мост появился посреди эфира
  ctl.state.adoptCheckAt = Date.now();
  await ctl.tick({ source: 'test', workerState: 'enhance', live: new Set(['test', 'test_enh']) });
  assert.equal(obs.inputs.get('Камера').settings.input, 'http://h:8080/live/test_enh.flv');
  assert.equal(obs.inputs.get('Другая · мост').settings.input, 'http://h:8080/live/test.flv');
});

test('воркеру — стрим, цель и плавность', () => {
  const env = enhanceEnv('test', { target: '1440', smooth: true });
  assert.ok(env.includes('ENHANCE_SOURCE=test'));
  assert.ok(env.includes('ENHANCE_OUTPUT=test_enh'));
  assert.ok(env.includes('ENHANCE_TARGET=1440'));
  assert.ok(env.includes('ENHANCE_SMOOTH=1'));
  assert.ok(env.includes('NVIDIA_DRIVER_CAPABILITIES=all'));
  assert.ok(enhanceEnv('test', { target: 'same' }).includes('ENHANCE_SMOOTH=0'));
  assert.ok(!enhanceEnv('test', { style: 'sharp' }).some((e) => /STYLE|CLEAN|STRENGTH/.test(e)));
});
