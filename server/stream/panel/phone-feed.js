// Что телефон сам говорит об эфире: какие сети несут поток, слабая ли связь, закончен ли эфир. Берём из контейнера
// telemetry тем же живым потоком, что и график на странице. Данных может не быть вовсе (их выключили, это Moblin) —
// тогда view() отдаёт null, и карточка «Сейчас» говорит меньше.
const LABELS = { WIFI: 'Wi-Fi', CELLULAR: 'Сотовая', ETHERNET: 'Кабель', RELAY: 'Bondlink' };
const RING = 60;
// Хвост файла, с которого начинаем: секунд двадцать эфира.
const TAIL_BYTES = 32 * 1024;
const FRESH_MS = 12 * 1000;
const LIVE = 1; // место «live» в списке фаз telemetry/columns.js
// Секунд подряд, чтобы состояние сменилось: одиночный провал не должен мигать на экране.
const LOST_ROWS = 3;
const WEAK_ROWS = 10;
const WEAK_KBPS = 1200;
const PROOF_ROWS = 5;

// Одна секунда эфира: по сетям, без столбцов.
function toRows(phone, clock) {
  return phone.t.map((t, i) => {
    const nets = {};
    for (const link of phone.links) {
      if (link.up[i] == null) continue;
      const net = nets[link.n] || (nets[link.n] = { up: false, kb: 0 });
      net.up = net.up || link.up[i] === 1;
      net.kb += link.up[i] === 1 ? link.kb[i] || 0 : 0;
    }
    return { t: t + clock, ph: phone.ph[i], br: phone.br[i], drop: phone.drop[i], nets };
  });
}

// Слабая связь: телефон десять секунд подряд держит битрейт низким или выбрасывает видео. Выходим так же не спеша.
function weakNow(rows, was, max) {
  // Первые секунды эфира битрейт низкий всегда: телефон только нащупывает сеть.
  const warm = rows.slice(-2 * WEAK_ROWS);
  if (warm.length < 2 * WEAK_ROWS || warm.some((r) => r.ph !== LIVE)) return false;
  const last = rows.slice(-WEAK_ROWS);
  const low = max ? Math.min(WEAK_KBPS, max * 0.4) : WEAK_KBPS;
  const drops = last.filter((r, i) => i && r.drop != null && last[i - 1].drop != null && r.drop > last[i - 1].drop).length;
  if (was) return !(last.every((r) => r.br != null && r.br >= low * 1.2) && drops <= 1);
  return last.every((r) => r.br != null && r.br < low) || drops >= 4;
}

// Сеть, которая несла поток в последнюю минуту, а теперь молчит, — и та, что везёт вместо неё.
function lostNet(rows) {
  const tail = rows.slice(-LOST_ROWS);
  if (tail.length < LOST_ROWS || tail.some((r) => r.ph !== LIVE)) return null;
  const names = [...new Set(rows.flatMap((r) => Object.keys(r.nets)))];
  const carries = (n) => rows.filter((r) => r.nets[n] && r.nets[n].up && r.nets[n].kb > 0).length >= 5;
  const gone = names.find((n) => LABELS[n] && carries(n) && tail.every((r) => !(r.nets[n] && r.nets[n].up)));
  const via = names.find((n) => n !== gone && LABELS[n] && tail.every((r) => r.nets[n] && r.nets[n].up));
  return gone && via ? { gone, via } : null;
}

// Сотовая всегда идёт на внешний адрес (docs/telemetry.md), и её видно здесь, а не по адресу клиента: Docker подменяет
// адреса всех телефонов адресом своей сети.
function provesOutside(rows) {
  const last = rows.slice(-PROOF_ROWS);
  return last.length === PROOF_ROWS && last.every((r) => r.ph === LIVE && r.nets.CELLULAR && r.nets.CELLULAR.up && r.nets.CELLULAR.kb >= 50);
}

function createPhoneFeed({ overview, follow, hash, onOutside = () => {}, now = Date.now }) {
  const feeds = new Map(); // отпечаток имени -> { id, info, rows, weak, stop }
  let known = null; // были ли эфиры с телефона вообще; null — ещё не спросили

  function push(feed, part) {
    feed.info = part.info;
    feed.heardAt = now();
    if (!part.phone.t.length) return;
    feed.rows = [...feed.rows, ...toRows(part.phone, part.info.clock || 0)].slice(-RING);
    feed.weak = weakNow(feed.rows, feed.weak, part.info.max);
    if (now() - feed.rows[feed.rows.length - 1].t < FRESH_MS && provesOutside(feed.rows)) onOutside();
  }

  function drop(key) {
    const feed = feeds.get(key);
    if (feed && feed.stop) feed.stop();
    feeds.delete(key);
  }

  // names — эфиры, которые сейчас идут или недавно пропали. Никого — сервис не трогаем.
  async function tick(names) {
    for (const key of [...feeds.keys()]) if (!names.some((n) => hash(n) === key)) drop(key);
    if (!names.length && known !== null) return;
    const list = await overview();
    if (!Array.isArray(list)) return;
    known = known || list.length > 0;
    for (const name of names) {
      const key = hash(name);
      const session = list.filter((s) => s.stream === key).sort((a, b) => b.start - a.start)[0];
      if (!session) continue;
      let feed = feeds.get(key);
      if (!feed || feed.id !== session.id) {
        drop(key);
        feed = { id: session.id, info: session, rows: [], weak: false, stop: null, heardAt: 0 };
        feeds.set(key, feed);
      }
      feed.info = session;
      if (!session.live || feed.stop) continue;
      const own = feed;
      own.stop = follow(session.id, `${Math.max(0, session.size - TAIL_BYTES)}:${now()}`, (part) => push(own, part), () => { own.stop = null; });
    }
  }

  // null — телефон про этот эфир ничего не рассказывал.
  function view(name) {
    const feed = feeds.get(hash(name));
    if (!feed) return null;
    const { info, rows } = feed;
    const last = rows[rows.length - 1];
    const out = { ended: Boolean(info.ended), start: info.start, end: info.end, fresh: false, nets: [], weak: false, lost: null };
    if (!last || now() - last.t > FRESH_MS || info.ended) return out;
    const total = Object.values(last.nets).reduce((sum, n) => sum + n.kb, 0);
    out.fresh = last.ph === LIVE;
    out.nets = Object.entries(last.nets).filter(([n]) => LABELS[n])
      .map(([n, v]) => ({ id: n, label: LABELS[n], up: v.up, share: total ? Math.round((v.kb * 100) / total) : 0 }));
    out.weak = feed.weak;
    out.lost = lostNet(rows);
    // Пропавшая сеть из строк уходит совсем — на полоске она остаётся серой, пока о ней говорим.
    if (out.lost && !out.nets.some((n) => n.id === out.lost.gone)) out.nets.push({ id: out.lost.gone, label: LABELS[out.lost.gone], up: false, share: 0 });
    out.nets.sort((a, b) => Object.keys(LABELS).indexOf(a.id) - Object.keys(LABELS).indexOf(b.id));
    return out;
  }

  return { tick, view, known: () => known, close: () => [...feeds.keys()].forEach(drop) };
}

module.exports = { createPhoneFeed, toRows, weakNow, lostNet, provesOutside };
