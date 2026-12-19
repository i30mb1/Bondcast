// Файлы данных об эфире: куски с телефона, строки сервера, пределы места.
// Источник правды о том, что дошло, — размер файла эфира (docs/telemetry.md).
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const { EventEmitter } = require('events');
const { ID_RE, generatePassword } = require('./sign');

const MB = 1024 * 1024;
const LIMITS = {
  session: 200 * MB,
  total: 5 * 1024 * MB,
  minFree: 500 * MB, // ниже не пишем: диск забит — стриму и Windows он нужнее
};
// Эфир «идёт», если недавно что-то пришло. Запас большой: телефон шлёт, только когда у сети есть запас.
const LIVE_MS = 60 * 1000;
// Приложение убили на ходу — хвост старого эфира оно дошлёт потом. Данные свежие, а сам
// эфир нет: идущим считаем тот, у которого последняя строка отстала не больше, чем на это.
const LIVE_LAG_MS = 5 * 60 * 1000;
// А стирать ради места нельзя и тот, что просто надолго замолчал.
const PROTECT_MS = 60 * 60 * 1000;
const INFO_SAVE_MS = 10 * 1000;
// Длиннее настоящих строк не бывает — это мусор, держать его в памяти незачем.
const MAX_LINE = 64 * 1024;
const RING_ROWS = 1800;

const META_FIELDS = ['app', 'code', 'debug', 'os', 'osv', 'model', 'stream', 'bonding', 'direct', 'abr', 'max', 'min', 'latency', 'w', 'h', 'fps', 'codec'];

// Подпись проверена, но содержимое всё равно чужое: берём известные поля и короткие значения.
function cleanMeta(row) {
  const meta = {};
  for (const key of META_FIELDS) {
    const v = row[key];
    if (typeof v === 'string') meta[key] = v.slice(0, 64);
    else if (typeof v === 'boolean' || Number.isFinite(v)) meta[key] = v;
  }
  return meta;
}

function parseRow(text) {
  try {
    const row = JSON.parse(text);
    return row && typeof row === 'object' && !Array.isArray(row) ? row : null;
  } catch (e) {
    return null;
  }
}

async function writeAtomic(file, text) {
  await fsp.writeFile(`${file}.tmp`, text);
  await fsp.rename(`${file}.tmp`, file);
}

async function sizeOf(file) {
  try {
    return (await fsp.stat(file)).size;
  } catch (e) {
    if (e.code === 'ENOENT') return 0;
    throw e;
  }
}

// Строки файла с from по to; недописанная последняя не отдаётся.
async function readRows(file, onRow, { from = 0, to = Infinity } = {}) {
  if (to <= from) return;
  const stream = fs.createReadStream(file, { start: from, end: to === Infinity ? undefined : to - 1 });
  let tail = Buffer.alloc(0);
  try {
    for await (const chunk of stream) {
      let buf = tail.length ? Buffer.concat([tail, chunk]) : chunk;
      let start = 0;
      for (let nl = buf.indexOf(10); nl !== -1; nl = buf.indexOf(10, start)) {
        const row = parseRow(buf.toString('utf8', start, nl));
        if (row) onRow(row);
        start = nl + 1;
      }
      buf = buf.subarray(start);
      tail = buf.length > MAX_LINE ? Buffer.alloc(0) : Buffer.from(buf);
    }
  } catch (e) {
    if (e.code !== 'ENOENT') throw e;
  }
}

function createStore({ dir, now = Date.now, limits = {}, freeBytes, tzOffsetMin = 0, log = () => {} }) {
  const lim = { ...LIMITS, ...limits };
  const sessionsDir = path.join(dir, 'sessions');
  const serverDir = path.join(dir, 'server');
  for (const d of [sessionsDir, serverDir]) fs.mkdirSync(d, { recursive: true });

  const events = new EventEmitter();
  events.setMaxListeners(0);
  const sessions = new Map(); // id -> { info, size, tail, savedAt }
  const queues = new Map(); // id -> хвост очереди
  const ring = []; // последние строки сервера, чтобы живой график не перечитывал файл дня
  let used = 0;
  let free = null; // { at, bytes }

  const dataPath = (id) => path.join(sessionsDir, `${id}.jsonl`);
  const infoPath = (id) => path.join(sessionsDir, `${id}.json`);

  // Всё, что трогает файл одного эфира, идёт по очереди: иначе два куска с одним
  // смещением прошли бы проверку размера одновременно и легли бы оба.
  function enqueue(id, job) {
    const run = (queues.get(id) || Promise.resolve()).then(job);
    const settled = run.catch(() => {});
    queues.set(id, settled);
    settled.then(() => { if (queues.get(id) === settled) queues.delete(id); });
    return run;
  }

  async function freeSpace() {
    if (free && now() - free.at < 5000) return free.bytes;
    let bytes = null;
    try {
      if (freeBytes) bytes = await freeBytes();
      else {
        const s = await fsp.statfs(dir);
        bytes = s.bavail * s.bsize;
      }
    } catch (e) { /* не узнали — пределы ниже просто не сработают */ }
    free = { at: now(), bytes };
    return bytes;
  }

  function noteRow(info, row) {
    if (row.k === 'meta' && !info.meta) info.meta = cleanMeta(row);
    // Нулевое или кривое время испортило бы границы эфира.
    if (Number.isFinite(row.t) && row.t > 0) {
      if (info.firstT == null) info.firstT = row.t;
      info.lastT = Math.max(info.lastT || 0, row.t);
    }
    if (row.k === 'e' && row.e === 'end') info.ended = true;
  }

  // Разбирает дописанное. scanned — до какого байта файл уже учтён: после падения
  // контейнера с него и продолжаем, поэтому info можно сохранять не на каждый кусок.
  function scan(s, chunk) {
    const buf = s.tail.length ? Buffer.concat([s.tail, chunk]) : chunk;
    let start = 0;
    for (let nl = buf.indexOf(10); nl !== -1; nl = buf.indexOf(10, start)) {
      const row = parseRow(buf.toString('utf8', start, nl));
      if (row) noteRow(s.info, row);
      start = nl + 1;
    }
    s.info.scanned += start;
    const rest = buf.subarray(start);
    if (rest.length > MAX_LINE) {
      s.info.scanned += rest.length;
      s.tail = Buffer.alloc(0);
    } else {
      s.tail = Buffer.from(rest);
    }
  }

  async function saveInfo(s, force) {
    if (!force && now() - s.savedAt < INFO_SAVE_MS) return;
    s.savedAt = now();
    try {
      await writeAtomic(infoPath(s.info.id), JSON.stringify(s.info));
    } catch (e) {
      log(`не сохранились сведения об эфире ${s.info.id}: ${e.message}`);
    }
  }

  const freshInfo = (id) => ({ id, createdAt: now(), lastAt: now(), from: null, clock: null, firstT: null, lastT: null, ended: false, scanned: 0, meta: null });

  async function load(id) {
    const size = await sizeOf(dataPath(id));
    let info = freshInfo(id);
    try {
      const saved = JSON.parse(await fsp.readFile(infoPath(id), 'utf8'));
      if (saved && saved.id === id && saved.scanned <= size) info = { ...info, ...saved };
    } catch (e) { /* сведений нет или битые — соберём из самого файла */ }
    // Сведения потерялись: о времени приёма знает только дата файла.
    if (size && !info.scanned) info.createdAt = info.lastAt = (await fsp.stat(dataPath(id))).mtimeMs;
    const s = { info, size, tail: Buffer.alloc(0), savedAt: 0 };
    if (info.scanned < size) {
      for await (const chunk of fs.createReadStream(dataPath(id), { start: info.scanned })) scan(s, chunk);
    }
    return s;
  }

  async function init() {
    for (const name of await fsp.readdir(sessionsDir)) {
      const id = name.replace(/\.jsonl$/, '');
      if (!name.endsWith('.jsonl') || !ID_RE.test(id)) continue;
      const s = await load(id);
      used += s.size;
      sessions.set(id, s);
    }
    for (const name of await fsp.readdir(serverDir)) used += await sizeOf(path.join(serverDir, name));
  }

  const isProtected = (info) => !info.ended && now() - info.lastAt < PROTECT_MS;

  // Места больше нет — уходит самое старое: эфиры и дневные файлы сервера вперемешку по дате.
  async function makeRoom(need, currentId) {
    if (used + need <= lim.total) return true;
    const today = dayName(now());
    const items = [...sessions.values()]
      .filter((s) => s.info.id !== currentId && !isProtected(s.info))
      .map((s) => ({ at: s.info.lastAt, drop: () => remove(s.info.id) }));
    for (const name of await fsp.readdir(serverDir)) {
      if (name >= today) continue;
      const file = path.join(serverDir, name);
      const st = await fsp.stat(file);
      items.push({ at: st.mtimeMs, drop: async () => { await fsp.unlink(file); used -= st.size; } });
    }
    items.sort((a, b) => a.at - b.at);
    for (const item of items) {
      if (used + need <= lim.total) break;
      await item.drop().catch(() => {}); // соседний эфир мог стереть то же самое раньше нас
    }
    return used + need <= lim.total;
  }

  async function hasRoom(need, currentId) {
    const bytes = await freeSpace();
    if (bytes != null && bytes - need < lim.minFree) return false;
    return makeRoom(need, currentId);
  }

  // Либо кусок лёг целиком, либо файл остался прежним: иначе размер соврал бы о том, что дошло.
  async function appendWhole(file, size, body) {
    const handle = await fsp.open(file, 'a');
    try {
      await handle.appendFile(body);
    } catch (e) {
      await handle.truncate(size).catch(() => {});
      throw e;
    } finally {
      await handle.close();
    }
  }

  // → { status, size }: коды и правила — в docs/telemetry.md.
  function append({ id, offset, sentAt, receivedAt, body, from }) {
    return enqueue(id, async () => {
      let s = sessions.get(id);
      const size = await sizeOf(dataPath(id));
      const isNew = !s;
      if (isNew) s = await load(id);
      // Файл укоротили или стёрли мимо нас — разбираем его заново.
      else if (size !== s.size) {
        used += size - s.size;
        const { createdAt, clock } = s.info;
        Object.assign(s, { info: { ...freshInfo(id), createdAt, clock, from: s.info.from }, size, tail: Buffer.alloc(0) });
        if (size) for await (const chunk of fs.createReadStream(dataPath(id))) scan(s, chunk);
      }

      const known = offset + body.length <= size;
      if (!known && offset !== size) return { status: 409, size };
      if (!known) {
        if (size + body.length > lim.session) return { status: 413, size };
        if (!(await hasRoom(body.length, id))) return { status: 507, size };
        try {
          await appendWhole(dataPath(id), size, body);
        } catch (e) {
          log(`эфир ${id} не записался: ${e.code || e.message}`);
          return { status: e.code === 'ENOSPC' ? 507 : 500, size };
        }
        s.size = size + body.length;
        used += body.length;
        s.info.lastAt = receivedAt;
        s.info.from = from;
        scan(s, body);
      }
      // Часы телефона: разница включает дорогу, поэтому верим самой быстрой доставке.
      const diff = receivedAt - sentAt;
      const clockMoved = s.info.clock == null || diff < s.info.clock;
      if (clockMoved) s.info.clock = diff;
      sessions.set(id, s);
      if (isNew) log(`новый эфир ${id}`);
      await saveInfo(s, isNew || s.info.ended);
      if (!known || clockMoved) events.emit('append', id);
      return { status: 200, size: s.size };
    });
  }

  async function remove(id) {
    const s = sessions.get(id);
    if (!s) return false;
    await fsp.rm(dataPath(id), { force: true });
    await fsp.rm(infoPath(id), { force: true });
    used -= s.size;
    sessions.delete(id);
    return true;
  }

  const isLive = (info) => !info.ended && now() - info.lastAt < LIVE_MS
    && (info.lastT == null || now() - (info.lastT + (info.clock || 0)) < LIVE_LAG_MS);

  function summary(s) {
    const { info } = s;
    const clock = info.clock || 0;
    return {
      ...(info.meta || {}),
      id: info.id,
      live: isLive(info),
      ended: info.ended,
      clock,
      start: info.firstT == null ? info.createdAt : info.firstT + clock,
      end: info.lastT == null ? info.lastAt : info.lastT + clock,
      lastAt: info.lastAt,
      size: s.size,
    };
  }

  function list() {
    return [...sessions.values()].map(summary).sort((a, b) => b.start - a.start);
  }

  function get(id) {
    const s = sessions.get(id);
    return s ? summary(s) : null;
  }

  // Докуда файл разобран построчно — живой график читает только целые строки.
  const scannedOf = (id) => (sessions.has(id) ? sessions.get(id).info.scanned : 0);

  // --- Строки сервера ------------------------------------------------------------

  // Дата в имени файла — по часам стримера, а не UTC контейнера.
  const dayName = (ms) => `${new Date(ms + tzOffsetMin * 60000).toISOString().slice(0, 10)}.jsonl`;

  function appendServer(row) {
    ring.push(row);
    if (ring.length > RING_ROWS) ring.shift();
    events.emit('server');
    return enqueue('server', async () => {
      const line = `${JSON.stringify(row)}\n`;
      if (!(await hasRoom(line.length))) return;
      await fsp.appendFile(path.join(serverDir, dayName(row.t)), line);
      used += Buffer.byteLength(line);
    });
  }

  // Строки сервера с fromT (не включая) по toT.
  async function serverRows(fromT, toT, onRow) {
    const take = (row) => { if (row.t > fromT && row.t <= toT) onRow(row); };
    if (ring.length && ring[0].t <= fromT) {
      ring.forEach(take);
      return;
    }
    // Дни перебираем по часам стримера, плюс последний — шаг в сутки мог его перескочить.
    const days = new Set();
    for (let t = fromT; t < toT && days.size < 60; t += 24 * 3600 * 1000) days.add(dayName(t));
    days.add(dayName(toT));
    for (const name of days) await readRows(path.join(serverDir, name), take);
  }

  // --- Пароль ----------------------------------------------------------------------

  const passwordPath = path.join(dir, 'password.txt');
  let password = null;
  let passwordAt = 0;

  // Файл перечитываем: пароль можно сменить, просто вписав свой.
  function getPassword() {
    if (password && now() - passwordAt < 5000) return password;
    passwordAt = now();
    let text = '';
    try {
      text = fs.readFileSync(passwordPath, 'utf8').replace(/^\uFEFF/, '').trim();
    } catch (e) {
      if (e.code !== 'ENOENT') throw e;
    }
    if (!text) {
      text = generatePassword();
      fs.writeFileSync(passwordPath, text, { mode: 0o600 });
    }
    password = text;
    return password;
  }

  // Дозапись сведений при штатной остановке.
  async function flush() {
    for (const s of sessions.values()) if (s.savedAt) await saveInfo(s, true);
  }

  return {
    init, append, list, get, scannedOf, appendServer, serverRows, getPassword, freeSpace, flush, events, dataPath,
    remove: (id) => enqueue(id, () => remove(id)),
    usage: () => ({ used, limit: lim.total }),
  };
}

module.exports = { createStore, readRows, writeAtomic, cleanMeta, LIMITS, LIVE_MS };
