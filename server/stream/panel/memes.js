// Мемы за баллы канала (docs/memes.md): библиотека файлов, привязка к наградам и список для телефона.
// Файл человека — запись в files, содержимое и всё, что из него сделано, — в blobs по sha256: одна и та же гифка у двух
// наград готовится один раз.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { createJsonFiles } = require('./json-file');
const { RECIPE, SOUNDS } = require('./memes-convert');
const { findReward, baseName, fullKey } = require('./memes-match');

const MAX_TOTAL = 2 * 1024 * 1024 * 1024;
const MAX_FILES = 1000;
const MIN_GAIN_DB = -20; // громче подготовленного нельзя: там уже потолок
const GIF_MIN_MS = 3000;
const YOUNG_MS = 30 * 1000;
const FACE_LOOKS = new Set(['vomit', 'rainbow', 'hole', 'gum', 'midas', 'crazy', 'rage', 'cry', 'tipsy']); // рисует телефон, файл не нужен
const FACE_PARTS = { rage: ['steam', 'fire', 'horns'] }; // из чего стример собирает эффект сам; LookPart на телефоне
const FACE_MS = 5000;
const MIN_SIZE = 0.1; // MemePlace.MIN_SIZE на телефоне
const SHA_RE = /^[0-9a-f]{64}$/;

const TYPES = {
  mp3: 'audio/mpeg', wav: 'audio/wav', ogg: 'audio/ogg', m4a: 'audio/mp4', png: 'image/png', jpg: 'image/jpeg', webp: 'image/webp', gif: 'image/gif', mp4: 'video/mp4', mov: 'video/quicktime', webm: 'video/webm',
};

const sha256 = (data) => crypto.createHash('sha256').update(data).digest('hex');
const isWithin = (n, min) => typeof n === 'number' && n >= min && n <= 1; // бесконечность и NaN сюда не проходят
const problem = (message, status = 400) => Object.assign(new Error(message), { status });

// frame() — что известно о кадре эфира (stage-shot.js), null — кадра нет.
function createMemes({ dir, convert, logger, maxTotal = MAX_TOTAL, now = Date.now, frame = () => null }) {
  const at = (...parts) => path.join(dir, ...parts);
  const log = (level, text) => logger.log('panel', level, `мемы: ${text}`);
  const { read, write } = createJsonFiles({ dir, log });

  let files = [];
  let blobs = {};
  let whole = new Set(); // награды, чей мем — во весь кадр
  let places = new Map(); // награда → своё место мема { x, y, size }; у остальных общее, его знает телефон
  let spoken = new Set(); // награды, у которых телефон читает сообщение зрителя вслух
  let faces = new Map(); // награда → эффект на лицах { look, everyone, parts }; parts нет — собран как обычно
  let rewards = null; // null — телефон ещё не присылал
  let phone = null; // последний запрос телефона: { have, version, total, got }, got — sha256 файлов, отданных целиком
  let working = null;
  let opened = false;
  let held = new Set(); // награды в переносе (rewards-transfer.js): в списке их сейчас нет, но их файлы заняты
  const young = new Map(); // награды, созданные только что: телефон мог ещё не увидеть их в своём списке

  const save = () => write('memes.json', { files, blobs, whole: [...whole], places: [...places], spoken: [...spoken], faces: [...faces] });

  function open() {
    if (opened) return;
    for (const d of ['orig', 'ready', 'tmp']) fs.mkdirSync(at(d), { recursive: true });
    const known = read('memes.json');
    if (known) {
      ({ files, blobs } = known);
      whole = new Set(known.whole);
      places = new Map(known.places);
      spoken = new Set(known.spoken);
      faces = new Map(known.faces);
    }
    const told = read('rewards.json');
    if (told) ({ rewards, phone } = told);
    opened = true;
    for (const name of fs.readdirSync(at('tmp'))) fs.rmSync(at('tmp', name), { force: true });
    // Список был испорчен — файлы человека не трогаем и после следующих запусков: по ним его ещё можно восстановить.
    if (!fs.existsSync(at('memes.json.broken'))) sweep();
    for (const [sha, blob] of Object.entries(blobs)) {
      const lost = [blob.sound, blob.frames].some((r) => r && !fs.existsSync(at('ready', r.sha256)));
      if (blob.recipe !== RECIPE || blob.again || lost) blobs[sha] = fresh(blob);
    }
    pump();
  }

  const fresh = ({ kind, size }) => ({ kind, size, status: 'queued', recipe: RECIPE });

  function sweep() {
    const ready = usedReady();
    for (const name of fs.readdirSync(at('orig'))) if (!blobs[name]) fs.rmSync(at('orig', name), { force: true });
    for (const name of fs.readdirSync(at('ready'))) if (!ready.has(name)) fs.rmSync(at('ready', name), { force: true });
  }

  const usedReady = () => new Set(Object.values(blobs).flatMap((b) => [b.sound, b.frames]).filter(Boolean).map((r) => r.sha256));

  function used() {
    const ready = new Map(Object.values(blobs).flatMap((b) => [b.sound, b.frames]).filter(Boolean).map((r) => [r.sha256, r.size]));
    return Object.values(blobs).reduce((sum, b) => sum + b.size, 0) + [...ready.values()].reduce((sum, size) => sum + size, 0);
  }

  // --- Подготовка файлов: по одному ---

  async function pump() {
    if (working) return;
    working = Object.keys(blobs).find((sha) => blobs[sha].status === 'queued') || null;
    if (!working) return;
    const sha = working;
    const blob = blobs[sha];
    let next;
    try {
      const made = await convert(at('orig', sha), blob.kind);
      if (blobs[sha] === blob) {
        next = { ...blob, status: 'ready', cut: made.cut, sound: keep(made.sound), frames: keep(made.frames) };
      }
    } catch (e) {
      next = { ...blob, status: 'failed', error: e.said || 'Не получилось подготовить файл', again: Boolean(e.again) || !e.said };
      log('warn', `файл ${sha.slice(0, 8)} (${blob.kind}) не подготовлен: ${e.message}${e.detail ? ` — ${e.detail}` : ''}`);
    }
    // Файл могли удалить и загрузить заново, пока он готовился: новую запись эта неудача не касается.
    if (blobs[sha] === blob && next) {
      blobs[sha] = next;
      settle();
      bind();
    }
    try {
      save();
    } catch (e) {
      log('error', `список не записался: ${e.message}`);
    }
    working = null;
    pump();
  }

  function keep(made) {
    if (!made) return null;
    const sha = sha256(made.data);
    const file = at('ready', sha);
    if (!fs.existsSync(file)) {
      fs.writeFileSync(at('tmp', sha), made.data);
      fs.renameSync(at('tmp', sha), file);
    }
    return { sha256: sha, size: made.data.length, ms: made.ms };
  }

  // --- Привязка ---

  // Видео без картинки (webm со звуком) — это звук, но видно это только после подготовки.
  function slotOf(file) {
    const blob = blobs[file.sha];
    return SOUNDS.has(blob.kind) || (blob.status === 'ready' && !blob.frames) ? 'sound' : 'picture';
  }
  const rewardOf = (file) => (file.reward && rewards && rewards.find((r) => r.id === file.reward)) || null;
  const holder = (reward, slot, except) => files.find((f) => f !== except && f.reward === reward && slotOf(f) === slot);

  function put(file, reward, { manual, check = false }) {
    const neighbour = reward && files.find((f) => f !== file && f.reward === reward);
    Object.assign(file, { reward, manual, check }, neighbour ? { gainDb: neighbour.gainDb } : {});
  }

  // Место занял другой файл по воле человека — прежний ждёт в «Без награды», сам он обратно не полезет.
  function putByHand(file, reward) {
    const old = reward && holder(reward, slotOf(file), file);
    if (old) put(old, null, { manual: true });
    put(file, reward, { manual: true });
  }

  // После подготовки «видео» оказалось звуком, а звук у награды уже есть.
  function settle() {
    const taken = new Set();
    for (const file of files.filter(rewardOf)) {
      const place = `${file.reward} ${slotOf(file)}`;
      if (taken.has(place)) put(file, null, { manual: false });
      taken.add(place);
    }
  }

  // Привязанное не перепривязываем: награду могли переименовать. Точное имя вытесняет только похожее.
  function bind() {
    if (!rewards) return;
    const free = () => files.filter((f) => !rewardOf(f) && !held.has(f.reward) && !(f.manual && f.reward === null));
    for (const file of free()) {
      const found = findReward(file.name, rewards);
      if (!found.exact) continue;
      const old = holder(found.reward, slotOf(file), file);
      if (old && (!old.check || old.manual)) continue;
      if (old) put(old, null, { manual: false });
      put(file, found.reward, { manual: false });
    }
    for (const file of free()) {
      const found = findReward(file.name, rewards);
      if (found.reward && !found.exact && !holder(found.reward, slotOf(file), file)) put(file, found.reward, { manual: false, check: true });
    }
  }

  // --- Действия человека ---

  const byId = (id) => files.find((f) => f.id === id);
  function pick(ids) {
    const list = Array.isArray(ids) ? ids.map(byId) : [];
    if (!list.length || list.some((f) => !f)) throw problem('Такого файла уже нет — обновите страницу', 404);
    return list;
  }

  function drop(file) {
    files = files.filter((f) => f !== file);
    if (files.some((f) => f.sha === file.sha)) return;
    const blob = blobs[file.sha];
    delete blobs[file.sha];
    fs.rmSync(at('orig', file.sha), { force: true });
    const ready = usedReady();
    for (const r of [blob.sound, blob.frames]) if (r && !ready.has(r.sha256)) fs.rmSync(at('ready', r.sha256), { force: true });
  }

  function needReward(id) {
    if (!rewards || !rewards.some((r) => r.id === id)) throw problem('Телефон не знает этой награды: её удалили или на телефоне другой канал Twitch', 404);
  }

  // До загрузки: незачем принимать сотню мегабайт, если награды или файла уже нет.
  function check({ reward, replace }) {
    if (reward) needReward(reward);
    if (replace) pick([replace]);
    if (files.length >= MAX_FILES) throw problem(`Больше ${MAX_FILES} файлов не помещается — уберите лишние`, 413);
  }

  // Содержимое уже лежит в orig/<sha>. replace — вместо какого файла, reward — к какой награде; без них решает имя.
  function add({ sha, size, kind, name, reward = null, replace = null }) {
    const sameName = !reward && !replace && files.find((f) => f.name.toLowerCase() === name.toLowerCase());
    const old = replace ? byId(replace) : sameName;
    if (!blobs[sha] || blobs[sha].status === 'failed') blobs[sha] = fresh({ kind, size });
    let file = old;
    if (!old || old.sha !== sha || old.name !== name) {
      file = { id: crypto.randomBytes(8).toString('hex'), sha, name, reward: null, manual: false, check: false, gainDb: 0 };
      if (old) {
        files.splice(files.indexOf(old), 1, file);
        file.gainDb = old.gainDb;
        files.push(old); // чтобы drop убрал его содержимое
        drop(old);
        if (old.reward && replace) putByHand(file, old.reward);
        else if (sameName) Object.assign(file, { reward: old.reward, manual: old.manual, check: old.check });
      } else {
        files.push(file);
      }
    }
    if (reward && rewards && rewards.some((r) => r.id === reward)) putByHand(file, reward);
    bind();
    save();
    pump();
    return file.id;
  }

  function assign(ids, reward) {
    const list = pick(ids);
    if (reward !== null) needReward(reward);
    for (const file of list) putByHand(file, reward);
    save();
  }

  function gain(ids, gainDb) {
    const list = pick(ids);
    if (typeof gainDb !== 'number' || !(gainDb >= MIN_GAIN_DB && gainDb <= 0)) throw problem('Такой громкости нет');
    for (const file of list) file.gainDb = Math.round(gainDb * 10) / 10;
    save();
  }

  // Во весь кадр или там же, где остальные: общее место выбирают на телефоне. Своё место и «во весь кадр» — одно вместо другого.
  function full(reward, on) {
    needReward(reward);
    if (typeof on !== 'boolean') throw problem('Непонятно, где показывать');
    if (on) whole.add(reward); else whole.delete(reward);
    if (on) places.delete(reward);
    save();
  }

  // Своё место в кадре — как MemePlace на телефоне: доли свободного места и высота. null — снова общее.
  function place(reward, where) {
    needReward(reward);
    if (where !== null && !(where && isWithin(where.x, 0) && isWithin(where.y, 0) && isWithin(where.size, MIN_SIZE))) throw problem('Такого места в кадре нет');
    if (where) places.set(reward, { x: where.x, y: where.y, size: where.size }); else places.delete(reward);
    if (where) whole.delete(reward);
    save();
  }

  // Файл для этого не нужен: нет его — телефон сыграет перезвон и прочтёт.
  function speak(reward, on) {
    needReward(reward);
    if (typeof on !== 'boolean') throw problem('Непонятно, читать ли сообщение');
    if (on) spoken.add(reward); else spoken.delete(reward);
    save();
  }

  // Эффект на лицах вместо картинки; свой звук у награды остаётся. look: null — снова обычный мем.
  function face(reward, look, everyone, parts) {
    needReward(reward);
    if (look !== null && !FACE_LOOKS.has(look)) throw problem('Такого эффекта нет');
    if (look !== null && typeof everyone !== 'boolean') throw problem('Непонятно, у кого показывать');
    const all = FACE_PARTS[look] || [];
    if (parts !== undefined && !(Array.isArray(parts) && all.length && parts.every((part) => all.includes(part)))) throw problem('Из этого эффект не собрать');
    const chosen = parts ? { parts: all.filter((part) => parts.includes(part)) } : {};
    if (look) faces.set(reward, { look, everyone, ...chosen }); else faces.delete(reward);
    save();
  }

  function remove(ids) {
    pick(ids).forEach(drop);
    bind();
    save();
  }

  // --- Мем из файлов ---

  // null — играть пока нечего. Отдельный звук важнее звука видео.
  function build(group, face) {
    const made = group.map((f) => ({ slot: slotOf(f), blob: blobs[f.sha] })).filter((m) => m.blob.status === 'ready');
    const picture = made.find((m) => m.slot === 'picture');
    const separate = made.find((m) => m.slot === 'sound');
    const sound = (separate || picture || { blob: {} }).blob.sound || null;
    if (face) return { sound, frames: null, ms: Math.max(FACE_MS, sound ? sound.ms : 0) };
    const frames = picture ? picture.blob.frames : null;
    if (!sound && !frames) return null;
    let ms;
    if (sound) ms = sound.ms;
    else if (picture.blob.kind === 'gif') ms = Math.ceil(GIF_MIN_MS / frames.ms) * frames.ms;
    else ms = frames.ms;
    return { sound, frames, ms };
  }

  function list() {
    const link = (r) => r && { sha256: r.sha256, size: r.size };
    const memes = [...(rewards || [])].sort((a, b) => (a.id < b.id ? -1 : 1)).flatMap((r) => {
      const group = files.filter((f) => f.reward === r.id);
      const face = faces.get(r.id);
      const meme = build(group, face);
      const speak = spoken.has(r.id) ? { speak: true } : {};
      if (!meme) return speak.speak ? [{ reward: r.id, title: r.title, durationMs: 0, gainDb: 0, sound: null, frames: null, ...speak }] : [];
      const where = whole.has(r.id) ? { full: true } : places.has(r.id) ? { place: places.get(r.id) } : {};
      const extra = { ...(face ? { face } : {}), ...(meme.frames ? where : {}), ...speak };
      return [{ reward: r.id, title: r.title, durationMs: meme.ms, gainDb: group.length ? group[0].gainDb : 0, sound: link(meme.sound), frames: link(meme.frames), ...extra }];
    });
    return { version: sha256(JSON.stringify(memes)), memes };
  }

  // --- Телефон ---

  // Телефон говорит, сколько у него мемов, только когда спрашивает список, — то есть до закачки. Дальше считаем сами.
  function onPhone(memes) {
    const got = new Set(phone.got);
    const whole = memes.filter((m) => [m.sound, m.frames].every((r) => !r || got.has(r.sha256))).length;
    return Math.min(memes.length, Math.max(phone.have, whole));
  }

  function delivered(sha) {
    if (!phone || phone.got.includes(sha)) return;
    phone.got.push(sha);
    // Зовут после отдачи файла, ошибку ловить некому: полный диск уронил бы всю панель из-за счётчика.
    try {
      write('rewards.json', { rewards, phone });
    } catch (e) {
      log('error', `счётчик не записался: ${e.message}`);
    }
  }

  function setRewards(list) {
    for (const [id, { until }] of young) if (until < now()) young.delete(id);
    rewards = [...list, ...[...young.values()].map((y) => y.reward).filter((y) => !list.some((r) => r.id === y.id))];
    const bound = JSON.stringify(files);
    bind();
    if (JSON.stringify(files) !== bound) save();
  }

  // --- Награды Bondcast (rewards.js) ---

  const short = ({ id, title, cost, enabled }) => ({ id, title, cost, enabled });

  function tellRewards(list) {
    const before = JSON.stringify(rewards);
    setRewards(list.map(short));
    if (JSON.stringify(rewards) !== before) write('rewards.json', { rewards, phone });
  }

  // Следом страница загружает к новой награде файлы, а телефон может ещё прислать список без неё.
  function addReward(reward) {
    young.set(reward.id, { reward: short(reward), until: now() + YOUNG_MS });
    tellRewards((rewards || []).filter((r) => r.id !== reward.id));
  }

  function forgetReward(id) {
    young.delete(id);
    if (places.delete(id)) save();
    if (rewards) tellRewards(rewards.filter((r) => r.id !== id));
  }

  // Побеждает выбор, сделанный последним: в from награды идут по порядку.
  function movePlace(from, to) {
    const last = [...from].reverse().find((id) => whole.has(id) || places.has(id));
    if (last === undefined) return;
    const where = places.get(last);
    for (const id of [...from, to]) {
      whole.delete(id);
      places.delete(id);
    }
    if (where) places.set(to, where); else whole.add(to);
  }

  // Файлы и выбор человека едут на новую награду. Успел занять её место другой файл — он уступает.
  function moveReward(from, to) {
    for (const file of files.filter((f) => from.includes(f.reward))) {
      const other = holder(to, slotOf(file), file);
      if (other) put(other, null, { manual: false });
      file.reward = to;
    }
    movePlace(from, to);
    if (from.some((id) => spoken.delete(id))) spoken.add(to);
    for (const id of from.filter((x) => faces.has(x))) {
      faces.set(to, faces.get(id));
      if (id !== to) faces.delete(id);
    }
    bind();
    save();
  }

  // Что не сыграло у этих наград, телефон возвращает баллами. Списка наград не спрашиваем: он мог прийти от другого канала.
  const bound = () => [...new Set([...files.map((f) => f.reward).filter(Boolean), ...faces.keys(), ...spoken])];

  // Что телефону пора забрать; null — файлы ещё готовятся: звать его к каждому из полусотни незачем.
  const version = () => (Object.values(blobs).some((b) => b.status === 'queued') ? null : list().version);

  // told — список наград или null, если телефон его не знает.
  function forPhone({ rewards: told, have }) {
    const before = JSON.stringify({ rewards, phone });
    const isWhole = phone && phone.version === list().version && onPhone(list().memes) === phone.total;
    if (told) {
      if (!rewards) log('info', `телефон прислал награды: ${told.length}`);
      setRewards(told);
    }
    const answer = list();
    // Отдали уже всё, а телефон начинает заново — это другой телефон или приложение переставили.
    const isAnother = isWhole && have < phone.total;
    const ready = usedReady();
    phone = { have, version: answer.version, total: answer.memes.length, got: phone && !isAnother ? phone.got.filter((sha) => ready.has(sha)) : [] };
    if (JSON.stringify({ rewards, phone }) !== before) write('rewards.json', { rewards, phone });
    return { state: 'ready', ...answer };
  }

  // null — такого файла (уже) нет.
  function ready(sha) {
    if (!SHA_RE.test(String(sha)) || !usedReady().has(sha)) return null;
    try {
      return { path: at('ready', sha), size: fs.statSync(at('ready', sha)).size };
    } catch (e) {
      return null;
    }
  }

  // --- Страница ---

  function status({ version, memes }) {
    const left = Object.values(blobs).filter((b) => b.status === 'queued').length;
    if (!rewards) return { tone: 'wait', text: 'Откройте Bondcast на телефоне и войдите в Twitch — здесь появятся ваши награды' };
    if (left) return { tone: 'busy', text: `Готовлю файлы, осталось ${left}` };
    if (!rewards.length) return { tone: 'wait', text: 'В Twitch пока нет наград — создайте их в настройках канала' };
    if (!memes.length) return { tone: '', text: 'Назовите файлы как награды — они найдут друг друга сами' };
    if (!phone || phone.version !== version) return { tone: 'wait', text: 'Телефон ещё не забрал новое' };
    const have = onPhone(memes);
    return { tone: have === memes.length ? 'ok' : 'wait', text: `Телефон забрал ${have} из ${memes.length}` };
  }

  function fileView(f) {
    const { kind, status: state, error, cut } = blobs[f.sha];
    return { id: f.id, name: f.name, kind, look: slotOf(f) === 'sound' ? 'audio' : TYPES[kind].split('/')[0], status: state, error: error || null, cut: Boolean(cut), check: f.check && Boolean(rewardOf(f)) };
  }

  function groupView(group) {
    const meme = build(group);
    return { files: group.map(fileView), gainDb: group[0].gainDb, ms: meme ? meme.ms : null, hasSound: Boolean(meme && meme.sound) };
  }

  function looseWhy(f) {
    if (!rewards) return '';
    if (held.has(f.reward)) return 'Переезжает вместе с наградой';
    if (f.reward) return 'Этой награды больше нет в Twitch';
    if (f.manual) return '';
    const found = findReward(f.name, rewards);
    if (found.several) return 'Подходит несколько наград';
    return found.reward ? 'У этой награды уже есть файл' : 'Нет награды с таким именем';
  }

  function view() {
    const loose = [];
    for (const f of files.filter((x) => !rewardOf(x))) {
      const key = fullKey(baseName(f.name));
      const pair = key && loose.find((g) => g.key === key && g.list.every((x) => slotOf(x) !== slotOf(f)));
      if (pair) pair.list.push(f);
      else loose.push({ key, list: [f] });
    }
    return {
      status: status(list()),
      busy: Object.values(blobs).some((b) => b.status === 'queued'),
      frame: frame(),
      rewards: (rewards || []).map((r) => {
        const group = files.filter((f) => f.reward === r.id);
        return { ...r, full: whole.has(r.id), place: places.get(r.id) || null, speak: spoken.has(r.id), face: faces.get(r.id) || null, meme: group.length ? groupView(group) : null };
      }),
      loose: loose.map(({ list: group }) => ({ title: baseName(group[0].name), why: looseWhy(group[0]), ...groupView(group) })),
    };
  }

  function source(id) {
    const file = byId(id);
    return file ? { path: at('orig', file.sha), type: TYPES[blobs[file.sha].kind] } : null;
  }

  return {
    open, check, add, assign, gain, full, place, face, speak, isSpoken: (id) => spoken.has(id), remove, view, source, forPhone, ready, delivered, used, maxTotal,
    tellRewards, addReward, forgetReward, moveReward, bound, spoken: () => [...spoken], version, hold: (ids) => { held = new Set(ids); }, tmpDir: at('tmp'), origPath: (sha) => at('orig', sha),
  };
}

// Маршруты страницы: после авторизации панели и проверки «своя ли страница» (own-page.js).
function mountMemes(app, memes) {
  const reply = (run) => (req, res) => {
    try {
      res.set('Cache-Control', 'no-store');
      run(req.body || {}, req);
      res.json(memes.view());
    } catch (e) {
      if (!e.status) throw e;
      res.status(e.status).json({ error: e.message });
    }
  };
  const jsonOnly = (req, res, next) => (req.is('application/json') ? next() : res.status(415).json({ error: 'непонятный запрос — обновите страницу панели' }));
  app.get('/api/memes', reply(() => {}));
  app.post('/api/memes/assign', jsonOnly, reply(({ files, reward = null }) => memes.assign(files, reward)));
  app.post('/api/memes/gain', jsonOnly, reply(({ files, gainDb }) => memes.gain(files, gainDb)));
  app.post('/api/memes/full', jsonOnly, reply(({ reward, full }) => memes.full(reward, full)));
  app.post('/api/memes/place', jsonOnly, reply(({ reward, place }) => memes.place(reward, place)));
  app.post('/api/memes/speak', jsonOnly, reply(({ reward, speak }) => memes.speak(reward, speak)));
  app.post('/api/memes/face', jsonOnly, reply(({ reward, look, everyone, parts }) => memes.face(reward, look, everyone, parts)));
  app.post('/api/memes/remove', jsonOnly, reply(({ files }) => memes.remove(files)));
  // Чужой файл отдаём с типом, который узнали сами: страницей он не станет, даже если открыть ссылку прямо.
  app.get('/api/memes/files/:id/source', (req, res) => {
    const found = memes.source(req.params.id);
    if (!found) return res.status(404).json({ error: 'Такого файла уже нет' });
    res.set({
      'Content-Type': found.type,
      'X-Content-Type-Options': 'nosniff',
      'Content-Security-Policy': "default-src 'none'; sandbox",
      'Cross-Origin-Resource-Policy': 'same-origin',
    });
    return res.sendFile(found.path, { cacheControl: false, dotfiles: 'allow' }, (e) => { if (e && !res.headersSent) res.status(404).end(); });
  });
}

module.exports = { createMemes, mountMemes, sha256 };
