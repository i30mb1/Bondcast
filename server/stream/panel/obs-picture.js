// «Картинка для зрителей»: смотрит, что в OBS портит картинку, и по кнопке исправляет.
// Сами правила — в obs-picture-rules.js, здесь разговор с OBS, запас прежних значений и
// «Вернуть как было». Без нажатия OBS не меняем: чтение — только Get-запросы.
//
// Что проверено на OBS 32.2 (19.12.2026):
//   • битрейт и звук OBS перечитывает при каждом старте трансляции, хватает SetProfileParameter;
//   • кодер создаётся один раз — при запуске OBS, в окне настроек и при смене профиля. Через
//     obs-websocket доступно только последнее, отсюда rebuildOutputs();
//   • частоту и размер OBS меняет сам и отказывается, пока хоть что-то выводит;
//   • любая правка сетевого медиаисточника открывает его заново — 1–5 с чёрного.
const fs = require('fs');
const path = require('path');
const { assess, parseStreamUrl, isLanHost, CAPTURE_KINDS } = require('./obs-picture-rules');

const TEMP_PROFILE = 'Bondcast - служебный';
const PARAMS = [
  'SimpleOutput.VBitrate', 'SimpleOutput.ABitrate', 'SimpleOutput.StreamEncoder', 'SimpleOutput.UseAdvanced', 'SimpleOutput.x264Settings',
  'AdvOut.Encoder', 'AdvOut.ApplyServiceSettings', 'AdvOut.TrackIndex', 'AdvOut.RescaleFilter', 'AdvOut.RescaleRes',
  ...[1, 2, 3, 4, 5, 6].map((n) => `AdvOut.Track${n}Bitrate`),
  'Video.BaseCX', 'Video.BaseCY', 'Video.OutputCX', 'Video.OutputCY',
];
// По этим значениям узнаём папку профиля на диске (см. obs-encoder-file.js).
const FOLDER_KEYS = ['AdvOut.Encoder', 'Video.BaseCX', 'Video.BaseCY', 'Video.OutputCX', 'SimpleOutput.VBitrate'];
// Частоту профиль хранит в трёх видах сразу; SetVideoSettings переводит её в дробь.
// Возвращаем и вид тоже, иначе в настройках OBS вместо «30» останется «30/1».
const FPS_PARAMS = ['FPSType', 'FPSCommon', 'FPSInt', 'FPSNum', 'FPSDen'].map((n) => `Video.${n}`);
const UPLINK_DAYS = 30;
const DAY_MS = 24 * 3600 * 1000;
const SLOW_CALL_MS = 20000;

const sleep = (ms) => new Promise((resolve) => { setTimeout(resolve, ms); });

// «То же самое?»: положение OBS хранит долями холста, поэтому десятые пикселя гуляют.
function same(a, b) {
  if (typeof a === 'number' && typeof b === 'number') return Math.abs(a - b) < 0.6;
  if (a && b && typeof a === 'object' && typeof b === 'object') {
    const keys = new Set([...Object.keys(a), ...Object.keys(b)]);
    return [...keys].every((k) => same(a[k], b[k]));
  }
  return (a ?? null) === (b ?? null);
}

function parseJson(text) {
  try {
    return JSON.parse(text) || {};
  } catch (e) {
    return {};
  }
}

// Окно настроек OBS переписывает файл кодера по-своему — сравниваем смысл, а не буквы.
function sameValue(entry, a, b) {
  if (entry.kind !== 'encoderFile') return same(a, b);
  return (a === null) === (b === null) && same(parseJson(a), parseJson(b));
}

const ENCODER_NAMES = [[/x264/, 'процессор'], [/nvenc/, 'видеокарта'], [/amf|amd/, 'видеокарта AMD'], [/qsv/, 'видеоядро Intel']];
const encoderName = (id) => (ENCODER_NAMES.find(([re]) => re.test(id || '')) || [null, id || 'не задан'])[1];

// Строка запаса для человека: «Битрейт: 2500 → 6000». null — служебное, не показываем.
function describe(entry, v) {
  switch (entry.kind) {
    case 'param': {
      const name = entry.param.split('.')[1];
      if (name === 'VBitrate') return ['Битрейт', v];
      if (name === 'ABitrate' || /^Track\dBitrate$/.test(name)) return ['Звук', `${v} кбит/с`];
      if (name === 'StreamEncoder' || name === 'Encoder') return ['Кто сжимает видео', encoderName(v)];
      if (name === 'x264Settings') return ['Параметры x264', v || 'пусто'];
      if (name === 'RescaleRes') return ['Размер эфира', String(v).replace('x', '×')];
      return null;
    }
    case 'fps': return ['Частота', `${String(Math.round((v.num / v.den) * 100) / 100).replace('.', ',')} к/с`];
    case 'size': return ['Размер эфира', `${v.width}×${v.height}`];
    case 'encoderFile': {
      const d = v === null ? {} : parseJson(v);
      const bits = [d.rate_control, d.bitrate, d.keyint_sec ? `ключевой кадр ${d.keyint_sec} с` : null].filter(Boolean);
      return ['Настройки кодера', bits.join(', ') || 'по умолчанию'];
    }
    case 'input': {
      const names = { reconnect_delay_sec: 'пауза после обрыва', restart_on_activate: 'перезапуск при показе', close_when_inactive: 'отключение на скрытой сцене' };
      const shown = v ?? entry.fallback;
      return [`«${entry.input}», ${names[entry.setting]}`, typeof shown === 'boolean' ? (shown ? 'да' : 'нет') : `${shown} с`];
    }
    case 'transform':
      return [`«${entry.input}» в сцене «${entry.scene}»`, v.boundsType === 'OBS_BOUNDS_NONE' ? 'не закреплён' : `${Math.round(v.boundsWidth)}×${Math.round(v.boundsHeight)}`];
    default: return null;
  }
}
const labelOf = (entry) => (describe(entry, entry.before) || ['Настройка OBS'])[0];

function createObsPicture({
  obsCall,
  logger,
  statePath,
  encoderFile,
  getStreams = async () => [],
  measureFps = async () => null,
  measureUplink,
  now = Date.now,
  wait = sleep,
}) {
  const log = (level, message) => logger.log('panel', level, `картинка: ${message}`);

  // --- Запас прежних значений: переживает перезапуск и обновление панели ---
  let state = { entries: [], uplink: null, rebuild: null };
  try {
    state = { ...state, ...JSON.parse(fs.readFileSync(statePath, 'utf8')) };
  } catch (e) {
    if (e.code !== 'ENOENT') log('error', `запас прежних настроек не прочитался: ${e.message}`);
  }

  function save() {
    fs.mkdirSync(path.dirname(statePath), { recursive: true });
    fs.writeFileSync(`${statePath}.tmp`, JSON.stringify(state, null, 2));
    fs.renameSync(`${statePath}.tmp`, statePath);
  }

  // Прежнее значение пишем на диск ДО правки: упадём посередине — вернуть будет что.
  function remember(entry, before, after) {
    if (same(before, after)) return;
    const old = state.entries.find((e) => e.key === entry.key && e.profile === entry.profile && e.collection === entry.collection);
    if (old && sameValue(entry, old.after, before)) {
      old.after = after; // второй раз правим своё же — «как было» остаётся прежним
      delete old.conflict;
    } else {
      state.entries = state.entries.filter((e) => e !== old);
      state.entries.push({ ...entry, before, after, at: now() });
    }
    save();
  }

  function forget(entries) {
    state.entries = state.entries.filter((e) => !entries.includes(e));
    save();
  }

  // --- Одно действие за раз: два нажатия подряд или две вкладки не должны перемешаться ---
  let queue = Promise.resolve();
  function exclusive(fn) {
    const run = queue.then(fn, fn);
    queue = run.catch(() => {});
    return run;
  }

  const splitKey = (key) => {
    const [parameterCategory, parameterName] = key.split('.');
    return { parameterCategory, parameterName };
  };
  const getParam = (key) => obsCall('GetProfileParameter', splitKey(key));
  async function setParam(key, value) {
    // Удалить то, чего нет, OBS считает ошибкой, а нам ровно это и нужно.
    if (value === null && (await getParam(key)).parameterValue === null) return;
    await obsCall('SetProfileParameter', { ...splitKey(key), parameterValue: value });
  }
  async function getParams(keys) {
    const out = {};
    for (const key of keys) out[key] = (await getParam(key)).parameterValue;
    return out;
  }
  const setVideo = (fields) => obsCall('SetVideoSettings', fields, SLOW_CALL_MS);
  const getTransform = async (e) => (await obsCall('GetSceneItemTransform', { sceneName: e.scene, sceneItemId: e.itemId })).sceneItemTransform;
  const getInput = async (inputName) => (await obsCall('GetInputSettings', { inputName })).inputSettings;
  const getInputDefaults = async () => (await obsCall('GetInputDefaultSettings', { inputKind: 'ffmpeg_source' })).defaultInputSettings;

  // --- Чтение OBS ---
  async function readBusy() {
    const stream = await obsCall('GetStreamStatus');
    const record = await obsCall('GetRecordStatus');
    const { outputs } = await obsCall('GetOutputList');
    const total = stream.outputTotalFrames || 0;
    const streaming = Boolean(stream.outputActive || stream.outputReconnecting);
    const recording = Boolean(record.outputActive);
    return {
      stream: streaming,
      record: recording,
      // Виртуальная камера, буфер повтора: OBS и с ними не даёт менять частоту.
      other: !streaming && !recording && (outputs || []).some((o) => o.outputActive),
      skippedShare: total > 240 ? (stream.outputSkippedFrames || 0) / total : 0,
    };
  }
  const anyBusy = (busy) => busy.stream || busy.record || busy.other;

  // Ключ трансляции OBS присылает вместе с адресом — дальше этой функции он не идёт.
  async function readService() {
    const { streamServiceType: type, streamServiceSettings } = await obsCall('GetStreamServiceSettings');
    const raw = streamServiceSettings || {};
    const host = (/^[a-z]+:\/\/\[?([^/:?\]]+)/i.exec(String(raw.server || '')) || [])[1] || '';
    const enabled = (await getParam('Stream1.EnableMultitrackVideo')).parameterValue === 'true';
    const name = type === 'rtmp_common' ? String(raw.service || '') : '';
    return { type, name, lan: isLanHost(host), enhanced: enabled && (name === 'Twitch' || Boolean(raw.multitrack_video_configuration_url)) };
  }

  const fpsCache = new Map(); // cid издателя → к/с: посреди эфира частота не меняется
  async function streamFps(stream) {
    if (!stream.cid) return null;
    if (!fpsCache.has(stream.cid)) {
      const fps = await measureFps(stream.name).catch(() => null);
      if (fpsCache.size > 50) fpsCache.clear();
      if (fps) fpsCache.set(stream.cid, fps);
    }
    return fpsCache.get(stream.cid) || null;
  }

  async function readScenes() {
    const { scenes } = await obsCall('GetSceneList');
    const places = new Map();
    const capture = new Set();
    const groups = new Set();
    const noteCapture = (item) => {
      if (item.sceneItemEnabled && CAPTURE_KINDS.test(item.inputKind || '')) capture.add(item.sourceName);
    };
    for (const { sceneName } of scenes) {
      const { sceneItems } = await obsCall('GetSceneItemList', { sceneName });
      for (const item of sceneItems) {
        noteCapture(item);
        if (item.isGroup) groups.add(item.sourceName);
        if (!places.has(item.sourceName)) places.set(item.sourceName, []);
        places.get(item.sourceName).push({ scene: sceneName, itemId: item.sceneItemId, transform: item.sceneItemTransform });
      }
    }
    // В группах только ищем захват игры: положение там считается от группы, а не от экрана.
    for (const sceneName of groups) (await obsCall('GetGroupSceneItemList', { sceneName })).sceneItems.forEach(noteCapture);
    return { places, capture: [...capture] };
  }

  async function readSources(places) {
    const streams = await getStreams().catch(() => []);
    const defaults = await getInputDefaults();
    const { inputs } = await obsCall('GetInputList', { inputKind: 'ffmpeg_source' });
    const sources = [];
    for (const { inputName } of inputs) {
      const all = { ...defaults, ...(await getInput(inputName)) };
      const link = !all.is_local_file && parseStreamUrl(all.input);
      if (!link) continue;
      const live = streams.find((s) => s.name === link.stream);
      sources.push({
        name: inputName,
        stream: link.stream,
        flv: link.flv,
        settings: {
          reconnect_delay_sec: Number(all.reconnect_delay_sec) || 10,
          restart_on_activate: Boolean(all.restart_on_activate),
          close_when_inactive: Boolean(all.close_when_inactive),
        },
        active: Boolean((await obsCall('GetSourceActive', { sourceName: inputName })).videoActive),
        places: places.get(inputName) || [],
        codec: (live && live.video && live.video.codec) || null,
        fps: live ? await streamFps(live) : null,
      });
    }
    return sources;
  }

  async function snapshot() {
    const version = (await obsCall('GetVersion')).obsVersion;
    const { currentProfileName: profile } = await obsCall('GetProfileList');
    const { currentSceneCollectionName: collection } = await obsCall('GetSceneCollectionList');
    const mode = (await getParam('Output.Mode')).parameterValue;
    const params = await getParams(PARAMS);
    const folder = mode === 'Advanced'
      ? encoderFile.find(profile, Object.fromEntries([['Output.Mode', mode], ...FOLDER_KEYS.map((k) => [k, params[k]])]))
      : null;
    const { places, capture } = await readScenes();
    return {
      version,
      profile,
      collection,
      mode,
      params,
      // OBS сам предлагает NVENC, только если нашёл рабочую видеокарту NVIDIA.
      nvenc: (await getParam('SimpleOutput.StreamEncoder')).defaultParameterValue === 'nvenc',
      folder,
      encoderFile: folder ? encoderFile.read(folder) : null,
      video: await obsCall('GetVideoSettings'),
      service: await readService(),
      busy: await readBusy(),
      capture,
      sources: await readSources(places),
      uplink: state.uplink && now() - state.uplink.at < UPLINK_DAYS * DAY_MS ? state.uplink : null,
    };
  }

  // --- Пересоздать кодер ---
  // Новый кодер OBS берёт только при смене профиля, поэтому уходим в пустой служебный
  // профиль и сразу обратно (~0,5 с, сцены и ключ на месте). Частоту звука служебному
  // профилю ставим ту же: иначе OBS покажет окно «Нужен перезапуск» и замрёт в ожидании.
  async function rebuildOutputs() {
    if (anyBusy(await readBusy())) throw new Error('в OBS начался эфир или запись — попробуй после');
    const { currentProfileName: own } = await obsCall('GetProfileList');
    state.rebuild = { own, audio: await getParams(['Audio.SampleRate', 'Audio.ChannelSetup']) };
    save();
    await obsCall('CreateProfile', { profileName: TEMP_PROFILE }, SLOW_CALL_MS);
    // CreateProfile отвечает сразу, а профиль меняется чуть позже.
    for (let i = 0; i < 100; i += 1) {
      if ((await obsCall('GetProfileList')).currentProfileName === TEMP_PROFILE) break;
      await wait(50);
    }
    await finishRebuild();
  }

  // Вернуться из служебного профиля. Зовётся и отдельно: если панель остановили ровно
  // посередине, OBS остался бы в пустом профиле — доделываем это при первом же чтении.
  async function finishRebuild() {
    if (!state.rebuild) return;
    const { own, audio } = state.rebuild;
    const list = await obsCall('GetProfileList');
    if (list.currentProfileName === TEMP_PROFILE) {
      for (const [key, value] of Object.entries(audio)) await setParam(key, value);
      await obsCall('SetCurrentProfile', { profileName: own }, SLOW_CALL_MS);
    }
    if (list.profiles.includes(TEMP_PROFILE)) await obsCall('RemoveProfile', { profileName: TEMP_PROFILE }, SLOW_CALL_MS);
    state.rebuild = null;
    save();
  }

  // Метку через obs-websocket пишет сам OBS, мы видим её в файле — значит, папка та самая.
  async function writeEncoderFile(snap, text) {
    const key = 'General.BondcastCheck';
    const mark = `m${now()}`;
    await setParam(key, mark);
    const ours = encoderFile.hasMark(snap.folder, key, mark);
    await setParam(key, null);
    if (!ours) throw new Error('не нашёл папку этого OBS');
    encoderFile.write(snap.folder, text);
  }

  // --- Правки ---
  async function applyOp(op, snap) {
    const inProfile = { profile: snap.profile, collection: null };
    const inScenes = { profile: null, collection: snap.collection };
    if (op.type === 'param') {
      const key = `${op.cat}.${op.name}`;
      remember({ ...inProfile, key: `param:${key}`, kind: 'param', param: key, rebuild: Boolean(op.rebuild) }, (await getParam(key)).parameterValue, op.value);
      await setParam(key, op.value);
    } else if (op.type === 'fps') {
      const v = await obsCall('GetVideoSettings');
      remember(
        { ...inProfile, key: 'fps', kind: 'fps', params: await getParams(FPS_PARAMS) },
        { num: v.fpsNumerator, den: v.fpsDenominator },
        { num: op.num, den: op.den },
      );
      await setVideo({ fpsNumerator: op.num, fpsDenominator: op.den });
    } else if (op.type === 'size') {
      const v = await obsCall('GetVideoSettings');
      remember({ ...inProfile, key: 'size', kind: 'size' }, { width: v.outputWidth, height: v.outputHeight }, { width: op.width, height: op.height });
      await setVideo({ outputWidth: op.width, outputHeight: op.height });
    } else if (op.type === 'input') {
      const current = await getInput(op.input);
      const defaults = await getInputDefaults();
      for (const [setting, value] of Object.entries(op.settings)) {
        const entry = { ...inScenes, key: `input:${op.input}:${setting}`, kind: 'input', input: op.input, setting, fallback: defaults[setting] ?? false };
        remember(entry, current[setting] ?? null, value);
      }
      await obsCall('SetInputSettings', { inputName: op.input, inputSettings: op.settings, overlay: true });
    } else if (op.type === 'transform') {
      const t = await getTransform(op);
      const entry = { ...inScenes, key: `transform:${op.scene}:${op.itemId}`, kind: 'transform', scene: op.scene, itemId: op.itemId, input: op.input };
      remember(entry, Object.fromEntries(Object.keys(op.values).map((k) => [k, t[k]])), op.values);
      await obsCall('SetSceneItemTransform', { sceneName: op.scene, sceneItemId: op.itemId, sceneItemTransform: op.values });
    }
  }

  // Файл кодера один на несколько пунктов — собираем правки и пишем его один раз.
  async function applyEncoderFile(ops, snap) {
    const fresh = ops.find((op) => op.fresh);
    const data = fresh ? { ...fresh.patch } : { ...snap.encoderFile.data };
    for (const op of ops) if (op !== fresh) Object.assign(data, op.patch);
    const text = JSON.stringify(data);
    // Новые числа OBS подхватит сам, а убранные — нет: при возврате нужен новый кодер (rebuild).
    remember({ profile: snap.profile, collection: null, key: 'encoderFile', kind: 'encoderFile', rebuild: true }, snap.encoderFile.text, text);
    await writeEncoderFile(snap, text);
  }

  async function fix(ids) {
    const snap = await snapshot();
    const wanted = assess(snap).items.filter((i) => i.ops && (ids === 'all' || ids.includes(i.id)));
    const items = wanted.filter((i) => !i.later);
    const failed = [];
    const fail = (item, e) => {
      failed.push({ id: item.id, title: item.title, error: e.message });
      log('error', `«${item.title}» не исправилось: ${e.message}`);
    };
    const isFailed = (item) => failed.some((f) => f.id === item.id);

    const fileItems = items.filter((i) => i.ops.some((op) => op.type === 'encoderFile'));
    if (fileItems.length) {
      try {
        await applyEncoderFile(fileItems.flatMap((i) => i.ops.filter((op) => op.type === 'encoderFile')), snap);
      } catch (e) {
        fileItems.forEach((i) => fail(i, e));
      }
    }
    let rebuild = null;
    for (const item of items) {
      if (isFailed(item)) continue;
      try {
        for (const op of item.ops.filter((o) => o.type !== 'encoderFile')) {
          await applyOp(op, snap);
          if (op.rebuild) rebuild = { item, op };
        }
      } catch (e) {
        fail(item, e);
      }
    }
    if (rebuild && !isFailed(rebuild.item)) {
      const key = `${rebuild.op.cat}.${rebuild.op.name}`;
      try {
        await rebuildOutputs();
        // Видеокарта не подошла — OBS при смене профиля сам возвращает процессор.
        if (rebuild.op.verify && (await getParam(key)).parameterValue !== rebuild.op.value) {
          const entry = state.entries.find((e) => e.key === `param:${key}` && e.profile === snap.profile);
          if (entry) await setParam(key, entry.before);
          throw new Error('видеокарта не подошла, OBS оставил процессор');
        }
      } catch (e) {
        fail(rebuild.item, e);
      }
    }
    if (failed.length) await dropUntouched(snap);
    const done = items.filter((i) => !isFailed(i));
    if (done.length) log('info', `исправлено по кнопке: ${done.map((i) => i.title).join('; ')}`);
    return { action: 'fix', done: done.length, failed, later: wanted.length - items.length };
  }

  // --- Возврат ---
  async function readCurrent(entry) {
    switch (entry.kind) {
      case 'param': return (await getParam(entry.param)).parameterValue;
      case 'fps':
      case 'size': {
        const v = await obsCall('GetVideoSettings');
        return entry.kind === 'fps' ? { num: v.fpsNumerator, den: v.fpsDenominator } : { width: v.outputWidth, height: v.outputHeight };
      }
      case 'input': return (await getInput(entry.input))[entry.setting] ?? null;
      case 'transform': {
        const t = await getTransform(entry);
        return Object.fromEntries(Object.keys(entry.after).map((k) => [k, t[k]]));
      }
      default: return undefined;
    }
  }
  async function readEntry(entry, snap) {
    if (entry.kind !== 'encoderFile') return readCurrent(entry);
    const file = snap.folder && encoderFile.read(snap.folder);
    if (!file) throw new Error('не вижу файла настроек кодера');
    return file.text;
  }

  const belongs = (snap) => (e) => (!e.profile || e.profile === snap.profile) && (!e.collection || e.collection === snap.collection);

  // Правка сорвалась на полпути: запись в запасе есть, а в OBS ничего не поменялось.
  async function dropUntouched(snap) {
    const idle = [];
    for (const entry of state.entries.filter(belongs(snap))) {
      const current = await readEntry(entry, snap).catch(() => undefined);
      if (current !== undefined && sameValue(entry, current, entry.before)) idle.push(entry);
    }
    forget(idle);
  }

  async function writeBack(entry, snap) {
    const v = entry.before;
    switch (entry.kind) {
      case 'param': return setParam(entry.param, v);
      case 'fps':
        await setVideo({ fpsNumerator: v.num, fpsDenominator: v.den });
        for (const [key, value] of Object.entries(entry.params)) await setParam(key, value);
        return undefined;
      case 'size': return setVideo({ outputWidth: v.width, outputHeight: v.height });
      case 'encoderFile': return writeEncoderFile(snap, v);
      case 'transform': {
        // Нулевой размер рамки OBS не принимает, а без рамки он и не нужен.
        const values = Object.fromEntries(Object.entries(v).filter(([k, x]) => !(/^bounds(Width|Height)$/.test(k) && x < 1)));
        return obsCall('SetSceneItemTransform', { sceneName: entry.scene, sceneItemId: entry.itemId, sceneItemTransform: values });
      }
      default: return undefined;
    }
  }

  // Одним запросом на источник: каждая правка открывает ссылку заново. Значение, которого
  // раньше не было, надо убрать совсем — наложением (overlay) это не сделать. Ссылку берём
  // нынешнюю: её могло поменять «Улучшение картинки».
  async function writeBackInput(input, entries) {
    const inputSettings = { ...(await getInput(input)) };
    for (const e of entries) {
      if (e.before === null) delete inputSettings[e.setting];
      else inputSettings[e.setting] = e.before;
    }
    await obsCall('SetInputSettings', { inputName: input, inputSettings, overlay: false });
  }

  async function restore({ force = false } = {}) {
    const snap = await snapshot();
    const here = state.entries.filter(belongs(snap));
    const shown = new Map(snap.sources.map((s) => [s.name, s.active]));
    const free = (e) => !anyBusy(snap.busy) || e.kind === 'transform' || (e.kind === 'input' && shown.get(e.input) === false);
    const failed = [];
    const gone = [];
    let todo = [];
    for (const entry of here.filter(free)) {
      delete entry.conflict;
      try {
        const current = await readEntry(entry, snap);
        if (sameValue(entry, current, entry.before)) gone.push(entry);
        else if (!force && !sameValue(entry, current, entry.after)) entry.conflict = { now: current };
        else todo.push(entry);
      } catch (e) {
        // Источник или сцену человек удалил — возвращать некуда, помнить незачем.
        if (entry.kind === 'input' || entry.kind === 'transform') gone.push(entry);
        else failed.push({ title: labelOf(entry), error: e.message });
      }
    }
    // Кодер и его настройки — одно целое: числа процессорного кодера видеокарте не годятся.
    const pair = (e) => e.key === 'encoderFile' || e.key === 'param:AdvOut.Encoder';
    if (here.some((e) => pair(e) && e.conflict)) {
      todo.filter(pair).forEach((e) => { e.conflict = { now: e.after }; });
      todo = todo.filter((e) => !pair(e));
    }

    const done = [];
    const attempt = async (entries, title, run) => {
      try {
        await run();
        done.push(...entries);
      } catch (e) {
        failed.push({ title, error: e.message });
        log('error', `не вернулось (${title}): ${e.message}`);
      }
    };
    for (const entry of todo.filter((e) => e.kind !== 'input')) await attempt([entry], labelOf(entry), () => writeBack(entry, snap));
    const inputs = todo.filter((e) => e.kind === 'input');
    for (const input of new Set(inputs.map((e) => e.input))) {
      const own = inputs.filter((e) => e.input === input);
      await attempt(own, `Камера «${input}»`, () => writeBackInput(input, own));
    }
    if (done.some((e) => e.rebuild)) await attempt([], 'Кодер', rebuildOutputs);
    forget([...done, ...gone]);
    if (done.length) log('info', `возвращены прежние настройки OBS: ${done.map(labelOf).join('; ')}`);
    return { action: 'restore', done: done.length, failed, later: here.filter((e) => !free(e)).length };
  }

  // «Оставить моё» — забыть запас для того, что человек поменял сам.
  function keepMine() {
    forget(state.entries.filter((e) => e.conflict));
  }

  // Человек мог ещё раз поменять то, о чём мы спрашиваем, — или вернуть сам.
  async function refreshConflicts(snap) {
    const gone = [];
    for (const entry of state.entries.filter((e) => e.conflict && belongs(snap)(e))) {
      const current = await readEntry(entry, snap).catch(() => undefined);
      if (current === undefined) continue;
      if (sameValue(entry, current, entry.before)) gone.push(entry);
      else entry.conflict = { now: current };
    }
    if (gone.length) forget(gone);
  }

  // --- Для страницы ---
  function savedView(snap) {
    const mineHere = belongs(snap);
    return state.entries.filter((e) => describe(e, e.before)).map((e) => ({
      label: labelOf(e),
      from: String(describe(e, e.before)[1]),
      to: String(describe(e, e.after)[1]),
      mine: e.conflict ? String(describe(e, e.conflict.now)[1]) : null,
      elsewhere: mineHere(e) ? null : e.profile ? `профиль «${e.profile}»` : `коллекция сцен «${e.collection}»`,
    }));
  }

  async function view(result = null) {
    await finishRebuild();
    const snap = await snapshot();
    await refreshConflicts(snap);
    const { items, notes, output, canMeasure } = assess(snap);
    return {
      items: items.map(({ ops, live, ...item }) => ({ ...item, canFix: Boolean(ops) })),
      notes,
      summary: {
        side: output.side,
        fps: Math.round(output.fps * 100) / 100,
        kbps: snap.service.enhanced ? null : output.kbps,
        encoder: snap.service.enhanced ? null : encoderName(output.encoder),
      },
      busy: snap.busy.stream ? 'stream' : snap.busy.record ? 'record' : snap.busy.other ? 'other' : null,
      uplink: snap.uplink,
      canMeasure,
      saved: savedView(snap),
      result,
    };
  }

  async function measure() {
    const streams = await getStreams().catch(() => []);
    const { stream } = await readBusy().catch(() => ({ stream: false }));
    if (streams.length || stream) {
      throw Object.assign(new Error('Идёт эфир, а замер займёт весь интернет. Измерь после'), { status: 409 });
    }
    const mbps = await measureUplink();
    state.uplink = { mbps, at: now() };
    save();
    log('info', `отдача интернета ${mbps} Мбит/с`);
  }

  // Опрос страницы и правка не пересекаются, а два опроса сразу делят один ответ.
  let reading = null;
  return {
    view() {
      reading = reading || exclusive(() => view()).finally(() => { reading = null; });
      return reading;
    },
    fix: (ids) => exclusive(async () => { await finishRebuild(); return view(await fix(ids)); }),
    restore: (opts) => exclusive(async () => { await finishRebuild(); return view(await restore(opts)); }),
    keepMine: () => exclusive(() => { keepMine(); return view(); }),
    measure: () => exclusive(async () => { await measure(); return view(); }),
  };
}

function mountObsPicture(app, picture) {
  const reply = (run) => async (req, res) => {
    try {
      res.json(await run(req.body || {}));
    } catch (e) {
      res.status(e.status || 502).json({ error: e.message });
    }
  };
  app.get('/api/obs/picture', reply(() => picture.view()));
  app.post('/api/obs/picture/fix', reply((body) => picture.fix(body.all === true ? 'all' : (Array.isArray(body.ids) ? body.ids : []).map(String))));
  app.post('/api/obs/picture/restore', reply((body) => (body.keepMine === true ? picture.keepMine() : picture.restore({ force: body.force === true }))));
  app.post('/api/obs/picture/measure', reply(() => picture.measure()));
}

module.exports = { createObsPicture, mountObsPicture, TEMP_PROFILE };
