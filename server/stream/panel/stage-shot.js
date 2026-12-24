// Кадр эфира для окна награды (docs/memes.md, «Кадр эфира»): одна картинка из SRS, чтобы ставить мем на настоящий кадр.
// Из потока берём только описание кодека и первый ключевой кадр — SRS отдаёт их сразу, а ffmpeg разбирает одну картинку.
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnApart } = require('./memes-convert');

const WIDTH = 960;
const MAX_HEIGHT = 4096;
const MAX_PIXELS = 50e6;
const MAX_TAG = 8 * 1024 * 1024;
const MAX_JPEG = 4 * 1024 * 1024;
const MAX_TEXT = 64 * 1024;
const DARK = 24; // девять точек из десяти темнее — на таком кадре ничего не разглядеть
const FLAT = 6; // почти одного цвета: камера закрыта или картинка сломана
const MAX_NAMES = 20;

const TIMES = {
  first: 15 * 1000, // в первые секунды камера ещё ловит свет и резкость
  every: 5 * 60 * 1000,
  retry: 60 * 1000,
  asked: 5 * 1000,
  stream: 8 * 1000,
  picture: 8 * 1000,
};

// --- Поток ---

const FLV_HEAD = Buffer.from([...Buffer.from('FLV'), 1, 1, 0, 0, 0, 9, 0, 0, 0, 0]);
const TAG_HEAD = 11;
const HEVC = 12;

// SRS подписывает HEVC старым номером кодека, а ffmpeg его не понимает. То же для записи — telemetry/hevc-tag.js.
function standardHevc(body) {
  if ((body[0] & 0x80) || (body[0] & 0x0f) !== HEVC) return body;
  const isFrame = body[1] === 1;
  return Buffer.concat([Buffer.from([0x80 | (body[0] & 0x70) | body[1]]), Buffer.from('hvc1'), body.subarray(isFrame ? 2 : 5)]);
}

function videoTag(body) {
  const head = Buffer.alloc(TAG_HEAD);
  head[0] = 9;
  head.writeUIntBE(body.length, 1, 3);
  const size = Buffer.alloc(4);
  size.writeUInt32BE(TAG_HEAD + body.length);
  return Buffer.concat([head, body, size]);
}

// Возвращает ролик из одного ключевого кадра, а пока он не пришёл — null.
function createKeyframe() {
  let parts = [];
  let size = 0;
  let need = FLV_HEAD.length;
  let isStarted = false;
  let config = null;
  return function push(chunk) {
    parts.push(chunk);
    size += chunk.length;
    if (size < need) return null;
    let buf = parts.length === 1 ? parts[0] : Buffer.concat(parts);
    if (!isStarted) {
      if (buf.toString('latin1', 0, 3) !== 'FLV') throw new Error('сервер прислал не видео');
      buf = buf.subarray(FLV_HEAD.length);
      isStarted = true;
    }
    for (;;) {
      need = TAG_HEAD;
      if (buf.length < need) break;
      const length = buf.readUIntBE(1, 3);
      if (length > MAX_TAG) throw new Error('видеопоток повреждён');
      need = TAG_HEAD + length + 4;
      if (buf.length < need) break;
      const body = buf.subarray(TAG_HEAD, TAG_HEAD + length);
      if ((buf[0] & 0x1f) === 9 && length > 5) {
        const packet = body[0] & 0x80 ? body[0] & 0x0f : body[1];
        const isKey = ((body[0] >> 4) & 7) === 1;
        if (packet === 0) config = Buffer.from(body);
        else if (isKey && config && (packet === 1 || packet === 3)) return Buffer.concat([FLV_HEAD, ...[config, body].map((b) => videoTag(standardHevc(b)))]);
      }
      buf = buf.subarray(need);
    }
    parts = buf.length ? [buf] : [];
    size = buf.length;
    return null;
  };
}

async function readKeyframe(url, limitMs) {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), limitMs);
  try {
    const res = await fetch(url, { signal: abort.signal });
    if (!res.ok) throw new Error(`сервер видео ответил ${res.status}`);
    const push = createKeyframe();
    for await (const chunk of res.body) {
      const clip = push(Buffer.from(chunk));
      if (clip) return clip;
    }
    throw new Error('эфир кончился раньше, чем пришла картинка');
  } catch (e) {
    throw abort.signal.aborted ? new Error('картинка не пришла вовремя') : e;
  } finally {
    clearTimeout(timer);
    abort.abort();
  }
}

// --- Картинка ---

// Размер — из самого файла; null — это не JPEG.
function jpegSize(b) {
  if (b.length < 4 || b[0] !== 0xff || b[1] !== 0xd8) return null;
  for (let at = 2; at + 9 <= b.length && b[at] === 0xff; at += 2 + b.readUInt16BE(at + 2)) {
    if (b[at + 1] >= 0xc0 && b[at + 1] <= 0xc2) return { width: b.readUInt16BE(at + 7), height: b.readUInt16BE(at + 5) };
  }
  return null;
}

// Сети ffmpeg не видит вовсе: ролик получает и картинку отдаёт через свои stdin и stdout.
function decode(ffmpeg, clip, limitMs) {
  const filters = [
    `scale=w=${WIDTH}:h='min(${MAX_HEIGHT},2*round(${WIDTH / 2}*ih/(iw*sar)))':out_range=full`,
    'setsar=1', 'format=yuvj420p', 'signalstats', 'metadata=print',
  ].join(',');
  const args = ['-hide_banner', '-nostats', '-threads', '1', '-protocol_whitelist', 'pipe', '-max_pixels', String(MAX_PIXELS), '-f', 'flv', '-i', 'pipe:0',
    '-an', '-sn', '-dn', '-vf', filters, '-frames:v', '1', '-c:v', 'mjpeg', '-threads', '1', '-q:v', '4', '-map_metadata', '-1', '-f', 'image2pipe', 'pipe:1'];
  return new Promise((resolve, reject) => {
    const child = spawnApart(ffmpeg, args, { cwd: os.tmpdir(), stdio: ['pipe', 'pipe', 'pipe'] });
    const out = [];
    let size = 0;
    let said = '';
    const stop = (e) => { clearTimeout(timer); child.kill('SIGKILL'); reject(e); };
    const timer = setTimeout(() => stop(new Error('ffmpeg не успел')), limitMs);
    child.stdout.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_JPEG) stop(new Error('картинка слишком большая'));
      else out.push(chunk);
    });
    child.stderr.setEncoding('utf8');
    child.stderr.on('data', (s) => { said = (said + s).slice(-MAX_TEXT); });
    child.on('error', stop);
    child.on('close', (code) => {
      clearTimeout(timer);
      const data = Buffer.concat(out);
      const of = (name) => Number((new RegExp(`signalstats\\.${name}=([\\d.]+)`).exec(said) || [])[1]);
      const [low, high] = [of('YLOW'), of('YHIGH')];
      if (code !== 0 || !jpegSize(data)) reject(new Error(`ffmpeg: ${said.trim().split('\n').slice(-2).join(' | ').slice(0, 300) || 'картинки нет'}`));
      else resolve({ data, isBlank: high < DARK || high - low < FLAT });
    });
    child.stdin.on('error', () => {}); // ffmpeg закончил раньше, чем дочитал
    child.stdin.end(clip);
  });
}

const createCapture = ({ ffmpeg = 'ffmpeg', base = 'http://srs:8080/live', times = TIMES } = {}) => async (name) => (
  decode(ffmpeg, await readKeyframe(`${base}/${encodeURIComponent(name)}.flv`, times.stream), times.picture));

// --- Когда и чей ---

// air — air.js, memory — memory.js, capture(имя эфира) — { data, isBlank }.
function createStageShot({ file, air, memory, capture, logger, now = Date.now, times = TIMES }) {
  let shot = null; // { at, width, height, data }
  let working = null;
  let triedAt = -Infinity;
  let next = { key: null, at: 0 }; // когда брать следующий кадр этого эфира
  let isTroubled = false;

  function open() {
    try {
      const data = fs.readFileSync(file);
      const size = jpegSize(data);
      if (size) shot = { at: Math.round(fs.statSync(file).mtimeMs), ...size, data };
    } catch (e) {
      if (e.code !== 'ENOENT') complain(`прежний не прочитался: ${e.message}`);
    }
  }

  // Об одной и той же беде — одна строка, пока кадр снова не получится.
  function complain(text) {
    if (!isTroubled) logger.log('panel', 'warn', `кадр эфира: ${text}`);
    isTroubled = true;
  }

  // Какое имя своё, а какое отдано другу, знает только страница. У каждого браузера имена свои, поэтому помним все.
  function noteNames({ name, friend }) {
    const known = memory.get('streams') || { own: [], friends: [] };
    const isNew = (list, value) => typeof value === 'string' && value !== '' && value.length <= 200 && !list.includes(value);
    const add = (list, value) => (isNew(list, value) ? [value, ...list].slice(0, MAX_NAMES) : list);
    const [own, friends] = [add(known.own, name), add(known.friends, friend)];
    if (own !== known.own || friends !== known.friends) memory.set('streams', { own, friends });
  }

  // Свой эфир, который идёт сейчас, или null. Страницу ещё не открывали — друг это или нет, не узнать: не снимаем.
  function live() {
    const known = memory.get('streams');
    if (!known || !known.own.length || !air.fresh()) return null;
    const { own, friends } = known;
    const name = own.find((x) => air.list().some((a) => a.name === x && !a.goneAt)) || own[0];
    const current = air.pick({ name, friend: friends.filter((x) => x !== name) });
    return current && !current.goneAt ? current : null;
  }

  function store(data) {
    const at = now();
    shot = { at, ...jpegSize(data), data };
    fs.writeFileSync(`${file}.tmp`, data);
    fs.utimesSync(`${file}.tmp`, at / 1000, at / 1000);
    fs.renameSync(`${file}.tmp`, file);
  }

  async function run({ name, startedAt }) {
    let isDone = false;
    try {
      const { data, isBlank } = await capture(name);
      const still = live();
      if (!still || still.name !== name) return; // пока снимали, эфир кончился или оказался чужим
      if (isBlank) {
        complain('почти чёрный или пустой, оставляю прежний');
        return;
      }
      isDone = true;
      store(data);
      isTroubled = false;
    } catch (e) {
      complain(e.message);
    } finally {
      triedAt = now();
      next = { key: `${startedAt} ${name}`, at: triedAt + (isDone ? times.every : times.retry) };
    }
  }

  // Просят несколько страниц сразу — работа одна.
  function take(current) {
    working ||= run(current).finally(() => { working = null; });
    return working;
  }

  function tick() {
    const current = live();
    if (!current || now() - current.liveSince < times.first) return;
    if (next.key === `${current.startedAt} ${current.name}` && now() < next.at) return;
    take(current);
  }

  // Свежий по просьбе страницы.
  async function refresh() {
    const current = live();
    if (working) await working;
    else if (current && now() - triedAt >= times.asked) await take(current);
    return view();
  }

  function view() {
    if (!shot) return null;
    const { at, width, height } = shot;
    return { at, width, height, live: live() !== null };
  }

  return { open, noteNames, tick, refresh, view, data: () => (shot ? shot.data : null) };
}

// Кадр — личное: маршруты только после авторизации панели и проверки «своя ли страница» (own-page.js).
function mountStageShot(app, stage) {
  // Имена эфиров страница и так говорит карточке «Сейчас» (now.js) — слушаем там же.
  app.get('/api/now', (req, res, next) => {
    stage.noteNames(req.query);
    next();
  });
  app.get('/api/memes/frame', (req, res) => {
    const data = stage.data();
    res.set('Cache-Control', 'no-store');
    if (!data) return res.status(404).json({ error: 'Кадра эфира ещё нет' });
    return res.set({
      'Content-Type': 'image/jpeg',
      'X-Content-Type-Options': 'nosniff',
      'Content-Security-Policy': "default-src 'none'; sandbox",
      'Cross-Origin-Resource-Policy': 'same-origin',
    }).end(data);
  });
  app.post('/api/memes/frame', (req, res, next) => {
    stage.refresh().then((frame) => res.set('Cache-Control', 'no-store').json({ frame }), next);
  });
}

module.exports = { createStageShot, createCapture, mountStageShot, createKeyframe, jpegSize, TIMES };
