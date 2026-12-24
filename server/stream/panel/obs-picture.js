// «Картинка для зрителей»: смотрит, что в OBS портит картинку, и по кнопке исправляет.
// Сами правила — в obs-picture-rules.js, здесь разговор с OBS, запас прежних значений и
// «Вернуть как было». Без нажатия OBS не меняем: чтение — только Get-запросы.
//
// Что проверено на OBS 32.2 (19.12.2026):
//   • битрейт и звук OBS перечитывает при каждом старте трансляции, хватает SetProfileParameter;
//   • кодер создаётся один раз — при запуске OBS, в окне настроек и при смене профиля. Через
//     obs-websocket доступно только последнее, отсюда rebuildOutputs();
//   • частоту и размер OBS меняет сам и отказывается, пока хоть что-то выводит;
//   • любая правка сетевого медиаисточника открывает его заново — 1–5 с чёрного;
//   • сменить профиль, частоту или размер, пока камера открывается, — OBS изредка зависает
//     целиком. Отсюда порядок: дождаться камер, потом всё остальное, источники — последними.
//
// Что проверено 21.12.2026 (OBS 32.2.1, свой SRS, обрывы 1–60 с, п. 8 плана):
//   • пока эфир с телефона жив, источник держит последний кадр; эфир кончился — очищается и
//     становится прозрачным. Чёрное — это пустой холст под ним, а не кадр источника;
//   • поэтому заглушка под камерой видна ровно, пока камеры нет, и пропадает с первым кадром.
const fs = require('fs');
const path = require('path');
const {
  assess, cameraOpening, parseStreamUrl, hostOf, isLanHost, AUDIO_KINDS, STILL_KINDS, WIDGET_URL, framesText, PLACEHOLDER_SCENE, PLACEHOLDER_TEXT,
  coverRect, contains,
} = require('./obs-picture-rules');
const { ownPageOnly } = require('./own-page');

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
const MARK_KEY = 'General.BondcastCheck';
const AUDIO_PARAMS = ['Audio.SampleRate', 'Audio.ChannelSetup'];
const UPLINK_DAYS = 30;
const DAY_MS = 24 * 3600 * 1000;
const SLOW_CALL_MS = 20000;
// Сколько ждать, пока камера откроется: обычно хватает 1–2 с, а битая ссылка не откроется никогда.
const OPENING_MS = 6000;
const OPENING_STEP_MS = 300;
// Столько OBS должен отвечать прежним значением, чтобы считать молчавший запрос пропавшим.
const DOUBT_MS = 10 * 1000;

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

// Отказывая, OBS часто присылает один номер без слов.
const whyFailed = (e) => e.message || `OBS отказал, код ${e.code}`;

function parseJson(text) {
  try {
    return JSON.parse(text) || {};
  } catch (e) {
    return {};
  }
}

// Сменили размер холста (например, профилем) — OBS сам пересчитывает положения в сценах:
// всё по высоте, а по ширине ещё и от середины.
function onCanvas(v, from, to) {
  const k = to.height / from.height;
  const move = {
    positionX: (x) => (x - from.width / 2) * k + to.width / 2,
    positionY: (y) => y * k,
    boundsWidth: (w) => w * k,
    boundsHeight: (h) => h * k,
  };
  return v && Object.fromEntries(Object.entries(v).map(([key, x]) => [key, move[key] ? move[key](x) : x]));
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
      if (name === 'ABitrate' || /^Track\dBitrate$/.test(name)) return ['Битрейт звука', v];
      if (name === 'StreamEncoder' || name === 'Encoder') return ['Кто сжимает видео', encoderName(v)];
      if (name === 'x264Settings') return ['Параметры x264', v || 'пусто'];
      if (name === 'RescaleRes') return ['Размер эфира', String(v).replace('x', '×')];
      return null;
    }
    case 'fps': return ['Кадров в секунду', String(Math.round((v.num / v.den) * 100) / 100).replace('.', ',')];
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
    case 'layer': return [`Заглушка под камерой в сцене «${entry.scene}»`, v ? 'есть' : 'нет'];
    case 'scene': return [`Сцена «${entry.scene}»`, v ? 'есть' : 'нет'];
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
  getFallbackScene = () => null, // заглушка из «Заглушки при обрыве» (scene-switcher.js)
  measureFps = async () => null,
  measureUplink,
  now = Date.now,
  wait = sleep,
}) {
  const log = (level, message) => logger.log('panel', level, `картинка: ${message}`);

  // --- Запас прежних значений: переживает перезапуск и обновление панели ---
  let state = { entries: [], uplink: null, rebuild: null, mark: false };
  try {
    state = { ...state, ...JSON.parse(fs.readFileSync(statePath, 'utf8')) };
  } catch (e) {
    if (e.code !== 'ENOENT') {
      log('error', `запас прежних настроек не прочитался: ${e.message}`);
      // Следующая правка перезапишет файл — испорченный откладываем, вдруг спасётся руками.
      try { fs.copyFileSync(statePath, `${statePath}.bad`); } catch (_) { /* не вышло — и ладно */ }
    }
  }

  function save() {
    fs.mkdirSync(path.dirname(statePath), { recursive: true });
    fs.writeFileSync(`${statePath}.tmp`, JSON.stringify(state, null, 2));
    fs.renameSync(`${statePath}.tmp`, statePath);
  }

  // Прежнее значение пишем на диск ДО правки: упадём посередине — вернуть будет что. Пока OBS
  // не ответил, запись под сомнением (doubt): применилась правка или нет, покажет recheck().
  function remember(entry, before, after) {
    if (same(before, after)) return null;
    const old = state.entries.find((e) => e.key === entry.key && e.profile === entry.profile && e.collection === entry.collection);
    if (old && entry.canvas) fitCanvas(old, before, entry.canvas);
    let kept = old;
    if (old && [old.after, old.prev].some((v) => v !== undefined && sameValue(entry, v, before))) {
      // Второй раз правим своё же — «как было» остаётся прежним.
      Object.assign(old, { prev: before, after, doubt: true });
      delete old.conflict;
    } else {
      kept = { ...entry, before, after, at: now(), doubt: true };
      state.entries = state.entries.filter((e) => e !== old);
      state.entries.push(kept);
    }
    save();
    return kept;
  }

  // Отправить правку. Отказ — значит, не поменял. А молчание ничего не доказывает: замерший OBS
  // выполнит запрос, когда оживёт, — такую запись не забываем.
  async function tracked(entries, run) {
    const mine = entries.filter(Boolean);
    try {
      await run();
    } catch (e) {
      if (!e.noAnswer) mine.forEach((entry) => { if ('prev' in entry) entry.after = entry.prev; });
      if (!e.noAnswer) trust(mine);
      throw e;
    }
    trust(mine);
  }
  function trust(entries) {
    for (const entry of entries) {
      delete entry.doubt;
      delete entry.prev;
    }
    if (entries.length) save();
  }

  function fitCanvas(entry, current, canvas) {
    if (!entry.canvas || same(entry.canvas, canvas)) return;
    // Старый OBS при смене холста ничего не пересчитывает.
    if (![entry.before, entry.after].some((v) => sameValue(entry, current, v))) {
      entry.before = onCanvas(entry.before, entry.canvas, canvas);
      entry.after = onCanvas(entry.after, entry.canvas, canvas);
      if ('prev' in entry) entry.prev = onCanvas(entry.prev, entry.canvas, canvas);
    }
    entry.canvas = canvas;
  }

  function forget(entries) {
    state.entries = state.entries.filter((e) => !entries.includes(e));
    save();
  }

  // --- Одно действие за раз: два нажатия подряд или две вкладки не должны перемешаться ---
  let step = null; // чем заняты прямо сейчас — для страницы
  let queue = Promise.resolve();
  function exclusive(fn) {
    const run = queue.then(fn, fn).finally(() => { step = null; });
    queue = run.catch(() => {});
    return run;
  }

  const splitKey = (key) => {
    const [parameterCategory, parameterName] = key.split('.');
    return { parameterCategory, parameterName };
  };
  // Всем правкам — запас времени: оборванная правка хуже долгой, неизвестно, чем она кончилась.
  const change = (type, data) => obsCall(type, data, SLOW_CALL_MS);
  const setVideo = (fields) => change('SetVideoSettings', fields);
  const getParam = (key) => obsCall('GetProfileParameter', splitKey(key));
  async function setParam(key, value) {
    // Удалить то, чего нет, OBS считает ошибкой, а нам ровно это и нужно.
    if (value === null && (await getParam(key)).parameterValue === null) return;
    await change('SetProfileParameter', { ...splitKey(key), parameterValue: value });
  }
  async function getParams(keys) {
    const out = {};
    for (const key of keys) out[key] = (await getParam(key)).parameterValue;
    return out;
  }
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
    const enabled = (await getParam('Stream1.EnableMultitrackVideo')).parameterValue === 'true';
    const name = type === 'rtmp_common' ? String(raw.service || '') : '';
    return { type, name, lan: isLanHost(hostOf(raw.server)), enhanced: enabled && (name === 'Twitch' || Boolean(raw.multitrack_video_configuration_url)) };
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

  const isActive = async (sourceName) => Boolean((await obsCall('GetSourceActive', { sourceName })).videoActive);

  // Что лежит в сцене. null — сцены уже нет: сразу после RemoveScene OBS ещё отдаёт её в списке
  // сцен, а содержимое по имени уже не находит (код 600).
  async function sceneItems(sceneName) {
    try {
      return (await obsCall('GetSceneItemList', { sceneName })).sceneItems;
    } catch (e) {
      if (e.code === 600) return null;
      throw e;
    }
  }

  async function readScenes() {
    const { scenes } = await obsCall('GetSceneList');
    const list = [];
    for (const { sceneName, sceneUuid } of scenes) {
      const items = await sceneItems(sceneName);
      if (items) list.push({ name: sceneName, uuid: sceneUuid || null, items });
    }
    // Вложенные сцены: их картинку видно внутри других, и растянутая камера вылезла бы там.
    const all = await withGroups(list.flatMap((s) => s.items));
    const nested = new Set(all.filter((i) => !i.inputKind).map((i) => i.sourceName));
    return list.map((s) => ({ ...s, nested: nested.has(s.name) }));
  }

  async function withGroups(items) {
    const all = [...items];
    const groups = new Set(all.filter((i) => i.isGroup).map((i) => i.sourceName));
    for (const sceneName of groups) all.push(...(await obsCall('GetGroupSceneItemList', { sceneName })).sceneItems);
    return all;
  }

  // --- Дождаться камер ---
  // Что OBS сейчас открывает: размер картинки у такого источника ещё нулевой. По ссылке без
  // эфира SRS молча держит соединение, то есть «открывается» она вечно. Ждать там нечего, и это
  // не опасно: зависает OBS, только когда данные уже пошли.
  let inputsTouchedAt = 0;
  async function openingCameras() {
    const { inputs } = await obsCall('GetInputList', { inputKind: 'ffmpeg_source' });
    if (!inputs.length) return [];
    const streams = await getStreams().catch(() => null);
    const defaults = await getInputDefaults();
    const items = await withGroups((await readScenes()).flatMap((scene) => scene.items));
    const opening = [];
    for (const { inputName } of inputs) {
      const places = items.filter((i) => i.sourceName === inputName);
      if (!places.length || places.some((i) => i.sceneItemTransform.sourceWidth > 0)) continue;
      const s = { ...defaults, ...(await getInput(inputName)) };
      if (s.is_local_file || !s.input) continue;
      const link = parseStreamUrl(s.input);
      if (link && streams && isLanHost(hostOf(s.input)) && !streams.some((x) => x.name === link.stream)) continue;
      // На скрытой сцене такой источник картинки не даст и открытым — ждём, только если сами его трогали.
      const silent = (s.close_when_inactive || s.restart_on_activate) && !(await isActive(inputName));
      if (silent && now() - inputsTouchedAt > OPENING_MS) continue;
      opening.push(inputName);
    }
    return opening;
  }

  // Зовётся в начале каждого действия, до правок, от которых OBS может зависнуть.
  // Сразу после правки OBS ещё отдаёт прежний размер, поэтому «открыто» — это два раза подряд.
  async function camerasSettled() {
    const until = now() + OPENING_MS;
    for (let calm = 0; now() < until;) {
      const [name] = await openingCameras();
      calm = name ? 0 : calm + 1;
      if (calm === 2) break;
      if (name) step = `Жду, пока OBS откроет камеру «${name}» — не дольше ${OPENING_MS / 1000} секунд. Если менять раньше, OBS может зависнуть`;
      await wait(OPENING_STEP_MS);
    }
    step = null;
  }

  const below = (i, item) => i !== item && i.sceneItemEnabled && !AUDIO_KINDS.test(i.inputKind || '') && i.sceneItemIndex < item.sceneItemIndex;

  // Где лежит камера и одна ли она там. Скрытое соседство тоже считаем: игру, убранную
  // «глазиком» на минуту, растянутая камера закрыла бы, как только её вернут. Не мешают только
  // надписи и виджеты, лежащие выше камеры: они и поверх растянутой останутся на виду.
  async function placesOf(inputName, scenes, widgets) {
    const places = [];
    for (const scene of scenes) {
      const mine = scene.items.filter((i) => i.sourceName === inputName);
      if (!mine.length) continue;
      // Заглушка под камерой не мешает растянуть камеру: её и так видно, только пока камеры нет.
      const holders = [PLACEHOLDER_SCENE, getFallbackScene()];
      const pictures = scene.items.filter((i) => !AUDIO_KINDS.test(i.inputKind || '') && !(!i.inputKind && holders.includes(i.sourceName)));
      const caption = (i) => /^text_/.test(i.inputKind || '') || widgets.has(i.sourceName);
      const onAir = await isActive(scene.name);
      // Сцена с камерой вложена в другую, а там под ней что-то есть — зритель увидит это, а не
      // чёрное. Насколько оно большое, через вложение не сосчитать: считаем, что закрывает.
      const underParent = scene.nested && scenes.some((parent) => {
        const at = parent.items.find((i) => !i.inputKind && i.sourceName === scene.name);
        return at && parent.items.some((i) => below(i, at));
      });
      for (const item of mine) {
        const spot = coverRect(item.sceneItemTransform);
        places.push({
          index: item.sceneItemIndex,
          // Под камерой есть картинка во всё её место: связь пропадёт — зритель увидит её, а не
          // чёрное. Логотип в углу не в счёт. Размер картинки неизвестен — считаем, что закрывает.
          covered: underParent || scene.items.some((i) => {
            if (!below(i, item)) return false;
            const r = coverRect(i.sceneItemTransform);
            return !spot || !r || contains(r, spot);
          }),
          scene: scene.name,
          sceneUuid: scene.uuid,
          itemId: item.sceneItemId,
          transform: item.sceneItemTransform,
          visible: Boolean(item.sceneItemEnabled),
          alone: Boolean(item.sceneItemEnabled) && !scene.nested
            && pictures.every((i) => i === item || (caption(i) && i.sceneItemIndex > item.sceneItemIndex)),
          onAir,
        });
      }
    }
    return places;
  }

  // Камеры с телефона и всё остальное живое видео коллекции — в любых сценах, группах и
  // под «глазиком»: список источников у OBS общий.
  async function readSources(inputs, scenes) {
    const streams = await getStreams().catch(() => []);
    const defaults = await getInputDefaults();
    const sources = [];
    const otherVideo = [];
    const widgets = new Set();
    for (const { name, kind } of inputs) {
      if (kind === 'browser_source' && WIDGET_URL.test((await getInput(name)).url || '')) widgets.add(name);
    }
    for (const { name, uuid, kind } of inputs) {
      if (AUDIO_KINDS.test(kind) || STILL_KINDS.test(kind)) continue;
      if (widgets.has(name)) continue;
      if (kind !== 'ffmpeg_source') {
        otherVideo.push(name);
        continue;
      }
      const all = { ...defaults, ...(await getInput(name)) };
      if (all.is_local_file) continue; // ролик с диска — не живое видео
      const link = parseStreamUrl(all.input);
      if (!link) {
        if (all.input) otherVideo.push(name);
        continue;
      }
      const live = streams.find((s) => s.name === link.stream);
      sources.push({
        name,
        uuid,
        stream: link.stream,
        flv: link.flv,
        settings: {
          reconnect_delay_sec: Number(all.reconnect_delay_sec) || 10,
          restart_on_activate: Boolean(all.restart_on_activate),
          close_when_inactive: Boolean(all.close_when_inactive),
        },
        active: await isActive(name),
        places: await placesOf(name, scenes, widgets),
        live: Boolean(live),
        codec: (live && live.video && live.video.codec) || null,
        fps: live ? await streamFps(live) : null,
      });
    }
    return { sources, otherVideo };
  }

  async function snapshot() {
    const version = (await obsCall('GetVersion')).obsVersion;
    const { currentProfileName: profile, profiles } = await obsCall('GetProfileList');
    const { currentSceneCollectionName: collection, sceneCollections: collections } = await obsCall('GetSceneCollectionList');
    const mode = (await getParam('Output.Mode')).parameterValue;
    const params = await getParams(PARAMS);
    const home = encoderFile.find(profile, Object.fromEntries([['Output.Mode', mode], ...FOLDER_KEYS.map((k) => [k, params[k]])]));
    const folder = mode === 'Advanced' ? home : null;
    const scenes = await readScenes();
    const inputs = (await obsCall('GetInputList')).inputs
      .map((i) => ({ name: i.inputName, uuid: i.inputUuid || null, kind: i.unversionedInputKind || i.inputKind || '' }));
    const { sources, otherVideo } = await readSources(inputs, scenes);
    return {
      placeholder: pickPlaceholder(scenes),
      version,
      profile,
      profiles,
      collection,
      collections,
      scenes,
      inputs,
      mode,
      params,
      // OBS сам предлагает NVENC, только если нашёл рабочую видеокарту NVIDIA.
      nvenc: (await getParam('SimpleOutput.StreamEncoder')).defaultParameterValue === 'nvenc',
      home,
      folder,
      encoderFile: folder ? encoderFile.read(folder) : null,
      video: await obsCall('GetVideoSettings'),
      service: await readService(),
      busy: await readBusy(),
      otherVideo,
      sources,
      uplink: state.uplink && now() - state.uplink.at < UPLINK_DAYS * DAY_MS ? state.uplink : null,
    };
  }

  // Заглушку из «Заглушки при обрыве» кладём под камеру, только если в ней одни картинки и
  // надписи: звук или ролик в ней играли бы под камерой весь эфир.
  function pickPlaceholder(scenes) {
    const name = getFallbackScene();
    const scene = name && scenes.find((x) => x.name === name);
    if (!scene || !scene.items.length || !scene.items.every((i) => STILL_KINDS.test(i.inputKind || ''))) return null;
    return { name: scene.name, uuid: scene.uuid };
  }

  // --- Пересоздать кодер ---
  // Новый кодер OBS берёт только при смене профиля, поэтому уходим в пустой служебный
  // профиль и сразу обратно (~0,5 с, сцены и ключ на месте). Частоту звука служебному
  // профилю ставим ту же: иначе OBS покажет окно «Нужен перезапуск» и замрёт в ожидании.
  // Звать после camerasSettled(). meanwhile — что сделать, пока открыт служебный.
  async function rebuildOutputs(meanwhile = () => {}) {
    if (anyBusy(await readBusy())) throw new Error('в OBS начался эфир или запись — попробуй после');
    const { currentProfileName: own, profiles } = await obsCall('GetProfileList');
    // Остался от OBS, который закрыли посередине: второй с тем же именем OBS не создаст.
    if (profiles.includes(TEMP_PROFILE)) await change('RemoveProfile', { profileName: TEMP_PROFILE });
    state.rebuild = { own, audio: await getParams(AUDIO_PARAMS) };
    save();
    step = 'OBS заново запускает кодер';
    await change('CreateProfile', { profileName: TEMP_PROFILE });
    // CreateProfile отвечает сразу, а профиль меняется чуть позже.
    for (let i = 0; (await obsCall('GetProfileList')).currentProfileName !== TEMP_PROFILE; i += 1) {
      if (i === 100) throw new Error('OBS не открыл служебный профиль');
      await wait(50);
    }
    meanwhile();
    await leaveTempProfile();
  }

  // Вернуться из служебного профиля. Зовётся и отдельно: если панель остановили ровно
  // посередине, OBS остался бы в пустом профиле — доделываем это при первом же чтении.
  async function finishRebuild() {
    if (!state.rebuild) return;
    await camerasSettled();
    await leaveTempProfile();
  }
  async function leaveTempProfile() {
    const { own, audio } = state.rebuild;
    const list = await obsCall('GetProfileList');
    if (list.currentProfileName === TEMP_PROFILE) {
      for (const [key, value] of Object.entries(audio)) await setParam(key, value);
      await change('SetCurrentProfile', { profileName: own });
    }
    if (list.profiles.includes(TEMP_PROFILE)) await change('RemoveProfile', { profileName: TEMP_PROFILE });
    state.rebuild = null;
    save();
  }

  // Метку через obs-websocket пишет сам OBS, мы видим её в файле — значит, папка та самая.
  async function writeEncoderFile(snap, text) {
    const mark = `m${now()}`;
    state.mark = true;
    save();
    await setParam(MARK_KEY, mark);
    const ours = encoderFile.hasMark(snap.folder, MARK_KEY, mark);
    await wipeMark();
    if (!ours) throw new Error('не нашёл папку этого OBS');
    encoderFile.write(snap.folder, text);
  }
  async function wipeMark() {
    await setParam(MARK_KEY, null);
    state.mark = false;
    save();
  }

  const canvasOf = (snap) => ({ width: snap.video.baseWidth, height: snap.video.baseHeight });

  async function setInput(data) {
    inputsTouchedAt = now();
    await change('SetInputSettings', data);
  }

  // OBS убили посреди записи — basic.ini остаётся пустым. Копию делаем, пока он цел.
  function keepProfileCopy(snap) {
    if (!snap.home) return;
    try {
      encoderFile.keepCopy(snap.home);
    } catch (e) {
      log('warn', `копия профиля не сохранилась: ${e.message}`);
    }
  }

  // Между чтением OBS и правкой стример мог переключить сцену или начать эфир.
  async function keepOffAir(sourceName) {
    if (anyBusy(await readBusy()) && await isActive(sourceName)) throw new Error('сейчас это на экране — попробуй позже');
  }

  // --- Правки ---
  async function applyOp(op, snap) {
    const inProfile = { profile: snap.profile, collection: null };
    const inScenes = { profile: null, collection: snap.collection };
    if (op.type === 'param') {
      const key = `${op.cat}.${op.name}`;
      const entry = { ...inProfile, key: `param:${key}`, kind: 'param', param: key, rebuild: Boolean(op.rebuild || op.rebuildBack) };
      const saved = remember(entry, (await getParam(key)).parameterValue, op.value);
      await tracked([saved], () => setParam(key, op.value));
    } else if (op.type === 'fps') {
      const v = await obsCall('GetVideoSettings');
      const saved = remember(
        { ...inProfile, key: 'fps', kind: 'fps', params: await getParams(FPS_PARAMS) },
        { num: v.fpsNumerator, den: v.fpsDenominator },
        { num: op.num, den: op.den },
      );
      await tracked([saved], () => setVideo({ fpsNumerator: op.num, fpsDenominator: op.den }));
    } else if (op.type === 'size') {
      const v = await obsCall('GetVideoSettings');
      const saved = remember({ ...inProfile, key: 'size', kind: 'size' }, { width: v.outputWidth, height: v.outputHeight }, { width: op.width, height: op.height });
      await tracked([saved], () => setVideo({ outputWidth: op.width, outputHeight: op.height }));
    } else if (op.type === 'input') {
      await keepOffAir(op.input);
      const current = await getInput(op.input);
      const defaults = await getInputDefaults();
      const saved = Object.entries(op.settings).map(([setting, value]) => {
        const entry = { ...inScenes, key: `input:${op.inputUuid || op.input}:${setting}`, kind: 'input', input: op.input, inputUuid: op.inputUuid, setting, fallback: defaults[setting] ?? false };
        return remember(entry, current[setting] ?? null, value);
      });
      await tracked(saved, () => setInput({ inputName: op.input, inputSettings: op.settings, overlay: true }));
    } else if (op.type === 'transform') {
      await keepOffAir(op.scene);
      const t = await getTransform(op);
      const entry = {
        ...inScenes,
        key: `transform:${op.sceneUuid || op.scene}:${op.itemId}`,
        kind: 'transform',
        scene: op.scene,
        sceneUuid: op.sceneUuid,
        itemId: op.itemId,
        input: op.input,
        inputUuid: op.inputUuid,
        canvas: canvasOf(snap),
      };
      const saved = remember(entry, Object.fromEntries(Object.keys(op.values).map((k) => [k, t[k]])), op.values);
      await tracked([saved], () => change('SetSceneItemTransform', { sceneName: op.scene, sceneItemId: op.itemId, sceneItemTransform: op.values }));
      await followCamera(op);
    } else if (op.type === 'layer') {
      await addLayer(op, snap, inScenes);
    }
  }

  // --- Заглушка под камерой ---
  const sceneList = async () => (await obsCall('GetSceneList')).scenes;
  const findScene = (scenes, uuid, name) => scenes.find((x) => (uuid && x.sceneUuid ? x.sceneUuid === uuid : x.sceneName === name));

  // Слой ложится в прямоугольник камеры. Своя заставка — во всю рамку: фон у неё чёрный, как
  // холст, и камера стоймя посреди рамки не сделает надпись мелкой.
  const layerTransform = (t, own) => {
    const rect = coverRect(t, { box: own });
    return rect && {
      positionX: rect.x, positionY: rect.y, alignment: 5,
      boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsAlignment: 0, boundsWidth: rect.width, boundsHeight: rect.height,
    };
  };
  const layerKey = (op) => `layer:${op.sceneUuid || op.scene}:${op.itemId}`;

  // Новый слой появляется скрытым и включается последним: сорвётся посередине — не ляжет
  // поверх камеры, а «Вернуть» его уберёт. Прошлое нажатие сорвалось — доделываем тот же
  // слой, а не кладём второй: о первом запас бы забыл.
  async function addLayer(op, snap, inScenes) {
    const items = (await sceneItems(op.scene)) || [];
    const camera = items.find((i) => i.sceneItemId === op.itemId && i.sourceName === op.input);
    if (!camera) throw new Error(`камеры «${op.input}» больше нет в сцене «${op.scene}»`);
    const old = state.entries.find((e) => e.key === layerKey(op) && e.collection === snap.collection);
    const oldId = old ? await layerItemId(old) : null;
    let saved = old;
    if (oldId == null) {
      const holder = (op.placeholder && findScene(await sceneList(), op.placeholder.uuid, op.placeholder.name))
        ? op.placeholder : await builtInPlaceholder(snap, inScenes);
      saved = remember({
        ...inScenes, key: layerKey(op), kind: 'layer', scene: op.scene, sceneUuid: op.sceneUuid, cameraId: op.itemId,
        source: holder.name, sourceUuid: holder.uuid || null, own: holder.name === PLACEHOLDER_SCENE, itemId: null,
      }, false, true);
    }
    // Где камера сейчас: «растянуть» могли сделать в это же нажатие.
    const values = layerTransform(camera.sceneItemTransform, saved.own);
    if (!values) throw new Error('пока не видно, где камера на экране — включи телефон и повтори');
    await tracked([saved], async () => {
      let id = oldId;
      if (id == null) {
        id = (await change('CreateSceneItem', { sceneName: op.scene, sourceName: saved.source, sceneItemEnabled: false })).sceneItemId;
        saved.itemId = id;
        save();
      }
      const layer = items.find((i) => i.sceneItemId === id);
      // Новый слой OBS кладёт наверх. Уже лежит под камерой — не двигаем: встал бы над ней.
      if (!layer || layer.sceneItemIndex > camera.sceneItemIndex) {
        await change('SetSceneItemIndex', { sceneName: op.scene, sceneItemId: id, sceneItemIndex: camera.sceneItemIndex });
      }
      await change('SetSceneItemTransform', { sceneName: op.scene, sceneItemId: id, sceneItemTransform: values });
      await change('SetSceneItemEnabled', { sceneName: op.scene, sceneItemId: id, sceneItemEnabled: true });
    });
  }

  // Панель сдвинула или растянула камеру — свои слои под ней переносим следом.
  async function followCamera(where) {
    const same = (e) => e.kind === 'layer' && e.cameraId === where.itemId
      && (e.sceneUuid && where.sceneUuid ? e.sceneUuid === where.sceneUuid : e.scene === where.scene);
    for (const entry of state.entries.filter(same)) {
      try {
        const camera = ((await sceneItems(entry.scene)) || []).find((i) => i.sceneItemId === entry.cameraId);
        const values = camera && layerTransform(camera.sceneItemTransform, entry.own);
        const id = values ? await layerItemId(entry) : null;
        if (id != null) await change('SetSceneItemTransform', { sceneName: entry.scene, sceneItemId: id, sceneItemTransform: values });
      } catch (e) {
        log('warn', `заглушка не пошла следом за камерой: ${whyFailed(e)}`);
      }
    }
  }

  // Камеру убирает «Вернуть как было» в obs-camera.js: слой под ней остался бы на экране один, а
  // запас про неё — без хозяина. inputUuid — когда источник удаляют совсем, layerOnly — когда камеру
  // только прячут: про её размер и настройки помним дальше.
  async function dropTraces({ scene, sceneUuid, itemId, inputUuid, layerOnly = false }) {
    const here = (e) => (e.sceneUuid && sceneUuid ? e.sceneUuid === sceneUuid : e.scene === scene);
    const layers = state.entries.filter((e) => e.kind === 'layer' && e.cameraId === itemId && here(e));
    for (const entry of layers) {
      if (scene) entry.scene = scene; // сцену могли переименовать: нашли её по uuid, а слой ищется по имени
      const id = await layerItemId(entry);
      if (id != null) await change('RemoveSceneItem', { sceneName: entry.scene, sceneItemId: id });
    }
    const about = (e) => layers.includes(e) || (!layerOnly && e.kind === 'transform' && e.itemId === itemId && here(e))
      || (inputUuid && e.kind === 'input' && e.inputUuid === inputUuid);
    forget(state.entries.filter(about));
  }

  // Своя заставка: чёрный фон и надпись посередине. Уже есть (прошлое «Исправить») — берём её.
  async function builtInPlaceholder(snap, inScenes) {
    const have = findScene(await sceneList(), null, PLACEHOLDER_SCENE);
    if (have) return { name: have.sceneName, uuid: have.sceneUuid || null };
    const taken = new Set((await obsCall('GetInputList')).inputs.map((i) => i.inputName));
    const names = { back: `${PLACEHOLDER_SCENE}: фон`, text: `${PLACEHOLDER_SCENE}: надпись` };
    const entry = {
      ...inScenes, key: 'scene:placeholder', kind: 'scene', scene: PLACEHOLDER_SCENE, sceneUuid: null,
      inputs: Object.values(names).filter((n) => !taken.has(n)), // чужие с тем же именем не удаляем
    };
    const saved = remember(entry, false, true);
    await tracked([saved], async () => {
      saved.sceneUuid = (await change('CreateScene', { sceneName: PLACEHOLDER_SCENE })).sceneUuid || null;
      save();
      const { inputKinds } = await obsCall('GetInputKindList', { unversioned: false });
      const kind = (re) => inputKinds.filter((k) => re.test(k)).pop();
      const { baseWidth: w, baseHeight: h } = snap.video;
      const add = async (name, inputKind, inputSettings) => (taken.has(name)
        ? change('CreateSceneItem', { sceneName: PLACEHOLDER_SCENE, sourceName: name })
        : change('CreateInput', { sceneName: PLACEHOLDER_SCENE, inputName: name, inputKind, inputSettings }));
      await add(names.back, kind(/^color_source/), { color: 0xFF000000, width: w, height: h });
      const text = kind(/^text_gdiplus/) || kind(/^text_ft2_source/);
      if (!text) return;
      const size = Math.round(h / 14); // «Скоро вернусь» ≈ 0,43 высоты — уже камеры стоймя (0,56)
      const { sceneItemId } = await add(names.text, text, /^text_gdiplus/.test(text)
        ? { text: PLACEHOLDER_TEXT, font: { face: 'Arial', size, style: 'Regular', flags: 0 }, color: 0xFFFFFF, align: 'center', valign: 'center' }
        : { text: PLACEHOLDER_TEXT, font: { face: 'Sans Serif', size, style: 'Regular', flags: 0 }, color1: 0xFFFFFFFF, color2: 0xFFFFFFFF });
      await change('SetSceneItemTransform', { sceneName: PLACEHOLDER_SCENE, sceneItemId, sceneItemTransform: { alignment: 0, positionX: w / 2, positionY: h / 2 } });
    });
    return { name: PLACEHOLDER_SCENE, uuid: saved.sceneUuid };
  }

  async function layerItemId(entry) {
    if (!findScene(await sceneList(), entry.sceneUuid, entry.scene)) return null;
    const same = (i) => (entry.sourceUuid && i.sourceUuid ? i.sourceUuid === entry.sourceUuid : i.sourceName === entry.source);
    const item = ((await sceneItems(entry.scene)) || []).find((i) => same(i) && (entry.itemId == null || i.sceneItemId === entry.itemId));
    return item ? item.sceneItemId : null;
  }

  // Свою сцену убираем, только если она больше нигде не нужна: человек мог положить её и сам.
  async function removePlaceholderScene(entry) {
    const scenes = await sceneList();
    const own = findScene(scenes, entry.sceneUuid, entry.scene);
    if (!own) return;
    const name = own.sceneName;
    if (getFallbackScene() === name) throw new Error('её выбрал переключатель «Заглушка при обрыве» — выбери там другую сцену и повтори');
    if ((await obsCall('GetCurrentProgramScene')).currentProgramSceneName === name) throw new Error('она сейчас в эфире — переключи сцену и повтори');
    for (const scene of scenes) {
      if (scene.sceneName === name) continue;
      if (((await sceneItems(scene.sceneName)) || []).some((i) => i.sourceName === name)) throw new Error(`она лежит в сцене «${scene.sceneName}» — убери её там и повтори`);
    }
    const left = new Set((await obsCall('GetInputList')).inputs.map((i) => i.inputName));
    for (const input of entry.inputs || []) if (left.has(input)) await change('RemoveInput', { inputName: input });
    await change('RemoveScene', { sceneName: name });
  }

  // Файл кодера один на несколько пунктов — собираем правки и пишем его один раз.
  async function applyEncoderFile(ops, snap) {
    const fresh = ops.find((op) => op.fresh);
    const data = fresh ? { ...fresh.patch } : { ...snap.encoderFile.data };
    for (const op of ops) if (op !== fresh) Object.assign(data, op.patch);
    const text = JSON.stringify(data);
    const saved = remember({ profile: snap.profile, collection: null, key: 'encoderFile', kind: 'encoderFile' }, snap.encoderFile.text, text);
    await tracked([saved], () => writeEncoderFile(snap, text));
  }

  // Кому для возврата нужен новый кодер. Новые числа из файла OBS подхватит сам при старте
  // эфира, а убранные останутся в старом кодере.
  function needsRebuild(entry) {
    if (entry.kind !== 'encoderFile') return Boolean(entry.rebuild);
    const before = parseJson(entry.before);
    return Object.keys(parseJson(entry.after)).some((key) => !(key in before));
  }

  async function fix(ids) {
    await camerasSettled(); // заодно узнаем размер камеры: без него «меньше экрана» не видно
    const snap = await snapshot();
    const wanted = assess(snap).items.filter((i) => i.ops && (ids === 'all' || ids.includes(i.id)));
    const items = wanted.filter((i) => !i.later);
    const failed = [];
    let silent = null; // OBS замолчал — остальное не трогаем, иначе ждать по 20 с на каждом шаге
    const fail = (item, e) => {
      if (e.noAnswer) silent = e;
      failed.push({ id: item.id, title: item.title, error: whyFailed(e) });
      log('error', `«${item.title}» не исправилось: ${whyFailed(e)}`);
    };
    const isFailed = (item) => failed.some((f) => f.id === item.id);
    if (items.length) keepProfileCopy(snap);

    const fileItems = items.filter((i) => i.ops.some((op) => op.type === 'encoderFile'));
    if (fileItems.length) {
      try {
        await applyEncoderFile(fileItems.flatMap((i) => i.ops.filter((op) => op.type === 'encoderFile')), snap);
      } catch (e) {
        fileItems.forEach((i) => fail(i, e));
      }
    }
    let rebuild = null;
    const apply = async (list) => {
      for (const item of list) {
        if (isFailed(item)) continue;
        try {
          if (silent) throw silent;
          for (const op of item.ops.filter((o) => o.type !== 'encoderFile')) {
            await applyOp(op, snap);
            if (op.rebuild) rebuild = { item, op };
          }
        } catch (e) {
          fail(item, e);
        }
      }
    };
    const reopens = (item) => item.ops.some((op) => op.type === 'input');
    await apply(items.filter((i) => !reopens(i)));
    if (rebuild && !silent && !isFailed(rebuild.item)) {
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
    await apply(items.filter(reopens));
    if (failed.length && !silent) await dropUntouched(snap);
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
      case 'layer': return (await layerItemId(entry)) != null;
      case 'scene': return Boolean(findScene(await sceneList(), entry.sceneUuid, entry.scene));
      default: return undefined;
    }
  }
  async function readEntry(entry, snap) {
    if (entry.kind !== 'encoderFile') return readCurrent(entry);
    const file = snap.folder && encoderFile.read(snap.folder);
    if (!file) throw new Error('не вижу файла настроек кодера');
    return file.text;
  }

  // Что в OBS сейчас: прежнее значение, наше или чужое.
  async function look(entry, snap) {
    const current = await readEntry(entry, snap);
    fitCanvas(entry, current, canvasOf(snap));
    const is = (v) => sameValue(entry, current, v);
    return { current, isBefore: is(entry.before), isOurs: is(entry.after) || ('prev' in entry && is(entry.prev)) };
  }

  // --- Куда возвращать ---
  // Источник и сцену узнаём по uuid: переименованные остаются собой. Имя — только для
  // старых OBS, которые uuid не отдают.
  const findBy = (list, uuid, name) => list.find((x) => (uuid && x.uuid ? x.uuid === uuid : x.name === name));
  function findTarget(entry, snap) {
    const input = findBy(snap.inputs, entry.inputUuid, entry.input);
    if (entry.kind === 'input') return { input };
    const scene = findBy(snap.scenes, entry.sceneUuid, entry.scene);
    const item = scene && input && scene.items.find((i) => i.sceneItemId === entry.itemId && i.sourceName === input.name);
    return { input, scene, item };
  }

  // Чего для этой записи больше нет в OBS. null — всё на месте. Судим только по полным
  // спискам самого OBS: ошибка или молчание — не «удалили».
  function lostWhy(entry, snap) {
    if (entry.profile && !snap.profiles.includes(entry.profile)) return `Профиля «${entry.profile}» больше нет в OBS`;
    if (entry.collection && !snap.collections.includes(entry.collection)) return `Коллекции сцен «${entry.collection}» больше нет в OBS`;
    if (!entry.collection || entry.collection !== snap.collection) return null;
    // Слой и своя сцена: нет их в OBS — значит, уже убраны, возвращать нечего.
    if (entry.kind === 'layer' || entry.kind === 'scene') return null;
    const { input, scene, item } = findTarget(entry, snap);
    if (!input) return `Источника «${entry.input}» больше нет в OBS`;
    if (entry.kind === 'input' || item) return null;
    return scene ? `Камеры «${entry.input}» больше нет в сцене «${entry.scene}»` : `Сцены «${entry.scene}» больше нет в OBS`;
  }

  const belongs = (snap) => (e) => (!e.profile || e.profile === snap.profile)
    && (!e.collection || e.collection === snap.collection) && !lostWhy(e, snap);

  const taken = (entry, place) => state.entries.some((e) => e !== entry && e.key === entry.key && e.profile === place.profile && e.collection === place.collection);

  // Подтянуть нынешние имена. Переименованную коллекцию узнаём сами: uuid источника в ней тот же.
  function syncNames(snap) {
    for (const entry of state.entries.filter((e) => e.collection)) {
      const { input, scene, item } = findTarget(entry, snap);
      if (!snap.collections.includes(entry.collection) && entry.inputUuid && input && input.uuid === entry.inputUuid
        && (entry.kind === 'input' || item) && !taken(entry, { profile: null, collection: snap.collection })) entry.collection = snap.collection;
      if (entry.collection !== snap.collection) continue;
      if (input) entry.input = input.name;
      if (scene) entry.scene = scene.name;
    }
  }

  // Профиль при переименовании OBS собирает заново, общей приметы у старого и нового нет.
  // Поэтому «это он и есть» говорит человек, открыв его (restore с adopt).
  const canAdopt = (entry, snap) => Boolean(entry.profile && !snap.profiles.includes(entry.profile) && !taken(entry, { profile: snap.profile, collection: null }));

  // Правка сорвалась на полпути: запись в запасе есть, а в OBS ничего не поменялось.
  async function dropUntouched(snap) {
    // Сорвалось на смене профиля — открыт служебный, его значения ничего не говорят о нашем.
    if ((await obsCall('GetProfileList')).currentProfileName !== snap.profile) return;
    const idle = [];
    for (const entry of state.entries.filter((e) => !e.doubt && belongs(snap)(e))) {
      const seen = await look(entry, snap).catch(() => null);
      if (seen && seen.isBefore) idle.push(entry);
    }
    forget(idle);
  }

  async function writeBack(entry, snap) {
    const v = entry.before;
    switch (entry.kind) {
      case 'param': return setParam(entry.param, v);
      case 'fps':
        await setVideo({ fpsNumerator: v.num, fpsDenominator: v.den });
        // Вид (FPSType) — последним: по нему видно, что прошлый возврат не дошёл до конца.
        for (const key of [...FPS_PARAMS].reverse()) await setParam(key, entry.params[key] ?? null);
        return undefined;
      case 'size': return setVideo({ outputWidth: v.width, outputHeight: v.height });
      case 'encoderFile': return writeEncoderFile(snap, v);
      case 'transform': {
        // Нулевой размер рамки OBS не принимает, а без рамки он и не нужен.
        const values = Object.fromEntries(Object.entries(v).filter(([k, x]) => !(/^bounds(Width|Height)$/.test(k) && x < 1)));
        await keepOffAir(entry.scene);
        await change('SetSceneItemTransform', { sceneName: entry.scene, sceneItemId: entry.itemId, sceneItemTransform: values });
        return followCamera(entry);
      }
      case 'layer': {
        await keepOffAir(entry.scene);
        const id = await layerItemId(entry);
        return id == null ? undefined : change('RemoveSceneItem', { sceneName: entry.scene, sceneItemId: id });
      }
      case 'scene': return removePlaceholderScene(entry);
      default: return undefined;
    }
  }

  // Одним запросом на источник: каждая правка открывает ссылку заново. Значение, которого
  // раньше не было, надо убрать совсем — наложением (overlay) это не сделать. Ссылку берём
  // нынешнюю: её могло поменять «Улучшение картинки».
  async function writeBackInput(input, entries) {
    await keepOffAir(input);
    const inputSettings = { ...(await getInput(input)) };
    for (const e of entries) {
      if (e.before === null) delete inputSettings[e.setting];
      else inputSettings[e.setting] = e.before;
    }
    await setInput({ inputName: input, inputSettings, overlay: false });
  }

  // Частота уже прежняя, а записана ещё дробью, как её оставил SetVideoSettings: возврат
  // оборвали посередине.
  const fpsHalfBack = async (entry) => entry.kind === 'fps' && entry.params['Video.FPSType'] !== '2'
    && (await getParam('Video.FPSType')).parameterValue === '2';

  async function restore({ force = false, adopt = false } = {}) {
    if (state.entries.length) await camerasSettled();
    const snap = await snapshot();
    syncNames(snap);
    if (adopt) for (const e of state.entries) if (canAdopt(e, snap)) e.profile = snap.profile;
    const here = state.entries.filter(belongs(snap));
    // Возвращать некуда — так и говорим. Сами не забываем: удаление в OBS можно отменить.
    const failed = [...new Set(state.entries.map((e) => lostWhy(e, snap)).filter(Boolean))]
      .map((title) => ({ title, error: 'не вернул, прежние значения сохранил' }));
    const busy = anyBusy(snap.busy);
    const gone = [];
    let later = 0;
    let todo = [];
    for (const entry of here) {
      try {
        // Пока идёт эфир, можно трогать только то, чего нет на экране.
        const inScene = ['transform', 'layer', 'scene'].includes(entry.kind);
        const free = !busy || (inScene && !(await isActive(entry.scene))) || (entry.kind === 'input' && !(await isActive(entry.input)));
        if (!free) {
          later += 1;
          continue;
        }
        delete entry.conflict;
        const { current, isBefore, isOurs } = await look(entry, snap);
        if (isBefore && entry.doubt) later += 1; // OBS ещё может выполнить нашу правку — рано забывать
        else if (isBefore && !(await fpsHalfBack(entry))) gone.push(entry);
        else if (!force && !isOurs && !isBefore) entry.conflict = { now: current };
        else todo.push(entry);
      } catch (e) {
        failed.push({ title: labelOf(entry), error: `не вернул: ${e.message}` });
      }
    }
    // Кодер и его настройки — одно целое: числа процессорного кодера видеокарте не годятся.
    const pair = (e) => e.key === 'encoderFile' || e.key === 'param:AdvOut.Encoder';
    if (here.some((e) => pair(e) && e.conflict)) {
      todo.filter(pair).forEach((e) => { e.conflict = { now: e.after }; });
      todo = todo.filter((e) => !pair(e));
    }

    if (todo.length) keepProfileCopy(snap);
    const done = [];
    let silent = null;
    const attempt = async (entries, title, run) => {
      try {
        if (silent) throw silent;
        await run();
        done.push(...entries);
      } catch (e) {
        if (e.noAnswer) silent = e;
        failed.push({ title, error: whyFailed(e) });
        log('error', `не вернулось (${title}): ${whyFailed(e)}`);
      }
    };
    // Свою сцену — последней: пока под камерами лежат слои, она ещё нужна.
    const late = (e) => (e.kind === 'scene' ? 1 : 0);
    for (const entry of todo.filter((e) => e.kind !== 'input').sort((a, b) => late(a) - late(b))) {
      await attempt([entry], labelOf(entry), () => writeBack(entry, snap));
    }
    if (done.some(needsRebuild)) await attempt([], 'Кодер', rebuildOutputs);
    const inputs = todo.filter((e) => e.kind === 'input');
    for (const input of new Set(inputs.map((e) => e.input))) {
      const own = inputs.filter((e) => e.input === input);
      await attempt(own, `Камера «${input}»`, () => writeBackInput(input, own));
    }
    forget([...done, ...gone]);
    if (done.length) log('info', `возвращены прежние настройки OBS: ${done.map(labelOf).join('; ')}`);
    return { action: 'restore', done: done.length, failed, later, mine: here.filter((e) => e.conflict).length };
  }

  // «Оставить моё» — забыть запас для того, что человек поменял сам.
  // Забываем только то, о чём спрашивали. Прежние значения удалённого источника ждут своего
  // «Забыть»: удаление в OBS ещё могут отменить.
  async function keepMine() {
    const snap = await snapshot();
    syncNames(snap);
    forget(state.entries.filter((e) => e.conflict && !lostWhy(e, snap)));
  }

  // «Забыть» — только то, чему в OBS и сейчас нет места: пока человек думал, удалённый
  // источник мог вернуться.
  async function forgetLost() {
    const snap = await snapshot();
    syncNames(snap);
    forget(state.entries.filter((e) => lostWhy(e, snap)));
  }

  // Человек мог ещё раз поменять то, о чём мы спрашиваем, — или вернуть сам. А про правку, на
  // которую OBS не ответил, только сейчас и узнаём, выполнил ли он её.
  async function recheck(snap) {
    const gone = [];
    const clear = [];
    for (const entry of state.entries.filter((e) => (e.conflict || e.doubt) && belongs(snap)(e))) {
      const seen = await look(entry, snap).catch(() => null);
      if (!seen) continue;
      const { current, isBefore, isOurs } = seen;
      if (entry.doubt && !sameValue(entry, current, entry.after) && (isBefore || isOurs)) {
        // Прежнее на месте. Не выполнил совсем или ещё не успел — решаем со второго взгляда.
        if (entry.doubt === true) entry.doubt = now();
        if (now() - entry.doubt < DOUBT_MS) continue;
        if (isBefore) gone.push(entry);
        else entry.after = entry.prev;
      }
      if (entry.doubt) clear.push(entry);
      else if (isBefore) gone.push(entry);
      else entry.conflict = { now: current };
    }
    trust(clear);
    if (gone.length) forget(gone);
  }

  // --- OBS потерял профиль ---
  // Файл профиля OBS читает, открывая его, а закрывая — переписывает. Поэтому копию кладём,
  // пока открыт служебный.
  async function revive() {
    await camerasSettled();
    const { currentProfileName: own, profiles } = await obsCall('GetProfileList');
    const lost = encoderFile.findLost(own);
    if (!lost) throw new Error('копии профиля нет');
    if (!profiles.includes(lost.name)) throw new Error('закрой OBS, открой снова и повтори');
    await rebuildOutputs(() => {
      encoderFile.putCopyBack(lost.folder);
      const audio = Object.fromEntries(AUDIO_PARAMS.map((key) => [key, lost.copy[key] ?? state.rebuild.audio[key]]));
      state.rebuild = { own: lost.name, audio };
      for (const entry of state.entries) if (entry.profile === own) entry.profile = lost.name;
      save();
    });
    log('info', `профиль «${own}» OBS потерял, вернул из копии: «${lost.name}»`);
    return { action: 'revive', done: 1, failed: [], later: 0, name: lost.name, empty: lost.name === own ? null : own };
  }

  async function dropCopy() {
    const lost = encoderFile.findLost((await obsCall('GetProfileList')).currentProfileName);
    if (lost) encoderFile.dropCopy(lost.folder);
  }

  // --- Для страницы ---
  function savedView(snap) {
    const mineHere = belongs(snap);
    const rows = state.entries.map((e) => ({ e, lost: lostWhy(e, snap) })).filter(({ e, lost }) => lost || describe(e, e.before));
    return rows.map(({ e, lost }) => ({
      label: labelOf(e),
      from: String((describe(e, e.before) || [])[1] ?? 'прежнее'),
      to: String((describe(e, e.after) || [])[1] ?? 'новое'),
      mine: e.conflict && !lost ? String(describe(e, e.conflict.now)[1]) : null,
      lost,
      canAdopt: canAdopt(e, snap),
      elsewhere: lost || mineHere(e) ? null : e.profile ? `профиль «${e.profile}»` : `коллекция сцен «${e.collection}»`,
    }));
  }

  async function view(result = null) {
    await finishRebuild();
    if (state.mark) await wipeMark(); // панель остановили или OBS замер, пока метка стояла
    const snap = await snapshot();
    // Пока не решили, что делать с потерянным профилем, пустой не обсуждаем и не правим: запас
    // прежних значений относится к потерянному, а от первой же правки копия устареет.
    if (encoderFile.findLost(snap.profile)) return { emptied: snap.profile, items: [], notes: [], saved: [], result };
    syncNames(snap);
    await recheck(snap);
    const { items, notes, output, canMeasure } = assess(snap);
    const busy = snap.busy.stream ? 'stream' : snap.busy.record ? 'record' : snap.busy.other ? 'other' : null;
    return {
      items: items.map(({ ops, live, ...item }) => ({ ...item, canFix: Boolean(ops) })),
      notes,
      summary: {
        side: output.side,
        fps: framesText(output.fps),
        kbps: snap.service.enhanced ? null : output.kbps,
        encoder: snap.service.enhanced ? null : encoderName(output.encoder),
      },
      busy,
      uplink: snap.uplink,
      canMeasure,
      opening: snap.sources.filter((s) => cameraOpening(s)).map((s) => s.name),
      saved: savedView(snap),
      result: result && { ...result, busy },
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
  // Любая кнопка, кроме двух о самом профиле: сначала надо решить, что с потерянным.
  const act = (run) => exclusive(async () => {
    await finishRebuild();
    if (encoderFile.findLost((await obsCall('GetProfileList')).currentProfileName)) return view();
    return view(await run());
  });
  return {
    step: () => step,
    exclusive, // добавление камеры (obs-camera.js) не должно попасть между нашими правками
    dropTraces,
    view() {
      reading = reading || exclusive(() => view()).finally(() => { reading = null; });
      return reading;
    },
    fix: (ids) => act(() => fix(ids)),
    restore: (opts) => act(() => restore(opts)),
    keepMine: () => act(keepMine),
    forgetLost: () => act(forgetLost),
    revive: () => exclusive(async () => { await finishRebuild(); return view(await revive()); }),
    dropCopy: () => exclusive(async () => { await dropCopy(); return view(); }),
    measure: () => exclusive(async () => { await measure(); return view(); }),
  };
}

// Кнопку называем явно ({"restore": true}): пустой запрос ничего не делает. JSON — потому что
// его чужой сайт без разрешения панели отправить не может, в отличие от простого текста.
function mountObsPicture(app, picture) {
  const reply = (run) => async (req, res) => {
    try {
      res.json(await run(req.body || {}));
    } catch (e) {
      res.status(e.status || 502).json({ error: e.message });
    }
  };
  const unclear = () => Object.assign(new Error('непонятный запрос — обнови страницу панели'), { status: 400 });
  const jsonOnly = (req, res, next) => (req.is('application/json') ? next() : res.status(415).json({ error: unclear().message }));
  const post = (name, run) => app.post(`/api/obs/picture/${name}`, ownPageOnly, jsonOnly, reply(run));

  const restoreActions = {
    restore: () => picture.restore(),
    force: () => picture.restore({ force: true }),
    adopt: () => picture.restore({ adopt: true }),
    keepMine: () => picture.keepMine(),
    forgetLost: () => picture.forgetLost(),
    revive: () => picture.revive(),
    dropCopy: () => picture.dropCopy(),
  };
  app.get('/api/obs/picture', reply(() => picture.view()));
  app.get('/api/obs/picture/step', reply(() => ({ step: picture.step() })));
  post('fix', (body) => {
    if (body.all === true) return picture.fix('all');
    if (!Array.isArray(body.ids) || !body.ids.length) throw unclear();
    return picture.fix(body.ids.map(String));
  });
  post('restore', (body) => {
    const asked = Object.keys(restoreActions).filter((name) => body[name] === true);
    if (asked.length !== 1) throw unclear();
    return restoreActions[asked[0]]();
  });
  post('measure', (body) => {
    if (body.measure !== true) throw unclear();
    return picture.measure();
  });
}

module.exports = { createObsPicture, mountObsPicture, TEMP_PROFILE, onCanvas, same };
