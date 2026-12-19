// Строки эфира → столбцы чисел для графика. Три часа по строке в секунду — это 5 МБ
// JSON с повторяющимися именами полей; столбцами выходит в несколько раз меньше, и
// браузеру не нужно разбирать 10 800 объектов.

// Как свернуть соседние секунды, если эфир очень длинный: оставляем то, ради чего на
// график смотрят, — худшее значение. Счётчики и заряд — последнее.
const PHONE_FIELDS = {
  br: 'min', snd: 'min', bw: 'min',
  rtt: 'max', rttx: 'max', buf: 'max', bufx: 'max', q: 'max', qx: 'max', enc: 'max',
  lost: 'last', ret: 'last', drop: 'last', dl: 'last',
  th: 'max', hr: 'min', bt: 'max', ba: 'last',
};
const LINK_FIELDS = { kb: 'min', q: 'max', fl: 'max', w: 'min' };
const PHASES = ['connecting', 'live', 'retry'];

// 12 часов по секунде. Дольше — сворачиваем вдвое, и так сколько понадобится.
const MAX_ROWS = 43200;
const MAX_LINKS = 8;
const MAX_EVENTS = 20000;
const EVENT_NUMBERS = ['attempt', 'from', 'to', 'id', 'th', 'max', 'min', 'latency', 'p'];
const EVENT_STRINGS = ['ph', 'm', 'n'];

const num = (v) => (Number.isFinite(v) ? v : null);

function fold(a, b, how) {
  if (a == null) return b;
  if (b == null) return a;
  if (how === 'max') return Math.max(a, b);
  return how === 'min' ? Math.min(a, b) : b;
}

function cleanEvent(row, src) {
  const out = { t: row.t, e: String(row.e).slice(0, 24) };
  if (src) out.src = src;
  for (const key of EVENT_NUMBERS) if (Number.isFinite(row[key])) out[key] = row[key];
  for (const key of EVENT_STRINGS) if (typeof row[key] === 'string') out[key] = row[key].slice(0, 200);
  if (typeof row.abr === 'boolean') out.abr = row.abr;
  return out;
}

function createColumns({ maxRows = MAX_ROWS } = {}) {
  let t = [];
  let ph = [];
  let cols = {};
  let links = new Map(); // место -> { id, n, no, up, kb, q, fl, w }
  let events = [];
  let seats = new Map(); // id сети в телефоне -> её место; между порциями живого эфира не сбрасываем

  function reset() {
    t = [];
    ph = [];
    cols = Object.fromEntries(Object.keys(PHONE_FIELDS).map((key) => [key, []]));
    links = new Map();
    events = [];
  }
  reset();

  const blank = (n) => new Array(n).fill(null);

  function halve() {
    const pairs = (list, how) => {
      const out = [];
      for (let i = 0; i < list.length; i += 2) out.push(i + 1 < list.length ? fold(list[i], list[i + 1], how) : list[i]);
      return out;
    };
    t = t.filter((_, i) => i % 2 === 0);
    // В паре секунд важнее та, где эфира не было.
    ph = pairs(ph.map((v) => (v === 1 ? -1 : v)), 'max').map((v) => (v === -1 ? 1 : v));
    for (const key of Object.keys(cols)) cols[key] = pairs(cols[key], PHONE_FIELDS[key]);
    for (const link of links.values()) {
      link.up = pairs(link.up, 'min');
      for (const key of Object.keys(LINK_FIELDS)) link[key] = pairs(link[key], LINK_FIELDS[key]);
    }
  }

  // Вернувшейся сети телефон даёт новый id. Столбец поэтому не на id, а на место — «Wi-Fi»,
  // «Wi-Fi 2»: иначе каждый обрыв заводил бы новую линию, и после восьмой сеть пропадала с графика.
  function seatAll(row) {
    const items = [];
    const ids = new Set();
    for (const item of Array.isArray(row.links) ? row.links : []) {
      if (!item || !Number.isFinite(item.id) || ids.has(item.id) || ids.size >= MAX_LINKS) continue;
      ids.add(item.id);
      const had = seats.get(item.id);
      const n = typeof item.n === 'string' ? item.n.slice(0, 24) : had ? had.n : '';
      items.push({ item, n, seat: had && had.n === n ? had : null });
    }
    const taken = new Set(items.filter((i) => i.seat).map((i) => i.seat.id));
    for (const i of items) {
      for (let no = 1; !i.seat; no++) {
        const id = `${i.n} ${no}`;
        if (!taken.has(id)) i.seat = { id, n: i.n, no };
      }
      taken.add(i.seat.id);
    }
    seats = new Map(items.map((i) => [i.item.id, i.seat]));
    return items;
  }

  function pushSample(row) {
    const at = t.length;
    t.push(row.t);
    const phase = PHASES.indexOf(row.ph);
    ph.push(phase === -1 ? null : phase);
    for (const key of Object.keys(cols)) cols[key].push(num(row[key]));
    const seen = new Set();
    for (const { item, seat } of seatAll(row)) {
      let link = links.get(seat.id);
      if (!link) {
        if (links.size >= MAX_LINKS) continue;
        link = { ...seat, up: blank(at) };
        for (const key of Object.keys(LINK_FIELDS)) link[key] = blank(at);
        links.set(seat.id, link);
      }
      seen.add(seat.id);
      link.up.push(item.a === false ? 0 : 1);
      for (const key of Object.keys(LINK_FIELDS)) link[key].push(num(item[key]));
    }
    for (const link of links.values()) {
      if (seen.has(link.id)) continue;
      link.up.push(null);
      for (const key of Object.keys(LINK_FIELDS)) link[key].push(null);
    }
    if (t.length >= maxRows * 2) halve();
  }

  function push(row) {
    if (!Number.isFinite(row.t) || row.t <= 0) return;
    if (row.k === 's') pushSample(row);
    else if (row.k === 'e' && typeof row.e === 'string' && events.length < MAX_EVENTS) events.push(cleanEvent(row));
  }

  function take() {
    const out = { t, ph, ...cols, links: [...links.values()], events };
    reset();
    return out;
  }

  return { push, take };
}

// Строки сервера за время эфира: скорость приёма своего потока, статистика SRT и
// события srtla_rec (у них имени потока нет, поэтому они общие).
function createServerColumns(stream) {
  let out;
  const reset = () => { out = { t: [], kb: [], srt: { t: [], recv: [], loss: [], ret: [], drop: [] }, events: [] }; };
  reset();

  function push(row) {
    if (!Number.isFinite(row.t)) return;
    if (row.k === 'e') {
      if (typeof row.e === 'string' && out.events.length < MAX_EVENTS) out.events.push(cleanEvent(row, 'server'));
      return;
    }
    if (row.k !== 'srv' || !Array.isArray(row.live)) return;
    const own = row.live.find((s) => s && s.s === stream);
    if (!own) return;
    out.t.push(row.t);
    out.kb.push(num(own.kb));
    if (own.srt) {
      out.srt.t.push(row.t);
      for (const key of ['recv', 'loss', 'ret', 'drop']) out.srt[key].push(num(own.srt[key]));
    }
  }

  function take() {
    const done = out;
    reset();
    return done;
  }

  return { push, take };
}

module.exports = { createColumns, createServerColumns, MAX_ROWS };
