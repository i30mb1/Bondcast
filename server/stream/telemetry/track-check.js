// Не осталась ли запись без картинки или без звука. SRS один раз, по первой отданной пачке,
// решает, какие дорожки есть в эфире, и остальное может выбрасывать: запись, вошедшая между
// первым звуком и первым кадром, 19 минут писала один звук. В srs.conf это выключено, но
// пропажу в записи не видно, пока её не откроют, — поэтому сверяемся ещё и сами.
const fsp = require('fs').promises;

const TRACKS = ['video', 'audio'];
const FLAGS_AT = 4; // место в заголовке FLV, где записано, какие дорожки в файле
const FLAG = { audio: 4, video: 1 };

function createTrackCheck({ waitMs, lackMs, maxLackMs, now }) {
  const firstSeen = new Map(); // имя потока -> когда увидели, что он идёт
  const patience = new Map(); // имя потока -> сколько терпеть пропажу в следующем файле

  return {
    // Начинать ли запись. Эфир совсем без звука или без картинки ждём недолго.
    ready(stream) {
      if (!firstSeen.has(stream.name)) firstSeen.set(stream.name, now());
      return TRACKS.every((track) => stream[track]) || now() - firstSeen.get(stream.name) >= waitMs;
    },

    // Дорожка, которая у SRS есть, а в этой записи так и не появилась; null — всё на месте.
    // Была и прервалась — не наш случай: соединение её пропускает, молчит сам телефон.
    lost(rec, stream) {
      rec.lackSince ||= {};
      for (const track of TRACKS) {
        if (rec.tracks[track] || !stream[track]) delete rec.lackSince[track];
        else rec.lackSince[track] ??= now();
      }
      if (TRACKS.every((track) => rec.tracks[track])) patience.delete(stream.name);
      const limit = patience.get(stream.name) ?? lackMs;
      const track = TRACKS.find((t) => now() - rec.lackSince[t] >= limit) || null;
      // Новый файл не помог — следующий пробуем позже: SRS помнит дорожку, даже когда телефон
      // её больше не шлёт, и без паузы эфир рассыпался бы на файлы по несколько секунд.
      if (track) patience.set(stream.name, Math.min(limit * 2, maxLackMs));
      return track;
    },

    keepOnly(names) {
      for (const map of [firstSeen, patience]) for (const name of map.keys()) if (!names.includes(name)) map.delete(name);
    },
  };
}

// SRS пишет в заголовок то, что знал при подключении. Обещанную, но не пришедшую дорожку плеер
// ждал бы, а о непомеченной мог бы не узнать, — ставим то, что в файле есть на самом деле.
async function markTracks(file, tracks) {
  const handle = await fsp.open(file, 'r+');
  try {
    await handle.write(Buffer.from([(tracks.audio ? FLAG.audio : 0) | (tracks.video ? FLAG.video : 0)]), 0, 1, FLAGS_AT);
  } finally {
    await handle.close();
  }
}

module.exports = { createTrackCheck, markTracks };
