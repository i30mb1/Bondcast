// Частота кадров живого эфира. SRS её не отдаёт (frames у SRT-потока всегда 0), поэтому
// читаем пару секунд того же .flv, что и OBS, и считаем кадры по меткам времени.
const COMMON = [24, 25, 30, 48, 50, 60];

// Считает метки видеотегов FLV, пока их не хватит. Возвращает к/с или null.
function createFlvFps({ needMs = 1500 } = {}) {
  let buf = Buffer.alloc(0);
  let head = true;
  let first = null;
  let last = null;
  let frames = 0;
  return function push(chunk) {
    buf = Buffer.concat([buf, chunk]);
    if (head) {
      if (buf.length < 13) return null;
      buf = buf.subarray(13); // заголовок FLV и размер нулевого тега
      head = false;
    }
    while (buf.length >= 11) {
      const size = buf.readUIntBE(1, 3);
      if (buf.length < 11 + size + 4) break;
      // Тип 9 — видео; второй байт 0 у AVC/HEVC — настройки кодека, не кадр.
      const enhanced = size > 0 && (buf[11] & 0x80) !== 0;
      const config = size < 5 || (enhanced ? (buf[11] & 0x0f) === 0 : buf[12] === 0);
      if ((buf[0] & 0x1f) === 9 && !config) {
        const ts = buf.readUIntBE(4, 3) + buf[7] * 0x1000000;
        if (first === null) first = ts;
        else frames += 1;
        last = ts;
      }
      buf = buf.subarray(11 + size + 4);
    }
    if (first === null || last - first < needMs) return null;
    return (frames * 1000) / (last - first);
  };
}

// К ближайшей обычной частоте: метки округлены до миллисекунд, а телефон под нагрузкой
// может потерять кадр. Непонятное число лучше не показывать вовсе.
function snapFps(fps) {
  const best = COMMON.reduce((a, b) => (Math.abs(b - fps) < Math.abs(a - fps) ? b : a));
  return Math.abs(best - fps) / best <= 0.02 ? best : null;
}

async function measureFps(url, { timeoutMs = 5000 } = {}) {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), timeoutMs);
  try {
    const res = await fetch(url, { signal: abort.signal });
    const push = createFlvFps();
    for await (const chunk of res.body) {
      const fps = push(Buffer.from(chunk));
      if (fps) return snapFps(fps);
    }
  } catch (e) {
    // эфир кончился или молчит — просто не знаем
  } finally {
    clearTimeout(timer);
    abort.abort();
  }
  return null;
}

module.exports = { createFlvFps, snapFps, measureFps };
