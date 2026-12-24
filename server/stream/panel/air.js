// Когда какой эфир начался, пропал и сколько раз обрывался. Считаем по списку SRS: он знает только «сейчас».
// SRS сам держит пропавший эфир пять секунд, поэтому короткие заминки сюда не доходят.
const FORGET_MS = 30 * 60 * 1000;
// Вернулся позже — это уже новый эфир, а не обрыв.
const SAME_AIR_MS = 10 * 60 * 1000;
const STALE_MS = 7 * 1000;
const LOST_MS = 2 * 60 * 1000;

function createAir({ now = Date.now } = {}) {
  const airs = new Map(); // имя -> { name, startedAt, liveSince, goneAt, breaks, finished, joined }
  let heardAt = 0;

  function note(streams) {
    const t = now();
    const first = !heardAt; // эфир уже шёл, когда панель включили: его начала она не видела
    heardAt = t;
    const live = new Set(streams.map((s) => s.name));
    for (const name of live) {
      const air = airs.get(name);
      if (!air || (air.goneAt && (air.finished || t - air.goneAt > SAME_AIR_MS))) {
        airs.set(name, { name, startedAt: t, liveSince: t, goneAt: null, breaks: 0, finished: false, joined: first });
      } else if (air.goneAt) {
        Object.assign(air, { liveSince: t, goneAt: null, breaks: air.breaks + 1 });
      }
    }
    for (const [name, air] of airs) {
      if (!live.has(name) && !air.goneAt) air.goneAt = t;
      if (air.goneAt && t - air.goneAt > FORGET_MS) airs.delete(name);
    }
  }

  // Телефон сам сказал, что эфир закончен.
  function finish(name) {
    const air = airs.get(name);
    if (air && air.goneAt) air.finished = true;
  }

  // SRS молчит — «в эфире» уже не факт, а воспоминание.
  const fresh = () => heardAt > 0 && now() - heardAt < STALE_MS;

  // Чей эфир показать: свой, если он идёт; иначе любой живой; иначе последний пропавший. friend — эфир друга (имя или
  // несколько), он не «телефон».
  function pick({ name, friend } = {}) {
    const list = [...airs.values()].filter((a) => a.name === name || ![].concat(friend).includes(a.name));
    const live = list.filter((a) => !a.goneAt);
    const own = airs.get(name);
    // Два телефона: свой пропал, а второй в эфире. Говорим про обрыв — его иначе не заметить. Но если второй вышел уже
    // после, это тот же человек сменил имя: старое не вспоминаем.
    const lost = own && own.goneAt && !own.finished && now() - own.goneAt < LOST_MS && live.some((a) => a.liveSince < own.goneAt);
    if (live.length) return live.find((a) => a.name === name) || (lost ? own : live[0]);
    return list.sort((a, b) => b.goneAt - a.goneAt)[0] || null;
  }

  return { note, finish, fresh, pick, names: () => [...airs.keys()], list: () => [...airs.values()], silentMs: () => (heardAt ? now() - heardAt : null) };
}

module.exports = { createAir, SAME_AIR_MS };
