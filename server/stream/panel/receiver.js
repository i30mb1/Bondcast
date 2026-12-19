// Работает ли приёмник данных (контейнер telemetry). Для эфира он обязателен: по нему телефон дома узнаёт свой сервер и без
// его ответа на домашний адрес не идёт. Снаружи это выглядит как вечное «Подключение…», поэтому о поломке говорит панель.
const SILENT_MS = 15 * 1000;

function createReceiver({ containerState, answers, now = Date.now, silentMs = SILENT_MS }) {
  let silentSince = 0;

  // ok: true — работает, false — нет, null — ещё не ясно. local — то же, что в /api/reachability.
  async function state() {
    const local = await containerState();
    if (!local.running || local.published === false) {
      silentSince = 0;
      return { ok: false, local };
    }
    if (await answers()) {
      silentSince = 0;
      return { ok: true };
    }
    // Контейнер запущен, а ответа нет: пару секунд после старта это нормально.
    silentSince = silentSince || now();
    return { ok: now() - silentSince < silentMs ? null : false, local };
  }

  return { state };
}

module.exports = { createReceiver };
