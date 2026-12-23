// «Улучшение картинки»: что воркер сейчас делает и куда смотреть OBS.
//
// Воркер (enhance/app/main.py) решает сам: вход 1080p и выше не трогает и ничего не
// публикует — OBS остаётся на исходном потоке; вход меньше — увеличивает и публикует
// <стрим>_enh. Своё состояние он пишет в лог строками STATE (сразу при смене) и
// STATS (раз в 5 с) — их и читает панель.
//
// Переключение OBS — сменой ссылки в медиаисточнике: фильтры, звук и место камеры
// остаются те же. Пока источник переподключается (около секунды), он пуст — под ним
// кладём «мост»: временную копию источника со старой ссылкой, без звука. Зритель
// видит живую картинку до самого переключения, а не чёрное или заглушку.

'use strict';

const ENHANCE_SUFFIX = '_enh';
const enhancedName = (name) => `${name}${ENHANCE_SUFFIX}`;
const isEnhancedName = (name) => typeof name === 'string' && name.endsWith(ENHANCE_SUFFIX);

// Цель эксперта. auto — 1080p (выше Twitch не принимает); старые значения панели
// (same, 1080) и мусор — как auto.
const ENHANCE_TARGETS = ['auto', '1440', '2160'];

function enhanceOptions(body) {
  const b = body || {};
  return {
    target: ENHANCE_TARGETS.includes(String(b.target)) ? String(b.target) : 'auto',
    smooth: b.smooth === true,
  };
}

// Переменные окружения воркера: только стрим, цель и плавность (enhance/app/main.py).
function enhanceEnv(streamName, opts) {
  const o = enhanceOptions(opts);
  return [
    `ENHANCE_SOURCE=${streamName}`,
    `ENHANCE_OUTPUT=${enhancedName(streamName)}`,
    `ENHANCE_TARGET=${o.target}`,
    `ENHANCE_SMOOTH=${o.smooth ? 1 : 0}`,
    // Без "all" (по умолчанию только compute,utility) в контейнер не попадает
    // libnvidia-ngx — VSR падает на load() с кодом -12. А NVENC нужен "video".
    'NVIDIA_DRIVER_CAPABILITIES=all',
  ];
}

const WORKER_STATES = ['wait', 'pass', 'enhance', 'hold', 'slow'];

// Хвост лога воркера → состояние, размеры и цифры. Строки старого воркера (без state=)
// не разбираем: образ со старым кодом панель всё равно просит обновить.
function parseWorkerLog(text) {
  let state = null;
  let stats = null;
  let lastError = null;
  for (const line of String(text || '').split(/\r?\n/)) {
    const st = /STATE state=(\w+) in=(\d+)x(\d+) out=(\d+)x(\d+)/.exec(line);
    const m = /STATS state=(\w+) fps=([\d.]+) in=(\d+)x(\d+) out=(\d+)x(\d+) mode=(\S+) gpu_ms=([\d.]+) frame_ms=([\d.]+) lag_ms=(-?\d+)/.exec(line);
    if (st) {
      state = { state: st[1], inWidth: Number(st[2]), inHeight: Number(st[3]), outWidth: Number(st[4]), outHeight: Number(st[5]) };
      lastError = null;
    } else if (m) {
      state = { state: m[1], inWidth: Number(m[3]), inHeight: Number(m[4]), outWidth: Number(m[5]), outHeight: Number(m[6]) };
      stats = {
        fps: Number(m[2]),
        mode: m[7],
        gpuMs: Number(m[8]),
        frameMs: Number(m[9]),
        lagMs: Number(m[10]),
      };
      lastError = null;
    } else if (/ ERROR |сессия упала/.test(line)) {
      lastError = line.replace(/^\S+ \S+ \S+ /, '').slice(0, 300);
    }
  }
  if (state && !WORKER_STATES.includes(state.state)) state = null;
  return { ...(state || { state: null }), stats, lastError };
}

// Улучшенный поток пропал, а исходный жив, и воркер не сказал почему (упал, завис) —
// даём ему время подняться и только потом возвращаем OBS на исходный.
const FALLBACK_AFTER_MS = 6000;

// Куда смотреть OBS: 'enh' — на улучшенный поток, 'source' — на исходный, null — не трогать.
// pointed — OBS уже смотрит улучшенный; missingMs — сколько улучшенного нет в SRS.
function obsTarget({ state, enhLive, sourceLive, pointed, missingMs = 0 }) {
  if (state === 'enhance' && enhLive) return pointed ? null : 'enh';
  if (!pointed) return null;
  // Воркер сам сказал, что улучшать нечего или не успевает: выход он держит ещё
  // 15 с (HOLD_SEC), за это время возвращаемся без спешки и без обрыва.
  if (state === 'pass' || state === 'hold' || state === 'slow') return 'source';
  if (!enhLive && sourceLive && missingMs >= FALLBACK_AFTER_MS) return 'source';
  return null;
}

// Строка для новичка, без цифр. null — пока сказать нечего (готовлюсь, жду эфир).
function workerSummary(state) {
  switch (state) {
    case 'pass': return 'pass';     // «телефон шлёт 1080p — улучшать нечего»
    case 'enhance': return 'enhance'; // «довожу до 1080p»
    case 'hold': return 'pass';
    case 'slow': return 'slow';     // «видеокарта не успевает — показываю как есть»
    default: return null;
  }
}

function escapeRegExp(text) {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

// Ссылка на поток name в медиаисточнике: HTTP-FLV (/live/<имя>.flv — то, что выдаёт
// раздел «Картинка в OBS»), HLS и SRT (streamid=…live/<имя>,…).
function streamUrlRe(name) {
  return new RegExp(`(?<=[=/])live/${escapeRegExp(name)}(?=\\.flv|\\.m3u8|[,&?]|$)`);
}

// Любой улучшенный поток в ссылке: live/<имя>_enh — имя исходного стрима в группе.
const ANY_ENHANCED_URL_RE = /(?<=[=/])live\/([A-Za-z0-9_-]+)_enh(?=\.flv|\.m3u8|[,&?]|$)/;

// Мост — «<источник> · мост <n>». Номер свой у каждого: OBS убирает источник не сразу,
// и имя прошлого моста ещё секунду занято — второе переключение подряд (выключили
// посреди перехода) с тем же именем осталось бы без моста.
const BRIDGE_SUFFIX = ' · мост';
const isBridgeName = (name) => name.includes(BRIDGE_SUFFIX);
// Как часто сверять OBS с памятью, пока панель считает, что OBS на исходном.
const ADOPT_EVERY_MS = 10000;

function createEnhanceObs({ obsCall, logger = { log() {} }, sleep = (ms) => new Promise((r) => setTimeout(r, ms)), bridge = true }) {
  const state = {
    pointedAt: null, // имя стрима, на который сейчас смотрят переключённые нами медиаисточники
    sourceName: null, // исходный стрим этих медиаисточников — чтобы вернуть их назад
    inputs: [], // имена медиаисточников, которые мы переключили
    obs: 'idle', // idle | switched | not_found | unreachable
    error: null,
    missingSince: null,
    retryAt: 0,
    cleaned: false,
    adoptCheckAt: 0, // когда последний раз сверяли OBS с памятью
  };
  const log = (level, text) => logger.log('panel', level, `улучшение: ${text}`);

  // Есть ли у элемента сцены кадр. Медиаисточник без кадра (только что сменили
  // ссылку) — нулевой ширины, хотя OBS уже называет его «играет»: состояние
  // PLAYING приходит сразу, а первый кадр — через секунду (замер на OBS 32.2.1).
  async function hasFrame(place) {
    const { sceneItemTransform } = await obsCall('GetSceneItemTransform', { sceneName: place.sceneName, sceneItemId: place.id });
    return (sceneItemTransform.sourceWidth || 0) > 0;
  }

  async function waitFrame(place, timeoutMs, want = true) {
    const until = Date.now() + timeoutMs;
    while (Date.now() < until) {
      if ((await hasFrame(place)) === want) return true;
      await sleep(50);
    }
    return false;
  }

  // Где лежит источник: сцены и группы, с id и местом каждого его элемента.
  async function placesOf(inputName) {
    const places = [];
    const { scenes } = await obsCall('GetSceneList');
    let groups = [];
    try {
      groups = (await obsCall('GetGroupList')).groups || [];
    } catch (e) {
      // старый OBS без групп
    }
    for (const [sceneName, group] of [...scenes.map((s) => [s.sceneName, false]), ...groups.map((g) => [g, true])]) {
      const { sceneItems } = await obsCall(group ? 'GetGroupSceneItemList' : 'GetSceneItemList', { sceneName });
      for (const item of sceneItems || []) {
        if (item.sourceName === inputName) places.push({ sceneName, group, id: item.sceneItemId, item });
      }
    }
    return places;
  }

  // Мост: копия источника со СТАРОЙ ссылкой прямо под ним — та же картинка, тот же
  // звук (громкость, дорожки, сдвиг), но пока без звука, чтобы не было эха. Пока
  // источник после смены ссылки пуст (прозрачен), зритель видит и слышит мост.
  async function buildBridge(inputName, settings, name) {
    const places = await placesOf(inputName);
    if (!places.length) return null;
    const [first, ...rest] = places;
    const made = await obsCall('CreateInput', {
      sceneName: first.sceneName, inputName: name, inputKind: 'ffmpeg_source',
      inputSettings: { ...settings, close_when_inactive: false, restart_on_activate: false },
      sceneItemEnabled: false,
    });
    try {
      return await dressBridge(inputName, name, first, rest, made.sceneItemId);
    } catch (e) {
      // Мост лёг наполовину — не оставляем его тянуть поток под камерой.
      await removeBridge(name);
      throw e;
    }
  }

  async function dressBridge(inputName, name, first, rest, firstItemId) {
    const created = { name, camera: first, items: [] };
    await obsCall('SetInputMute', { inputName: name, inputMuted: true });
    const copies = [
      ['GetInputVolume', 'SetInputVolume', (r) => ({ inputVolumeMul: r.inputVolumeMul })],
      ['GetInputAudioTracks', 'SetInputAudioTracks', (r) => ({ inputAudioTracks: r.inputAudioTracks })],
      ['GetInputAudioSyncOffset', 'SetInputAudioSyncOffset', (r) => ({ inputAudioSyncOffset: r.inputAudioSyncOffset })],
    ];
    for (const [get, set, pick] of copies) {
      try {
        await obsCall(set, { inputName: name, ...pick(await obsCall(get, { inputName })) });
      } catch (e) {
        // не важно: мост живёт секунду
      }
    }
    await copyFilters(inputName, name);
    created.items.push({ sceneName: first.sceneName, group: first.group, id: firstItemId, cameraId: first.id });
    for (const place of rest) {
      try {
        const { sceneItemId } = await obsCall('CreateSceneItem', { sceneName: place.sceneName, sourceName: name, sceneItemEnabled: false });
        created.items.push({ sceneName: place.sceneName, group: place.group, id: sceneItemId, cameraId: place.id });
      } catch (e) {
        // в группу OBS может не дать положить — там мост не нужен так сильно, как в сцене
      }
    }
    for (const it of created.items) {
      // Новый элемент OBS кладёт наверх; на место камеры — значит, сразу под неё.
      const { sceneItems } = await obsCall(it.group ? 'GetGroupSceneItemList' : 'GetSceneItemList', { sceneName: it.sceneName });
      const camera = (sceneItems || []).find((i) => i.sceneItemId === it.cameraId);
      if (!camera) continue;
      await obsCall('SetSceneItemIndex', { sceneName: it.sceneName, sceneItemId: it.id, sceneItemIndex: camera.sceneItemIndex });
      const { sceneItemTransform } = await obsCall('GetSceneItemTransform', { sceneName: it.sceneName, sceneItemId: it.cameraId });
      const t = { ...sceneItemTransform };
      // Только записываемое: ширину и высоту OBS считает сам.
      for (const k of ['width', 'height', 'sourceWidth', 'sourceHeight']) delete t[k];
      if (!t.boundsWidth) t.boundsWidth = 1;
      if (!t.boundsHeight) t.boundsHeight = 1;
      await obsCall('SetSceneItemTransform', { sceneName: it.sceneName, sceneItemId: it.id, sceneItemTransform: t });
      await obsCall('SetSceneItemEnabled', { sceneName: it.sceneName, sceneItemId: it.id, sceneItemEnabled: Boolean(camera.sceneItemEnabled) });
    }
    return created;
  }

  // Фильтры камеры (цвет, LUT, обрезка, шумодав, усиление) — на мост в том же
  // порядке, иначе на секунду переключения картинка мигает цветом, а звук — громкостью.
  async function copyFilters(fromName, toName) {
    let filters = [];
    try {
      filters = (await obsCall('GetSourceFilterList', { sourceName: fromName })).filters || [];
    } catch (e) {
      return; // старый OBS — мост без фильтров лучше, чем без моста
    }
    for (const f of filters) {
      try {
        await obsCall('CreateSourceFilter', {
          sourceName: toName, filterName: f.filterName, filterKind: f.filterKind, filterSettings: f.filterSettings || {},
        });
        if (f.filterEnabled === false) {
          await obsCall('SetSourceFilterEnabled', { sourceName: toName, filterName: f.filterName, filterEnabled: false });
        }
      } catch (e) {
        log('warn', `фильтр "${f.filterName}" на мост не лёг: ${e.message}`);
      }
    }
  }

  async function removeBridge(name) {
    try {
      await obsCall('RemoveInput', { inputName: name });
    } catch (e) {
      // нет такого — и хорошо
    }
  }

  let bridgeNo = 0;

  // Мосты, оставшиеся от прерванного переключения (панель перезапустили посередине).
  async function cleanBridges() {
    const { inputs } = await obsCall('GetInputList', { inputKind: 'ffmpeg_source' });
    for (const input of inputs || []) {
      if (isBridgeName(input.inputName)) await removeBridge(input.inputName);
    }
  }

  // Переписывает ссылку во всех медиаисточниках OBS, которые смотрят на fromName,
  // на toName. Возвращает имена переключённых. live — потоки в SRS: с мёртвого
  // потока мост не строим — показать ему нечего, а ждали бы его кадр 4 с.
  async function swap(fromName, toName, live) {
    const useBridge = bridge && (!live || live.has(fromName));
    const re = streamUrlRe(fromName);
    const { inputs } = await obsCall('GetInputList', { inputKind: 'ffmpeg_source' });
    const swapped = [];
    for (const input of inputs || []) {
      if (isBridgeName(input.inputName)) continue;
      const { inputSettings } = await obsCall('GetInputSettings', { inputName: input.inputName });
      const url = inputSettings && inputSettings.input;
      if (typeof url !== 'string' || !re.test(url)) continue;
      let made = null;
      bridgeNo += 1;
      const bridgeName = `${input.inputName}${BRIDGE_SUFFIX} ${bridgeNo}`;
      if (useBridge) {
        try {
          made = await buildBridge(input.inputName, inputSettings, bridgeName);
          // Мост должен успеть показать картинку — иначе он такой же пустой.
          if (made && !(await waitFrame(made.items[0], 4000))) log('warn', `мост для "${input.inputName}" не показал картинку за 4 с`);
        } catch (e) {
          log('warn', `мост для "${input.inputName}" не лёг: ${e.message}`);
        }
      }
      try {
        await obsCall('SetInputSettings', {
          inputName: input.inputName,
          inputSettings: { input: url.replace(re, `live/${toName}`) },
        });
        swapped.push(input.inputName);
        if (made) {
          // Источник замолчал на переподключение — звук берёт мост, со старого потока.
          // Если, конечно, человек сам не выключил звук камеры.
          const { inputMuted } = await obsCall('GetInputMute', { inputName: input.inputName }).catch(() => ({ inputMuted: true }));
          if (!inputMuted) await obsCall('SetInputMute', { inputName: made.name, inputMuted: false }).catch(() => {});
          // Сначала источник сбрасывает кадр (ширина 0), потом приходит новый.
          await waitFrame(made.camera, 1000, false);
          await waitFrame(made.camera, 6000, true);
        }
      } finally {
        if (useBridge) await removeBridge(bridgeName);
      }
    }
    return swapped;
  }

  async function pointAtEnhanced(sourceName, live) {
    const swapped = await swap(sourceName, enhancedName(sourceName), live);
    if (!swapped.length) {
      state.obs = 'not_found';
      state.error = null;
      state.retryAt = Date.now() + 10000; // нет медиаисточника — не перебираем OBS каждые 2 с
      return;
    }
    Object.assign(state, { pointedAt: enhancedName(sourceName), sourceName, inputs: swapped, obs: 'switched', error: null });
    log('info', `OBS переключён на "${enhancedName(sourceName)}" (${swapped.join(', ')})`);
  }

  async function pointBack(reason, live) {
    if (!state.pointedAt) return;
    const swapped = await swap(state.pointedAt, state.sourceName, live);
    log('info', `OBS возвращён на "${state.sourceName}" — ${reason} (${swapped.join(', ') || 'источников не нашлось'})`);
    Object.assign(state, { pointedAt: null, sourceName: null, inputs: [], obs: 'idle', missingSince: null });
  }

  // Какие медиаисточники OBS сейчас смотрят улучшенный поток: исходное имя → источники.
  // Правда — ссылки в самом OBS, а не память панели: её перезапуск (обновление,
  // пересборка) ничего не должен забыть, иначе OBS останется на мёртвом _enh.
  async function enhancedInOBS() {
    const found = new Map();
    const { inputs } = await obsCall('GetInputList', { inputKind: 'ffmpeg_source' });
    for (const input of inputs || []) {
      if (isBridgeName(input.inputName)) continue;
      const { inputSettings } = await obsCall('GetInputSettings', { inputName: input.inputName });
      const m = inputSettings && typeof inputSettings.input === 'string' && ANY_ENHANCED_URL_RE.exec(inputSettings.input);
      if (!m) continue;
      if (!found.has(m[1])) found.set(m[1], []);
      found.get(m[1]).push(input.inputName);
    }
    return found;
  }

  // OBS уже смотрит улучшенный поток, а панель об этом не знает — принимаем как своё.
  async function adopt(source) {
    const found = await enhancedInOBS();
    state.adoptCheckAt = Date.now();
    if (!found.size) return;
    const name = found.has(source) ? source : found.keys().next().value;
    Object.assign(state, { pointedAt: enhancedName(name), sourceName: name, inputs: found.get(name), obs: 'switched', error: null });
    log('info', `OBS уже смотрит "${enhancedName(name)}" (${found.get(name).join(', ')}) — веду его дальше`);
  }

  // Все медиаисточники, что смотрят любой _enh, — назад на исходный поток.
  async function releaseAllUnlocked(reason, live) {
    await pointBack(reason, live);
    for (const [name, inputs] of await enhancedInOBS()) {
      const swapped = await swap(enhancedName(name), name, live);
      log('info', `OBS возвращён на "${name}" — ${reason} (${swapped.join(', ') || inputs.join(', ')})`);
    }
    Object.assign(state, { pointedAt: null, sourceName: null, inputs: [], obs: 'idle', missingSince: null });
  }

  function rememberFailure(e) {
    state.obs = 'unreachable';
    state.error = e.message;
    state.retryAt = Date.now() + 10000;
  }

  // Всё, что трогает OBS, идёт по одному: переключение с мостом длится секунды, и
  // выключение улучшения посреди него иначе не увидело бы, что OBS уже уходит на _enh.
  let chain = Promise.resolve();
  let pending = 0;
  function withLock(fn) {
    pending += 1;
    const run = chain.then(() => fn({ releaseAll: releaseAllUnlocked }));
    const done = () => { pending -= 1; };
    chain = run.then(done, done);
    return run;
  }

  // Раз в 2 секунды из общего тика панели. input — объект или функция, которая его
  // читает (её зовём уже под замком, чтобы не решать по устаревшему): source — стрим,
  // который улучшает воркер (null — воркера нет); workerState — его STATE; live —
  // имена потоков в SRS. Пока идёт другое дело с OBS, тик пропускаем.
  async function tick(input) {
    if (pending) return;
    await withLock(async () => {
      try {
        const { source, workerState, live } = typeof input === 'function' ? await input() : input;
        if (!state.cleaned) {
          await cleanBridges();
          state.cleaned = true;
          state.adoptCheckAt = 0;
        }
        if (!state.pointedAt && (!state.adoptCheckAt || (source && Date.now() - state.adoptCheckAt >= ADOPT_EVERY_MS))) {
          await adopt(source);
        }
        // Улучшение выключили, контейнер умер или переключён на другой стрим — OBS назад.
        if (state.pointedAt && state.sourceName !== source) {
          if (Date.now() < state.retryAt) return;
          await pointBack('улучшение выключено', live);
        }
        if (!source) {
          state.obs = 'idle';
          return;
        }
        const enhLive = live.has(enhancedName(source));
        const pointed = state.pointedAt === enhancedName(source);
        if (enhLive || !pointed) state.missingSince = null;
        else state.missingSince = state.missingSince || Date.now();
        const want = obsTarget({
          state: workerState, enhLive, sourceLive: live.has(source), pointed,
          missingMs: state.missingSince ? Date.now() - state.missingSince : 0,
        });
        if (want === 'enh' && Date.now() >= state.retryAt) await pointAtEnhanced(source, live);
        else if (want === 'source') {
          const why = { pass: 'улучшать нечего', hold: 'улучшать нечего', slow: 'видеокарта не успевает' }[workerState]
            || 'улучшенный поток пропал, а исходный жив';
          await pointBack(why, live);
        }
      } catch (e) {
        rememberFailure(e);
      }
    });
  }

  // Для обработчиков панели: вернуть OBS на исходный поток (выключение, перезапуск воркера).
  const releaseAll = (reason, live) => withLock(() => releaseAllUnlocked(reason, live));

  return { state, tick, withLock, releaseAll, rememberFailure };
}

module.exports = {
  ENHANCE_SUFFIX, ENHANCE_TARGETS, FALLBACK_AFTER_MS,
  enhancedName, isEnhancedName, isBridgeName, enhanceOptions, enhanceEnv, parseWorkerLog, obsTarget, workerSummary, streamUrlRe,
  createEnhanceObs,
};
