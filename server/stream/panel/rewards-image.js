// Картинка старой награды: Twitch не даёт поставить её через API, поэтому панель сохраняет её для человека.
const HOST = 'https://static-cdn.jtvnw.net/';
const MAX_BYTES = 1024 * 1024;
const LIMIT_MS = 8000;

// Чему можно верить — только содержимому: заголовок и расширение пишет кто угодно.
function imageType(data) {
  if (data.toString('latin1', 0, 8) === '\x89PNG\r\n\x1a\n') return 'image/png';
  if (data.length > 3 && data.readUIntBE(0, 3) === 0xffd8ff) return 'image/jpeg';
  if (data.toString('latin1', 0, 4) === 'RIFF' && data.toString('latin1', 8, 12) === 'WEBP') return 'image/webp';
  return null;
}

// null — картинки нет или она не подходит: перенос от этого не останавливается.
async function fetchImage(url, { get = fetch, limitMs = LIMIT_MS } = {}) {
  if (!String(url).startsWith(HOST)) return null;
  try {
    const res = await get(url, { redirect: 'error', signal: AbortSignal.timeout(limitMs) });
    if (!res.ok || !res.body) return null;
    const chunks = [];
    let size = 0;
    for await (const chunk of res.body) {
      size += chunk.length;
      if (size > MAX_BYTES) return null; // выход из цикла закрывает и соединение
      chunks.push(chunk);
    }
    const data = Buffer.concat(chunks);
    return imageType(data) ? data : null;
  } catch (e) {
    return null;
  }
}

module.exports = { fetchImage, imageType };
