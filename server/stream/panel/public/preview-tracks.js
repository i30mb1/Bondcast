// Не остался ли предпросмотр без картинки или без звука, хотя в эфире они есть. SRS решает,
// какие дорожки отдавать, один раз — при подключении: окно, открытое между первым звуком и первым
// кадром, оставалось чёрным. Сторож в app.js такого не видит — звук играет, время идёт.
// В srs.conf это выключено, но обновление во время эфира SRS не перезапускает.
const TRACKS_LACK_MS = 6000; // столько терпим пропажу, прежде чем переподключиться
const TRACKS_LACK_MAX_MS = 5 * 60 * 1000;

// Один на открытое окно: переживает переподключения плеера.
function createPreviewTracks(now = Date.now) {
  let patience = TRACKS_LACK_MS;
  let startedAt = now();

  const missing = (stream, video) => Boolean(stream) && Boolean(
    (stream.video && !video.videoWidth)
    // Счётчик звука есть только в Chrome и Edge; в остальных о звуке судить не по чему.
    || (stream.audio && video.webkitAudioDecodedByteCount === 0));

  return {
    started() { startedAt = now(); },

    // Пора ли переподключиться. Не помогло — ждём вдвое дольше, чтобы картинка не мигала без
    // конца: SRS помнит дорожку, даже когда телефон её больше не шлёт.
    lost(stream, video) {
      if (!missing(stream, video)) {
        patience = TRACKS_LACK_MS;
        return false;
      }
      if (now() - startedAt < patience) return false;
      patience = Math.min(patience * 2, TRACKS_LACK_MAX_MS);
      return true;
    },
  };
}
