// «Добавить камеру в OBS» на OBS понарошку: куда ложится, когда вторая не нужна, что убирает отмена.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const zlib = require('zlib');
const { createObsCamera, readLink, INPUT_NAME } = require('./obs-camera');
const { solidShare } = require('./obs-cover');
const { parseStreamUrl, isLanHost, hostOf } = require('./obs-picture-rules');
const { streamUrlRe } = require('./enhance-obs');

const URL = 'http://localhost:8080/live/phone.flv';
const FREE = {
  positionX: 0, positionY: 0, alignment: 5, rotation: 0, scaleX: 1, scaleY: 1, cropLeft: 0, cropRight: 0, cropTop: 0, cropBottom: 0,
  boundsType: 'OBS_BOUNDS_NONE', boundsAlignment: 0, boundsWidth: 0, boundsHeight: 0, sourceWidth: 0, sourceHeight: 0,
};

// PNG 4×4, как его шлёт Qt: RGBA, solid строк из четырёх непрозрачны.
function png(solidRows, filter = 0) {
  const chunk = (type, data) => Buffer.concat([Buffer.from([0, 0, data.length >> 8, data.length & 255]), Buffer.from(type), data, Buffer.alloc(4)]);
  const head = Buffer.from([0, 0, 0, 4, 0, 0, 0, 4, 8, 6, 0, 0, 0]);
  let prev = Buffer.alloc(16);
  const rows = [0, 1, 2, 3].map((y) => {
    const line = Buffer.alloc(16, y < solidRows ? 255 : 0);
    const coded = Buffer.from(line.map((v, x) => (filter === 1 ? v - (x >= 4 ? line[x - 4] : 0) : filter === 2 ? v - prev[x] : v)));
    prev = line;
    return Buffer.concat([Buffer.from([filter]), coded]);
  });
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10]), chunk('IHDR', head), chunk('IDAT', zlib.deflateSync(Buffer.concat(rows))), chunk('IEND', Buffer.alloc(0))]);
}

function stand(t, over = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'camera-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const obs = {
    collection: 'Сцены', program: 'Эфир', canvas: { baseWidth: 1920, baseHeight: 1080 },
    inputs: {}, // имя → { kind, settings, solid, mute, volume, filters }
    scenes: { 'Эфир': [] }, groups: {}, calls: [], fail: {}, nextId: 1, connected: true, ...over,
  };
  const listOf = (name) => obs.scenes[name] || obs.groups[name];
  const find = ({ sceneName, sceneItemId }) => {
    const item = (listOf(sceneName) || []).find((i) => i.id === sceneItemId);
    if (!item) throw Object.assign(new Error(''), { code: 600 });
    return item;
  };
  obs.put = (sceneName, sourceName, more = {}) => {
    const item = { source: sourceName, id: obs.nextId, on: true, t: { ...FREE, sourceWidth: 1920, sourceHeight: 1080, ...more.t }, ...more.item };
    obs.nextId += 1;
    listOf(sceneName).push(item);
    return item;
  };
  obs.input = (sceneName, name, kind, settings = {}, more = {}) => {
    obs.inputs[name] = { kind, settings, solid: 4, volume: 1, filters: [], ...more };
    return obs.put(sceneName, name, more);
  };
  const h = {
    GetSceneCollectionList: () => ({ currentSceneCollectionName: obs.collection }),
    GetCurrentProgramScene: () => ({ currentProgramSceneName: obs.program, sceneUuid: `u-${obs.program}` }),
    GetVideoSettings: () => obs.canvas,
    GetSceneList: () => ({ scenes: Object.keys(obs.scenes).map((sceneName) => ({ sceneName, sceneUuid: `u-${sceneName}` })) }),
    GetSceneItemList: ({ sceneName }) => ({
      sceneItems: listOf(sceneName).map((i, n) => ({
        sourceName: i.source, sceneItemId: i.id, sceneItemIndex: n, sceneItemEnabled: i.on, isGroup: i.source in obs.groups ? true : null,
        inputKind: obs.inputs[i.source] ? obs.inputs[i.source].kind : null, sceneItemTransform: { ...i.t }, sceneItemBlendMode: i.blend || 'OBS_BLEND_NORMAL',
      })),
    }),
    GetInputList: () => ({ inputs: Object.entries(obs.inputs).map(([inputName, i]) => ({ inputName, inputUuid: `u-${inputName}`, inputKind: i.kind, unversionedInputKind: i.kind })) }),
    GetInputSettings: ({ inputName }) => ({ inputSettings: { ...obs.inputs[inputName].settings } }),
    SetInputSettings: ({ inputName, inputSettings }) => { Object.assign(obs.inputs[inputName].settings, inputSettings); },
    GetSourceScreenshot: ({ sourceName }) => {
      const i = obs.inputs[sourceName];
      if (i && i.solid === null) throw Object.assign(new Error('нет картинки'), { code: 702 });
      return { imageData: `data:image/png;base64,${png(i ? i.solid : obs.solid ?? 4).toString('base64')}` };
    },
    CreateInput: ({ sceneName, inputName, inputKind, inputSettings, sceneItemEnabled }) => {
      assert.equal(sceneItemEnabled, false, 'появляется скрытой');
      assert.ok(!obs.inputs[inputName] && !obs.scenes[inputName], 'имя занято');
      const item = obs.input(sceneName, inputName, inputKind, { ...inputSettings }, { t: FREE, item: { on: false } });
      return { inputUuid: `u-${inputName}`, sceneItemId: item.id };
    },
    CreateSceneItem: ({ sceneName, sourceName, sceneItemEnabled }) => {
      assert.equal(sceneItemEnabled, false);
      return { sceneItemId: obs.put(sceneName, sourceName, { item: { on: false } }).id };
    },
    SetSceneItemIndex: (d) => { const l = listOf(d.sceneName); const i = find(d); l.splice(l.indexOf(i), 1); l.splice(d.sceneItemIndex, 0, i); },
    SetSceneItemTransform: (d) => { Object.assign(find(d).t, d.sceneItemTransform); },
    SetSceneItemEnabled: (d) => { find(d).on = d.sceneItemEnabled; },
    RemoveSceneItem: (d) => {
      const l = listOf(d.sceneName);
      const i = find(d);
      l.splice(l.indexOf(i), 1);
      if (!Object.values({ ...obs.scenes, ...obs.groups }).flat().some((x) => x.source === i.source)) delete obs.inputs[i.source];
    },
    RemoveInput: ({ inputName }) => { delete obs.inputs[inputName]; for (const l of Object.values(obs.scenes)) l.splice(0, l.length, ...l.filter((i) => i.source !== inputName)); },
    GetSourceFilterList: ({ sourceName }) => ({ filters: obs.inputs[sourceName].filters }),
    GetInputVolume: ({ inputName }) => ({ inputVolumeMul: obs.inputs[inputName].volume }),
    GetInputMute: ({ inputName }) => ({ inputMuted: Boolean(obs.inputs[inputName].mute) }),
  };
  h.GetGroupSceneItemList = h.GetSceneItemList;
  obs.dropped = [];
  let clock = 0;
  obs.camera = () => createObsCamera({
    obsCall: async (type, data = {}) => {
      obs.calls.push(type);
      if (obs.fail[type]) { const e = obs.fail[type]; delete obs.fail[type]; if (e.after) h[type](data); throw e; }
      assert.ok(h[type], `неизвестный запрос ${type}`);
      return structuredClone(h[type](data) || {});
    },
    link: {
      ensure: async () => { if (!obs.connected) throw new Error('OBS закрыт'); },
      view: () => ({ state: obs.connected ? 'ready' : 'closed', sure: true, link: { step: 'idle', text: null } }),
    },
    logger: { log() {} },
    statePath: path.join(dir, 'data', 'obs-camera.json'),
    getFallbackScene: () => obs.fallback || null,
    getStreams: async () => (obs.live ? [{ name: 'phone' }] : []),
    ownHosts: ['192.168.1.50', '203.0.113.24'],
    dropTraces: async (w) => { obs.dropped.push(w); },
    now: () => { clock += 5000; return clock; },
  });
  obs.order = (name = obs.program) => listOf(name).map((i) => (i.on ? i.source : `(${i.source})`));
  return obs;
}

test('пустая сцена: во весь холст, со ссылкой localhost и настройками возврата', async (t) => {
  const obs = stand(t, { live: true });
  const cam = obs.camera();
  assert.equal((await cam.view('phone')).state, 'none');
  assert.deepEqual(await cam.add('phone'), { ok: true, message: 'Камера в сцене «Эфир»' });
  assert.deepEqual(obs.inputs[INPUT_NAME].settings, {
    is_local_file: false, input: URL, reconnect_delay_sec: 1, restart_on_activate: false, close_when_inactive: false,
  });
  const { t: tr, on } = obs.scenes['Эфир'][0];
  assert.ok(on && tr.boundsType === 'OBS_BOUNDS_SCALE_INNER' && tr.boundsWidth === 1920 && tr.boundsHeight === 1080);
  const v = await cam.view('phone');
  assert.deepEqual([v.state, v.here, v.canUndo, v.scene], ['ready', true, true, 'Эфир']);
});

test('телефон ещё не в эфире — говорим, когда ждать картинку', async (t) => {
  assert.match((await stand(t).camera().add('phone')).message, /когда телефон выйдет в эфир/);
});

test('ложится на фон, но под надписи, чат, рамку и спрятанное', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'Звук', 'wasapi_input_capture', {}, { t: { sourceWidth: 0 } });
  obs.input('Эфир', 'Фон', 'image_source');
  obs.input('Эфир', 'Рамка', 'image_source', {}, { solid: 1 });
  obs.input('Эфир', 'Чат', 'browser_source', { url: 'https://chat.example' }, { solid: 0 });
  obs.input('Эфир', 'Блики', 'ffmpeg_source', { is_local_file: true }, { item: { blend: 'OBS_BLEND_SCREEN' } });
  obs.input('Эфир', 'Логотип', 'image_source', {}, { t: { sourceWidth: 300, sourceHeight: 200 } });
  obs.input('Эфир', 'Скоро', 'image_source', {}, { item: { on: false } });
  obs.input('Эфир', 'Надпись', 'text_gdiplus');
  await obs.camera().add('phone');
  assert.deepEqual(obs.order(), ['Звук', 'Фон', INPUT_NAME, 'Рамка', 'Чат', 'Блики', 'Логотип', '(Скоро)', 'Надпись']);
});

test('ролик с диска — фон; снимок не вышел — судим по виду', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'Ролик', 'ffmpeg_source', { is_local_file: true }, { solid: null });
  await obs.camera().add('phone');
  assert.deepEqual(obs.order(), ['Ролик', INPUT_NAME]);
});

test('игра во весь экран: без спроса не закрываем, после «поверх» — кладём', async (t) => {
  for (const [kind, more] of [['game_capture', {}], ['dshow_input', { solid: null, t: { sourceWidth: 0, sourceHeight: 0, boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080 } }], ['browser_source', {}]]) {
    const obs = stand(t);
    obs.input('Эфир', 'Игра', kind, {}, more);
    const cam = obs.camera();
    await assert.rejects(cam.add('phone'), (e) => e.status === 409 && e.extra.needsOver && /«Игра»/.test(e.message), kind);
    assert.deepEqual(obs.order(), ['Игра']);
    assert.equal((await cam.view('phone')).canUndo, false);
    await cam.add('phone', { over: true });
    assert.deepEqual(obs.order(), ['Игра', INPUT_NAME]);
  }
});

test('повторное нажатие второй камеры не создаёт; закрыта сверху — говорим чем', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  assert.match((await cam.add('phone')).message, /^Камера уже в сцене «Эфир»$/);
  obs.input('Эфир', 'Обои', 'image_source');
  assert.match((await cam.add('phone')).message, /закрывает «Обои»/);
  assert.equal(obs.calls.filter((c) => c === 'CreateInput').length, 1);
});

test('камера с тем же эфиром узнаётся по любой своей ссылке', async (t) => {
  const urls = [URL, 'http://127.0.0.1:8080/live/phone.flv', 'HTTP://192.168.1.50:8080/live/phone.FLV', 'http://203.0.113.24:8080/live/phone.m3u8',
    'http://localhost:8080/live/phone_enh.flv', 'srt://192.168.1.50:10080?streamid=#!::r=live/phone,m=request', 'http://[::1]:8080/live/phone.flv'];
  for (const input of urls) {
    const obs = stand(t);
    obs.input('Эфир', 'cam', 'ffmpeg_source', { is_local_file: false, input });
    const cam = obs.camera();
    assert.equal((await cam.view('phone')).state, 'ready', input);
    await cam.add('phone');
    assert.deepEqual(Object.keys(obs.inputs), ['cam'], input);
    assert.equal(obs.inputs.cam.settings.input, input, 'рабочую ссылку не трогаем');
  }
});

test('чужой сервер и другое имя — не наша камера; мост «Улучшения» — тоже', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'друг', 'ffmpeg_source', { is_local_file: false, input: 'http://friend.example.com:8080/live/phone.flv' }, { t: { sourceWidth: 200, sourceHeight: 100 } });
  obs.input('Эфир', 'вторая', 'ffmpeg_source', { is_local_file: false, input: 'http://localhost:8080/live/phone2.flv' }, { t: { sourceWidth: 200, sourceHeight: 100 } });
  obs.input('Эфир', 'cam · мост 3', 'ffmpeg_source', { is_local_file: false, input: URL }, { t: { sourceWidth: 200, sourceHeight: 100 } });
  assert.equal((await obs.camera().view('phone')).state, 'none');
});

test('камера в другой сцене: кладём ссылку на тот же источник, отмена убирает только её', async (t) => {
  const obs = stand(t, { scenes: { 'Эфир': [], 'Общая': [], 'Дом': [] } });
  obs.input('Дом', 'cam', 'ffmpeg_source', { is_local_file: false, input: URL });
  obs.put('Общая', 'Дом');
  const cam = obs.camera();
  const v = await cam.view('phone');
  assert.deepEqual([v.state, v.here, v.scene], ['ready', false, 'Дом']);
  assert.match((await cam.add('phone')).message, /«Дом» — добавил её и в «Эфир»/);
  assert.deepEqual(Object.keys(obs.inputs), ['cam']);
  assert.deepEqual(obs.order(), ['cam']);
  assert.equal((await cam.undo()).ok, true);
  assert.deepEqual([obs.order(), obs.order('Дом')], [[], ['cam']]);
  assert.equal(obs.dropped[0].inputUuid, null);
});

test('камера внутри вложенной сцены или группы — вторую не кладём: звук бы задвоился', async (t) => {
  const obs = stand(t, { scenes: { 'Эфир': [], 'Дом': [] }, groups: { 'Группа': [] } });
  obs.input('Группа', 'cam', 'ffmpeg_source', { is_local_file: false, input: URL });
  obs.put('Дом', 'Группа');
  const nested = obs.put('Эфир', 'Дом');
  const cam = obs.camera();
  assert.equal((await cam.view('phone')).inside, 'Группа');
  assert.equal((await cam.add('phone')).ok, true);
  assert.deepEqual(obs.order(), ['Дом']);
  nested.on = false;
  assert.equal((await cam.view('phone')).hidden, true);
  assert.equal((await cam.add('phone')).ok, false);
  assert.deepEqual(obs.order(), ['(Дом)']);
});

test('камера в кадре, а картинки OBS не получил — видно по нулевому размеру', async (t) => {
  const obs = stand(t);
  const item = obs.input('Эфир', 'cam', 'ffmpeg_source', { is_local_file: false, input: URL });
  const cam = obs.camera();
  assert.equal((await cam.view('phone')).dark, false);
  item.t.sourceWidth = 0;
  assert.equal((await obs.camera().view('phone')).dark, true);
  item.on = false;
  assert.deepEqual([(await obs.camera().view('phone')).dark, (await obs.camera().view('phone')).hidden], [false, true], 'скрытая — это другая беда');
});

test('открыта заставка «Заглушки при обрыве» — камеру в неё не кладём', async (t) => {
  const obs = stand(t, { fallback: 'Эфир' });
  const cam = obs.camera();
  assert.equal((await cam.view('phone')).fallback, true);
  const answer = await cam.add('phone');
  assert.ok(!answer.ok && /заставка «Эфир»/.test(answer.message));
  assert.deepEqual(obs.order(), []);
});

test('скрытую показываем, отмена прячет обратно', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'cam', 'ffmpeg_source', { is_local_file: false, input: URL }, { item: { on: false } });
  const cam = obs.camera();
  await cam.add('phone');
  assert.deepEqual(obs.order(), ['cam']);
  await cam.undo();
  assert.deepEqual(obs.order(), ['(cam)']);
});

test('старый домашний адрес и другие буквы: чиним ссылку, отмена возвращает', async (t) => {
  for (const [input, reason] of [['http://192.168.1.7:8080/live/phone.flv', 'old_address'], ['http://localhost:8080/live/Phone.flv', 'other_name']]) {
    const obs = stand(t);
    const item = obs.input('Эфир', 'cam', 'ffmpeg_source', { is_local_file: false, input }, { t: { sourceWidth: 0, sourceHeight: 0 } });
    const cam = obs.camera();
    const v = await cam.view('phone');
    assert.deepEqual([v.state, v.reason], ['none', reason]);
    await cam.add('phone');
    assert.equal(obs.inputs.cam.settings.input, URL);
    assert.equal((await cam.undo()).ok, true);
    assert.equal(obs.inputs.cam.settings.input, input);
    item.t.sourceWidth = 1280; // картинка по «неверной» ссылке идёт — значит, она верная
    assert.equal((await cam.view('phone')).state, 'ready');
  }
});

test('отмена убирает своё и помнит после перезапуска панели; повторная — нечего', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'Фон', 'image_source');
  await obs.camera().add('phone');
  const cam = obs.camera();
  assert.equal((await cam.undo()).message, 'Вернул как было');
  assert.deepEqual(obs.order(), ['Фон']);
  assert.ok(!obs.inputs[INPUT_NAME]);
  assert.equal(obs.dropped[0].inputUuid, `u-${INPUT_NAME}`);
  assert.deepEqual(await cam.undo(), { ok: false, message: 'Возвращать нечего' });
});

test('человек менял камеру — не убираем', async (t) => {
  const changes = {
    сдвинул: (obs) => { obs.scenes['Эфир'][0].t.positionX = 300; },
    ссылка: (obs) => { obs.inputs[INPUT_NAME].settings.input = 'http://localhost:8080/live/other.flv'; },
    настройка: (obs) => { obs.inputs[INPUT_NAME].settings.hw_decode = true; },
    фильтр: (obs) => { obs.inputs[INPUT_NAME].filters.push({}); },
    громкость: (obs) => { obs.inputs[INPUT_NAME].volume = 0.5; },
    'без звука': (obs) => { obs.inputs[INPUT_NAME].mute = true; },
    'другая сцена': (obs) => { obs.scenes['Дом'] = []; obs.put('Дом', INPUT_NAME); },
    удалил: (obs) => { obs.scenes['Эфир'].length = 0; delete obs.inputs[INPUT_NAME]; },
  };
  for (const [name, change] of Object.entries(changes)) {
    const obs = stand(t);
    const cam = obs.camera();
    await cam.add('phone');
    change(obs);
    const before = JSON.stringify([obs.scenes, obs.inputs]);
    assert.equal((await cam.view('phone')).canUndo, false, name);
    assert.equal((await cam.undo()).ok, false, name);
    assert.equal(JSON.stringify([obs.scenes, obs.inputs]), before, name);
  }
});

test('ссылку поменяло «Улучшение», холст — человек: это всё ещё наша камера', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  obs.inputs[INPUT_NAME].settings.input = 'http://localhost:8080/live/phone_enh.flv';
  obs.canvas = { baseWidth: 1280, baseHeight: 720 };
  Object.assign(obs.scenes['Эфир'][0].t, { boundsWidth: 1280, boundsHeight: 720 });
  assert.equal((await cam.undo()).ok, true);
  assert.deepEqual(obs.order(), []);
});

test('OBS отказал посередине — следов не остаётся; промолчал — следующее нажатие доделывает ту же', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'Фон', 'image_source');
  const cam = obs.camera();
  obs.fail.SetSceneItemTransform = Object.assign(new Error('нет'), { code: 400 });
  await assert.rejects(cam.add('phone'), /Не вышло: нет/);
  assert.deepEqual(obs.order(), ['Фон']);
  obs.fail.CreateInput = Object.assign(new Error('молчит'), { noAnswer: true, after: true });
  await assert.rejects(cam.add('phone'), /Подожди немного/);
  assert.deepEqual(obs.order(), ['Фон', `(${INPUT_NAME})`]);
  assert.equal((await cam.add('phone')).ok, true);
  assert.deepEqual(obs.order(), ['Фон', INPUT_NAME]);
  assert.equal((await cam.undo()).ok, true);
  assert.deepEqual(obs.order(), ['Фон']);
});

test('имя занято чужим источником или сценой — берём следующее', async (t) => {
  const obs = stand(t, { scenes: { 'Эфир': [], [INPUT_NAME]: [] } });
  await obs.camera().add('phone');
  assert.ok(obs.inputs[`${INPUT_NAME} 2`]);
});

test('другая коллекция сцен: прошлую правку там не трогаем', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  obs.collection = 'Другая';
  assert.equal((await cam.view('phone')).canUndo, false);
  assert.equal((await cam.undo()).ok, false);
});

test('OBS закрыт: состояние есть, правок нет', async (t) => {
  const obs = stand(t, { connected: false });
  const cam = obs.camera();
  assert.equal((await cam.view('phone')).state, 'closed');
  await assert.rejects(cam.add('phone'), (e) => e.extra.state === 'closed');
  await assert.rejects(cam.view('../x'), (e) => e.status === 400);
  assert.deepEqual(obs.calls, []);
});

test('убрать: своё исчезает совсем, и добавить можно снова', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'Фон', 'image_source');
  await obs.camera().add('phone');
  const cam = obs.camera(); // панель перезапустили
  assert.deepEqual(await cam.remove('phone'), { ok: true, message: 'Убрал из сцены «Эфир»' });
  assert.deepEqual(obs.order(), ['Фон']);
  assert.ok(!obs.inputs[INPUT_NAME]);
  const v = await cam.view('phone');
  assert.deepEqual([v.state, v.canUndo], ['none', false]);
  assert.equal((await cam.add('phone')).ok, true);
  assert.deepEqual(obs.order(), ['Фон', INPUT_NAME]);
});

test('убрать камеру, которую человек добавил или подвинул сам: прячем, показать можно', async (t) => {
  const obs = stand(t);
  obs.input('Эфир', 'Моя', 'ffmpeg_source', { is_local_file: false, input: URL });
  const cam = obs.camera();
  assert.deepEqual(await cam.remove('phone'), { ok: true, message: 'Скрыл в сцене «Эфир»' });
  assert.deepEqual(obs.order(), ['(Моя)']);
  assert.equal((await cam.view('phone')).hidden, true);
  assert.equal(obs.dropped[0].layerOnly, true);
  await cam.add('phone');
  assert.deepEqual(obs.order(), ['Моя']);

  const moved = stand(t);
  const cam2 = moved.camera();
  await cam2.add('phone');
  moved.scenes['Эфир'][0].t.positionX = 300;
  await cam2.remove('phone');
  assert.deepEqual(moved.order(), [`(${INPUT_NAME})`]);
});

test('убирается камера нужного эфира, а не последняя добавленная', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  await cam.add('friend', { over: true });
  await cam.remove('phone');
  assert.deepEqual(obs.order(), [`${INPUT_NAME} 2`]);
  assert.equal((await cam.view('friend')).state, 'ready');
});

test('камера в двух сценах: убираем из открытой, в другой остаётся', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  obs.scenes['Дом'] = [];
  obs.program = 'Дом';
  await cam.add('phone');
  await cam.remove('phone');
  assert.deepEqual([obs.order('Эфир'), obs.order('Дом')], [[INPUT_NAME], []]);
});

test('убрать нечего, внутри группы и при закрытом OBS — ничего не трогаем', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  assert.deepEqual(await cam.remove('phone'), { ok: true, message: 'В сцене «Эфир» камеры уже нет' });
  obs.groups['Группа'] = [];
  obs.put('Эфир', 'Группа');
  obs.input('Группа', 'Моя', 'ffmpeg_source', { is_local_file: false, input: URL });
  assert.match((await cam.remove('phone')).message, /внутри «Группа»/);
  assert.deepEqual(obs.order('Группа'), ['Моя']);
  obs.connected = false;
  await assert.rejects(cam.remove('phone'), /OBS закрыт/);
});

test('убрать из одной сцены не портит камеру в другой', async (t) => {
  const obs = stand(t);
  obs.scenes['Дом'] = [];
  obs.input('Дом', 'Моя', 'ffmpeg_source', { is_local_file: false, input: 'http://192.168.1.77:8080/live/phone.flv' }, { t: { sourceWidth: 0, sourceHeight: 0 } });
  const cam = obs.camera();
  await cam.add('phone');
  assert.deepEqual(obs.order('Эфир'), ['Моя']);
  await cam.remove('phone');
  assert.deepEqual([obs.order('Эфир'), obs.order('Дом')], [[], ['Моя']]);
  assert.equal(obs.inputs['Моя'].settings.input, URL, 'исправленная ссылка остаётся');
});

test('сцена сменилась, пока человек думал, — ничего не трогаем', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  assert.match((await cam.remove('phone', 'Парк')).message, /теперь открыта сцена «Эфир»/);
  assert.deepEqual(obs.order(), [INPUT_NAME]);
  assert.equal((await cam.remove('phone', 'Эфир')).ok, true);
});

test('отмена — про свой эфир, а не про добавленный следом', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  await cam.add('phone');
  await cam.add('friend', { over: true });
  assert.equal((await cam.undo('phone')).ok, true);
  assert.deepEqual(obs.order(), [`${INPUT_NAME} 2`]);
  assert.equal((await cam.view('phone')).canUndo, false);
});

test('после «Убрать» и «Показать» камера там же, где её поставил человек', async (t) => {
  const obs = stand(t);
  const cam = obs.camera();
  obs.fail.CreateInput = Object.assign(new Error('молчит'), { noAnswer: true, after: true });
  await assert.rejects(cam.add('phone'));
  Object.assign(obs.scenes['Эфир'][0], { on: true });
  Object.assign(obs.scenes['Эфир'][0].t, { positionX: 1400, boundsWidth: 480 });
  await cam.remove('phone');
  await cam.add('phone');
  const [item] = obs.scenes['Эфир'];
  assert.deepEqual([item.on, item.t.positionX, item.t.boundsWidth], [true, 1400, 480]);
});

test('страница и «Сейчас» спрашивают разом — OBS отвечает один раз', async (t) => {
  const obs = stand(t);
  const cam = createObsCamera({
    obsCall: async (type) => { obs.calls.push(type); throw new Error('нет'); }, logger: { log() {} }, statePath: path.join(os.tmpdir(), 'нет-такого.json'),
    link: { ensure: async () => {}, view: () => ({ state: 'ready', link: {} }) }, now: () => 1e6,
  });
  const [a, b] = await Promise.all([cam.view('phone'), cam.view('phone')]);
  assert.equal(a, b);
  assert.equal(a.state, 'unknown');
  assert.equal(obs.calls.length, 1);
});

test('снимок: доля непрозрачного, фильтры строк PNG', () => {
  for (const filter of [0, 1, 2]) {
    assert.equal(solidShare(png(4, filter)), 1);
    assert.equal(solidShare(png(1, filter)), 0.25);
  }
  assert.equal(solidShare(Buffer.from('не png, а что-то ещё длиннее тридцати трёх байт')), null);
});

test('соседи понимают ссылку localhost: «Картинка» и «Улучшение»', () => {
  assert.deepEqual(parseStreamUrl(URL), { stream: 'phone', flv: true });
  assert.ok(isLanHost(hostOf(URL)));
  assert.equal(URL.replace(streamUrlRe('phone'), 'live/phone_enh'), 'http://localhost:8080/live/phone_enh.flv');
  assert.deepEqual(readLink('http://LOCALHOST:8080/live/phone_enh.flv'), { stream: 'phone', host: 'localhost' });
});
