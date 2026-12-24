// «Добавить камеру в OBS» одной кнопкой: медиаисточник со ссылкой на эфир телефона в открытой
// сцене, во весь холст, под надписями. Без нажатия OBS не меняем; всё, что поменяли, помним и
// убираем по «Вернуть как было» — только своё и только если человек это не трогал.
const fs = require('fs');
const path = require('path');
const { parseStreamUrl, hostOf, isLanHost, CAMERA_SETTINGS, PLACEHOLDER_SCENE } = require('./obs-picture-rules');
const { onCanvas, same } = require('./obs-picture');
const { isEnhancedName, isBridgeName } = require('./enhance-obs');
const { choosePlace } = require('./obs-cover');
const { ownPageOnly } = require('./own-page');

const INPUT_NAME = 'Bondcast — камера';
// localhost, а не домашний адрес: OBS стоит здесь же, и ссылка переживёт смену адреса.
const PLAY_BASE = 'http://localhost:8080';
const NAME_RE = /^[a-zA-Z0-9_-]{1,64}$/;
const CHANGE_MS = 20000; // оборванная правка хуже долгой
const VIEW_CACHE_MS = 1500;
const KEEP_CHANGES = 20;
const CAMERA_KINDS = /^(ffmpeg_source|vlc_source|browser_source)/;

const LOOPBACK = /^(localhost|host\.docker\.internal|127\.\d+\.\d+\.\d+|::1)$/i;

const whyFailed = (e) => e.message || `OBS отказал, код ${e.code}`;
const sayFailed = (e) => (e.closed ? 'OBS закрылся. Открой его и нажми ещё раз'
  : e.noAnswer ? 'OBS задумался и не ответил. Подожди немного и нажми ещё раз' : `Не вышло: ${whyFailed(e)}`);
const fail = (message, status = 502, extra = {}) => Object.assign(new Error(message), { status, extra });

const fullCanvas = (canvas) => ({
  positionX: 0, positionY: 0, alignment: 5, rotation: 0, cropLeft: 0, cropRight: 0, cropTop: 0, cropBottom: 0,
  boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsAlignment: 0, boundsWidth: canvas.width, boundsHeight: canvas.height,
});

// Ссылка источника → что за эфир. Адрес и расширение пишут любыми буквами, поэтому регистр
// сравниваем только у имени: для SRS «Cam» и «cam» — разные эфиры.
function readLink(url) {
  const link = parseStreamUrl(String(url || '').replace(/\/live\//i, '/live/').replace(/\.(flv|m3u8)/i, (x) => x.toLowerCase()));
  if (!link) return null;
  const host = /^[a-z]+:\/\/\[::1\]/i.test(url) ? '::1' : hostOf(url).toLowerCase();
  return { stream: isEnhancedName(link.stream) ? link.stream.slice(0, -4) : link.stream, host };
}

function createObsCamera({
  obsCall, link, logger, statePath,
  getStreams = async () => [],
  getFallbackScene = () => null, // заставка из «Заглушки при обрыве»: камере в ней не место
  playBase = PLAY_BASE,
  ownHosts = [],            // домашний и внешний адреса этого компьютера
  exclusive = (fn) => fn(), // очередь общая с «Картинкой» и «Улучшением»: они тоже правят источники
  dropTraces = async () => {}, // заглушка, которую «Картинка» положила под эту камеру
  now = Date.now,
}) {
  const log = (level, message) => logger.log('panel', level, `камера в OBS: ${message}`);
  const cameraUrl = (name) => `${playBase}/live/${name}.flv`;
  const change = (type, data) => obsCall(type, data, CHANGE_MS);

  let changes = []; // [{ collection, name, done, actions: [...] }] — последнее нажатие в конце
  try {
    changes = JSON.parse(fs.readFileSync(statePath, 'utf8')).changes || [];
  } catch (e) {
    if (e.code !== 'ENOENT') log('error', `память о прошлых правках не прочиталась: ${e.message}`);
  }
  function save() {
    fs.mkdirSync(path.dirname(statePath), { recursive: true });
    fs.writeFileSync(`${statePath}.tmp`, JSON.stringify({ changes: changes.slice(-KEEP_CHANGES) }, null, 2));
    fs.renameSync(`${statePath}.tmp`, statePath);
  }
  const forget = (entry) => { changes = changes.filter((c) => c !== entry); save(); };

  // --- Чтение OBS ---
  const collectionName = async () => (await obsCall('GetSceneCollectionList')).currentSceneCollectionName;
  async function openScene() {
    const s = await obsCall('GetCurrentProgramScene');
    return { name: s.sceneName || s.currentProgramSceneName, uuid: s.sceneUuid || s.currentProgramSceneUuid || null };
  }
  async function canvasSize() {
    const v = await obsCall('GetVideoSettings');
    return { width: v.baseWidth, height: v.baseHeight };
  }
  const itemsOf = async (sceneName, group = false) => (
    await obsCall(group ? 'GetGroupSceneItemList' : 'GetSceneItemList', { sceneName })).sceneItems || [];
  const settingsOf = async (inputName) => (await obsCall('GetInputSettings', { inputName })).inputSettings || {};

  const mine = (host) => !host || LOOPBACK.test(host) || ownHosts.includes(host) || isLanHost(host);

  // Источники, которые смотрят этот эфир. Мосты «Улучшения» живут секунду — не в счёт.
  async function findCameras(name) {
    const { inputs } = await obsCall('GetInputList');
    const found = [];
    for (const i of inputs) {
      const kind = i.unversionedInputKind || i.inputKind || '';
      if (!CAMERA_KINDS.test(kind) || isBridgeName(i.inputName)) continue;
      const s = await settingsOf(i.inputName);
      if (kind === 'ffmpeg_source' && s.is_local_file !== false && !s.input) continue;
      const urls = kind === 'vlc_source' ? (s.playlist || []).map((x) => x.value) : [kind === 'browser_source' ? s.url : s.input];
      for (const url of urls) {
        const l = readLink(url);
        if (!l || !mine(l.host) || l.stream.toLowerCase() !== name.toLowerCase()) continue;
        found.push({ name: i.inputName, uuid: i.inputUuid || null, kind, url, stream: l.stream, host: l.host });
        break;
      }
    }
    return found;
  }

  // Где камера лежит внутри сцены: сама, в группе или во вложенной сцене. shown — все «глазики»
  // на пути включены; direct — лежит прямо в этой сцене.
  async function placesIn(sceneName, names, { group = false, shown = true, direct = true, seen = new Set() } = {}) {
    if (seen.has(sceneName)) return [];
    seen.add(sceneName);
    const places = [];
    for (const item of await itemsOf(sceneName, group)) {
      const visible = shown && Boolean(item.sceneItemEnabled);
      if (names.includes(item.sourceName)) places.push({ item, visible, direct, scene: sceneName, input: item.sourceName });
      else if (!item.inputKind) places.push(...await placesIn(item.sourceName, names, { group: Boolean(item.isGroup), shown: visible, direct: false, seen }));
    }
    return places;
  }

  async function look(name) {
    const scene = await openScene();
    const cameras = await findCameras(name);
    const names = cameras.map((c) => c.name);
    const here = names.length ? await placesIn(scene.name, names) : [];
    let elsewhere = null;
    if (names.length && !here.length) {
      for (const { sceneName } of (await obsCall('GetSceneList')).scenes) {
        const [place] = sceneName === scene.name ? [] : await placesIn(sceneName, names);
        if (place && (!elsewhere || place.direct)) elsewhere = { ...place, top: sceneName };
        if (place && place.direct) break; // называем сцену, где камера лежит сама, а не через вложение
      }
    }
    const place = here.find((p) => p.visible) || here[0] || elsewhere;
    const camera = place ? cameras.find((c) => c.name === place.input) : null;
    const dark = Boolean(here.length && camera && place.visible && /^(ffmpeg|vlc)_source/.test(camera.kind) && !hasPicture(place));
    return { scene, camera, place, here: Boolean(here.length), wrong: camera && wrongLink(camera, place, name), dark };
  }

  // Размера у источника нет, пока OBS не получил от него ни кадра.
  const hasPicture = (place) => place.item.sceneItemTransform.sourceWidth > 0;

  // Камера есть, а картинки по её ссылке не будет: роутер выдал компьютеру другой адрес или в
  // имени эфира другие буквы. Раз картинка всё же есть — ссылка верная, что бы мы ни думали.
  function wrongLink(camera, place, name) {
    if (camera.kind !== 'ffmpeg_source' || hasPicture(place)) return null;
    if (camera.stream !== name) return 'other_name';
    const known = ownHosts.filter(isLanHost);
    if (known.length && !LOOPBACK.test(camera.host) && isLanHost(camera.host) && !known.includes(camera.host)) return 'old_address';
    return null;
  }

  const isFallback = (scene) => [PLACEHOLDER_SCENE, getFallbackScene()].includes(scene.name);

  // --- Для страницы ---
  const cache = new Map(); // страница, карточка «Сейчас» и вторая вкладка спрашивают одно и то же
  const forgetView = () => cache.clear();
  async function view(name) {
    if (!NAME_RE.test(name)) throw fail('непонятное имя стрима', 400);
    const at = now();
    for (const [key, c] of cache) if (at - c.at >= VIEW_CACHE_MS) cache.delete(key);
    if (!cache.has(name)) cache.set(name, { at, answer: read(name) });
    return cache.get(name).answer;
  }
  async function read(name) {
    const empty = { scene: null, canUndo: false, undoScene: null, here: false, fallback: false, hidden: false, reason: null, inside: null, dark: false };
    try {
      await link.ensure();
      const seen = await look(name);
      const { scene, camera, place, here, wrong, dark } = seen;
      const last = await lastChange(name);
      const canUndo = Boolean(last && !(await touched(last)));
      return {
        ...empty,
        state: camera && !wrong ? 'ready' : 'none',
        sure: true,
        scene: camera && !here ? place.top : scene.name,
        here,
        fallback: isFallback(scene),
        hidden: Boolean(here && !place.visible),
        inside: here && !place.direct ? place.scene : null,
        dark,
        reason: wrong || null,
        canUndo,
        undoScene: canUndo ? (last.actions.find((a) => a.scene) || {}).scene || null : null,
        link: link.view().link,
      };
    } catch (e) {
      const v = link.view();
      // Связь есть, а запрос не прошёл: OBS замер или занят.
      return { ...empty, state: v.state === 'ready' ? 'unknown' : v.state, sure: v.state === 'ready' ? false : v.sure, link: v.link };
    }
  }

  // --- Добавить ---
  async function add(name, { over = false } = {}) {
    if (!NAME_RE.test(name)) throw fail('непонятное имя стрима', 400);
    try {
      await link.ensure();
    } catch (e) {
      throw fail(e.message, 502, { state: link.view().state });
    }
    return exclusive(async () => {
      forgetView();
      try {
        return await addNow(name, over);
      } catch (e) {
        if (e.status) throw e;
        log('error', `не добавилась: ${whyFailed(e)}`);
        throw fail(sayFailed(e));
      } finally {
        forgetView();
      }
    });
  }

  async function addNow(name, over) {
    const seen = await look(name);
    const { scene, camera, place, here, wrong } = seen;
    const collection = await collectionName();
    // Прошлое нажатие оборвалось на полпути (OBS молчал): доделываем его, а не кладём вторую.
    const half = changes.find((c) => !c.done && c.collection === collection && c.name === name);
    const live = (await getStreams().catch(() => [])).some((s) => s.name === name);
    const later = live ? '' : '. Картинка появится, когда телефон выйдет в эфир';

    if (half && here && place.direct && !place.visible) {
      const action = half.actions.find((a) => a.kind === 'item');
      await settle(half, action, place.item.sceneItemId, over);
      return { ok: true, message: `Камера в сцене «${scene.name}»${later}` };
    }
    if (half) forget(half);

    if (!here && isFallback(scene)) return { ok: false, message: `Сейчас в OBS открыта заставка «${scene.name}». Открой сцену, где должна быть камера, и нажми ещё раз` };
    const entry = { collection, name, at: now(), done: false, actions: [] };
    if (here && !wrong) {
      if (place.visible) return { ok: true, message: `Камера уже в сцене «${scene.name}»${await coveredBy(scene, place)}` };
      if (!place.direct) return { ok: false, message: `Камера уже есть внутри «${place.scene}», но скрыта. Включи там её глазик` };
    }
    const said = [];
    await tracked(entry, async () => {
      if (wrong) {
        await relink(entry, camera, cameraUrl(name));
        said.push(wrong === 'old_address' ? 'Камера смотрела на старый адрес — исправил ссылку' : 'В ссылке камеры было другое имя — исправил');
      }
      if (here) {
        if (place.direct && !place.visible) {
          entry.actions.push({ kind: 'show', scene: scene.name, sceneUuid: scene.uuid, itemId: place.item.sceneItemId, input: camera.name });
          save();
          await change('SetSceneItemEnabled', { sceneName: scene.name, sceneItemId: place.item.sceneItemId, sceneItemEnabled: true });
          said.push(`Камера была скрыта в сцене «${scene.name}» — показал`);
        }
        return;
      }
      const action = { kind: 'item', scene: scene.name, sceneUuid: scene.uuid, itemId: null, input: camera ? camera.name : null, inputUuid: camera ? camera.uuid : null, created: false };
      const place2 = await choose(scene, over, null);
      let itemId;
      if (camera) {
        entry.actions.push(action);
        save();
        itemId = (await change('CreateSceneItem', { sceneName: scene.name, sourceName: camera.name, sceneItemEnabled: false })).sceneItemId;
        said.push(`Камера уже была в сцене «${place.top}» — добавил её и в «${scene.name}»`);
      } else {
        const taken = new Set((await obsCall('GetInputList')).inputs.map((i) => i.inputName));
        // Имена сцен и источников в OBS общие.
        for (const s of (await obsCall('GetSceneList')).scenes) taken.add(s.sceneName);
        let inputName = INPUT_NAME;
        for (let n = 2; taken.has(inputName); n += 1) inputName = `${INPUT_NAME} ${n}`;
        Object.assign(action, { input: inputName, created: true });
        entry.actions.push(action);
        save();
        const made = await change('CreateInput', {
          sceneName: scene.name, inputName, inputKind: 'ffmpeg_source', sceneItemEnabled: false,
          inputSettings: { is_local_file: false, input: cameraUrl(name), ...CAMERA_SETTINGS },
        });
        itemId = made.sceneItemId;
        action.inputUuid = made.inputUuid || null;
        said.push(`Камера в сцене «${scene.name}»${later}`);
      }
      await settle(entry, action, itemId, over, place2);
    });
    log('info', `${said.join('; ')} (по кнопке)`);
    return { ok: true, message: said.join('. ') };
  }

  // Куда положить. Живую картинку во весь экран без спроса не закрываем: игра это или забытый
  // источник, отсюда не видно.
  async function choose(scene, over, exceptId) {
    const items = (await itemsOf(scene.name)).filter((i) => i.sceneItemId !== exceptId);
    const place = await choosePlace(items, await coverTools());
    if (place.main.length && !over) {
      throw fail(`Весь экран в сцене «${scene.name}» занимает «${place.main[place.main.length - 1]}». Камера её закроет`, 409, { needsOver: true });
    }
    return place;
  }
  const coverTools = async () => ({
    canvas: await canvasSize(),
    settingsOf,
    screenshotOf: async (sourceName) => {
      const { imageData } = await obsCall('GetSourceScreenshot', { sourceName, imageFormat: 'png', imageWidth: 64, imageHeight: 36 });
      return Buffer.from(String(imageData).split(',').pop(), 'base64');
    },
  });

  // Камера на месте, а человек жмёт снова: возможно, её что-то закрыло.
  async function coveredBy(scene, place) {
    if (!place.direct) return '';
    const above = (await itemsOf(scene.name)).filter((i) => i.sceneItemIndex > place.item.sceneItemIndex);
    const { back, main } = await choosePlace(above, await coverTools());
    const top = [...back, ...main].pop();
    return top ? `, но её закрывает «${top}». Перетащи камеру выше в списке источников` : '';
  }

  // Элемент появляется скрытым и включается последним: сорвётся посередине — зритель не увидит
  // камеру поверх надписей.
  async function settle(entry, action, itemId, over, chosen = null) {
    const where = { sceneName: action.scene, sceneItemId: itemId };
    action.itemId = itemId;
    save();
    const { index } = chosen || await choose({ name: action.scene }, over, itemId);
    const canvas = await canvasSize();
    await change('SetSceneItemIndex', { ...where, sceneItemIndex: index });
    await change('SetSceneItemTransform', { ...where, sceneItemTransform: fullCanvas(canvas) });
    await change('SetSceneItemEnabled', { ...where, sceneItemEnabled: true });
    Object.assign(action, { canvas, transform: fullCanvas(canvas) });
    if (action.created) action.settings = await settingsOf(action.input);
    entry.done = true;
    if (!changes.includes(entry)) changes.push(entry);
    save();
  }

  async function relink(entry, camera, url) {
    entry.actions.push({ kind: 'link', input: camera.name, inputUuid: camera.uuid, before: camera.url, after: url });
    save();
    await change('SetInputSettings', { inputName: camera.name, inputSettings: { input: url }, overlay: true });
  }

  // Память пишем до правки. OBS отказал — убираем то, что успели; промолчал — он ещё может
  // выполнить запрос, такую запись не забываем (её подберёт следующее нажатие).
  async function tracked(entry, run) {
    changes.push(entry);
    try {
      await run();
      entry.done = true;
      save();
    } catch (e) {
      if (!e.noAnswer) {
        await revert(entry).catch((err) => log('warn', `не убралось после сбоя: ${whyFailed(err)}`));
        forget(entry);
      }
      throw e;
    }
  }

  // --- Вернуть как было ---
  // С именем — последняя правка про этот эфир: рядом могли добавить камеру друга.
  async function lastChange(name) {
    const collection = await collectionName();
    return [...changes].reverse().find((c) => c.done && c.collection === collection && (!name || c.name === name)) || null;
  }

  const inputNow = async (a) => (await obsCall('GetInputList')).inputs
    .find((i) => (a.inputUuid && i.inputUuid ? i.inputUuid === a.inputUuid : i.inputName === a.input));
  async function sceneNow(a) {
    const s = (await obsCall('GetSceneList')).scenes.find((x) => (a.sceneUuid && x.sceneUuid ? x.sceneUuid === a.sceneUuid : x.sceneName === a.scene));
    return s ? s.sceneName : null;
  }
  async function itemNow(a) {
    const scene = await sceneNow(a);
    return scene && (await itemsOf(scene)).find((i) => i.sceneItemId === a.itemId && i.sourceName === a.input);
  }

  // Человек менял наше? Тогда это уже его, и убирать нельзя. null — не менял.
  async function touched(entry) {
    for (const a of entry.actions) {
      const input = a.kind === 'show' ? { inputName: a.input } : await inputNow(a);
      if (!input) return 'Камеры в OBS уже нет';
      if (input.inputName !== a.input) return 'Камеру переименовали';
      if (a.kind === 'link') {
        if (!sameUrl((await settingsOf(a.input)).input, a.after)) return 'Ссылку камеры уже меняли';
        continue;
      }
      const item = await itemNow(a);
      if (!item) return 'Камеры в этой сцене уже нет';
      if (a.kind === 'show') {
        if (!item.sceneItemEnabled) return 'Камеру уже скрыли';
        continue;
      }
      if (!await sameTransform(a, item.sceneItemTransform)) return 'Камеру двигали';
      if (a.created) {
        const why = await inputTouched(a);
        if (why) return why;
      }
    }
    return null;
  }

  // «Улучшение картинки» само меняет ссылку на <имя>_enh и обратно — это не человек.
  const sameUrl = (x, y) => x === y || (readLink(x) && readLink(y) && readLink(x).stream === readLink(y).stream && readLink(x).host === readLink(y).host);

  async function sameTransform(a, t) {
    const is = (want) => Object.keys(want).every((k) => same(want[k], t[k]));
    if (is(a.transform)) return true;
    // Сменили размер холста — OBS сам пересчитал положение (или, если старый, не тронул).
    const canvas = await canvasSize();
    return !same(canvas, a.canvas) && is({ ...a.transform, ...onCanvas(pick(a.transform), a.canvas, canvas) });
  }
  const pick = ({ positionX, positionY, boundsWidth, boundsHeight }) => ({ positionX, positionY, boundsWidth, boundsHeight });

  async function inputTouched(a) {
    const { input: url, ...rest } = await settingsOf(a.input);
    const { input: ours, ...was } = a.settings || {};
    if (!sameUrl(url, ours)) return 'Ссылку камеры меняли';
    if (JSON.stringify(sortKeys(rest)) !== JSON.stringify(sortKeys(was))) return 'Настройки камеры меняли';
    const inputName = a.input;
    if (((await obsCall('GetSourceFilterList', { sourceName: inputName })).filters || []).length) return 'На камеру добавили фильтры';
    const { inputVolumeMul } = await obsCall('GetInputVolume', { inputName });
    if ((await obsCall('GetInputMute', { inputName })).inputMuted || Math.abs(inputVolumeMul - 1) > 0.001) return 'Звук камеры меняли';
    let places = 0;
    for (const { sceneName } of (await obsCall('GetSceneList')).scenes) {
      for (const item of await itemsOf(sceneName)) {
        if (item.sourceName === inputName) places += 1;
        if (item.isGroup) places += (await itemsOf(item.sourceName, true)).filter((i) => i.sourceName === inputName).length;
      }
    }
    return places > 1 ? 'Камеру добавили и в другие места' : null;
  }
  const sortKeys = (o) => Object.fromEntries(Object.entries(o).sort(([x], [y]) => (x < y ? -1 : 1)));

  async function revert(entry) {
    for (const a of [...entry.actions].reverse()) {
      if (a.kind === 'link') {
        await change('SetInputSettings', { inputName: a.input, inputSettings: { input: a.before }, overlay: true });
        continue;
      }
      const scene = await sceneNow(a);
      if (a.kind === 'show') {
        await change('SetSceneItemEnabled', { sceneName: scene, sceneItemId: a.itemId, sceneItemEnabled: false });
        continue;
      }
      await dropTraces({ scene, sceneUuid: a.sceneUuid, itemId: a.itemId, inputUuid: a.created ? a.inputUuid : null });
      // Элемент — первым: у источника, удалённого из закрытой сцены, OBS держит его там до показа,
      // и камера числилась бы в списках, хотя её уже нет.
      if (scene && a.itemId != null && await itemNow(a)) await change('RemoveSceneItem', { sceneName: scene, sceneItemId: a.itemId });
      if (a.created && await inputNow(a)) {
        await change('RemoveInput', { inputName: a.input }).catch((e) => { if (e.code !== 600) throw e; }); // исчез сам
      }
    }
  }

  async function undo(name = '') {
    try {
      await link.ensure();
    } catch (e) {
      throw fail(e.message, 502, { state: link.view().state });
    }
    return exclusive(async () => {
      try {
        const entry = await lastChange(name);
        if (!entry) return { ok: false, message: 'Возвращать нечего' };
        const why = await touched(entry);
        if (why) return { ok: false, message: `${why} — не трогаю. Лишнее можно убрать в самом OBS` };
        await revert(entry);
        forget(entry);
        log('info', 'возвращено как было');
        return { ok: true, message: 'Вернул как было' };
      } catch (e) {
        log('error', `не вернулось: ${whyFailed(e)}`);
        throw fail(sayFailed(e));
      } finally {
        forgetView();
      }
    });
  }

  // --- Убрать из открытой сцены ---
  // Добавляли мы и человек её не трогал — убираем совсем. Иначе только прячем: в настройках,
  // фильтрах и месте камеры может быть чужая работа, а «Показать» вернёт её на то же место.
  // expected — сцена, которую человек видел на странице: пока он думал, могла открыться другая.
  async function remove(name, expected = '') {
    if (!NAME_RE.test(name)) throw fail('непонятное имя стрима', 400);
    try {
      await link.ensure();
    } catch (e) {
      throw fail(e.message, 502, { state: link.view().state });
    }
    return exclusive(async () => {
      try {
        return await removeNow(name, expected);
      } catch (e) {
        log('error', `не убралась: ${whyFailed(e)}`);
        throw fail(sayFailed(e));
      } finally {
        forgetView();
      }
    });
  }

  async function removeNow(name, expected) {
    const { scene, place, here } = await look(name);
    if (expected && expected !== scene.name) return { ok: false, message: `В OBS теперь открыта сцена «${scene.name}». Ничего не трогал` };
    if (!here) return { ok: true, message: `В сцене «${scene.name}» камеры уже нет` };
    if (!place.direct) return { ok: false, message: `Камера внутри «${place.scene}». Выключи там её глазик` };
    const itemId = place.item.sceneItemId;
    const collection = await collectionName();
    const about = (a) => a.itemId === itemId && (a.sceneUuid && scene.uuid ? a.sceneUuid === scene.uuid : a.scene === scene.name);
    const entry = changes.find((c) => c.done && c.collection === collection && c.actions.some((a) => a.kind === 'item' && about(a)));
    if (entry && !(await touched(entry))) {
      // Починенную ссылку не портим: этот источник может стоять и в других сценах.
      await revert({ ...entry, actions: entry.actions.filter((a) => a.kind !== 'link') });
      // Вместе с камерой кончились и записи про её «глазик».
      changes = changes.filter((c) => c !== entry && !(c.collection === collection && c.actions.length && c.actions.every(about)));
      save();
      log('info', `убрана из сцены «${scene.name}» (по кнопке)`);
      return { ok: true, message: `Убрал из сцены «${scene.name}»` };
    }
    await dropTraces({ scene: scene.name, sceneUuid: scene.uuid, itemId, inputUuid: null, layerOnly: true });
    if (place.visible) await change('SetSceneItemEnabled', { sceneName: scene.name, sceneItemId: itemId, sceneItemEnabled: false });
    // Оборванное добавление больше не доделываем: оно поставило бы камеру во весь экран поверх места, выбранного человеком.
    changes = changes.filter((c) => c.done || c.collection !== collection || c.name !== name);
    save();
    log('info', `скрыта в сцене «${scene.name}» (по кнопке)`);
    return { ok: true, message: `Скрыл в сцене «${scene.name}»` };
  }

  return { view, add, undo, remove };
}

function mountObsCamera(app, camera) {
  const reply = (run) => async (req, res) => {
    try {
      res.json(await run(req));
    } catch (e) {
      res.status(e.status || 502).json({ ok: false, message: e.message, error: e.message, ...e.extra });
    }
  };
  const jsonOnly = (req, res, next) => (req.is('application/json') ? next() : res.status(415).json({ ok: false, message: 'непонятный запрос — обнови страницу панели' }));
  app.get('/api/obs/camera', reply((req) => camera.view(String(req.query.name || ''))));
  app.post('/api/obs/camera', ownPageOnly, jsonOnly, reply((req) => {
    const { name, over } = req.body || {};
    return camera.add(String(name || ''), { over: over === true });
  }));
  app.post('/api/obs/camera/undo', ownPageOnly, jsonOnly, reply((req) => camera.undo(String((req.body || {}).name || ''))));
  app.post('/api/obs/camera/remove', ownPageOnly, jsonOnly, reply((req) => {
    const { name, scene } = req.body || {};
    return camera.remove(String(name || ''), String(scene || ''));
  }));
}

module.exports = { createObsCamera, mountObsCamera, readLink, INPUT_NAME };
