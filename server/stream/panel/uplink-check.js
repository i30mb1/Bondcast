// Скорость отдачи домашнего интернета — только по кнопке. Шлём нули на тестовый сервер
// Cloudflare и считаем то, что он подтвердил: по отправленному в сокет мерить нельзя,
// Docker Desktop принимает данные себе в память быстрее, чем они уходят в интернет.
const UPLOAD_URL = 'https://speed.cloudflare.com/__up';
const CHUNK = 256 * 1024;
const STREAMS = 6;
const WARMUP_MS = 1500;
const MEASURE_MS = 6000;
// Обещаем «до 30 МБ»: у раздачи с телефона трафик платный. Запас — на заголовки и повторы TCP.
const MAX_BYTES = 28 * 1000 * 1000;

async function measureUplink({ url = UPLOAD_URL, now = Date.now, doFetch = fetch, warmupMs = WARMUP_MS, measureMs = MEASURE_MS } = {}) {
  const body = Buffer.alloc(CHUNK);
  const abort = new AbortController();
  const start = now();
  const end = start + warmupMs + measureMs;
  const acks = [];
  let sent = 0;
  let failure = null;
  const timer = setTimeout(() => abort.abort(), warmupMs + measureMs + 200);
  async function lane() {
    while (now() < end && sent + CHUNK <= MAX_BYTES) {
      sent += CHUNK;
      const from = now();
      try {
        const res = await doFetch(url, { method: 'POST', body, signal: abort.signal });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        await res.arrayBuffer();
        acks.push({ from, to: now() });
      } catch (e) {
        if (!abort.signal.aborted) failure = e;
        return;
      }
    }
  }
  await Promise.all(Array.from({ length: STREAMS }, lane));
  clearTimeout(timer);
  if (acks.length < 2) throw new Error(failure ? `нет связи с сервером проверки (${failure.message})` : 'интернет слишком медленный, чтобы измерить');
  // Кусок, который уходил на границе разгона, засчитываем долей.
  const from = Math.min(start + warmupMs, Math.max(...acks.map((a) => a.to)) - 500);
  const to = Math.max(...acks.map((a) => a.to));
  const bytes = acks.reduce((sum, a) => {
    const part = Math.max(0, Math.min(a.to, to) - Math.max(a.from, from));
    return sum + CHUNK * (a.to > a.from ? part / (a.to - a.from) : a.to > from ? 1 : 0);
  }, 0);
  return Math.round(((bytes * 8) / (to - from) / 1000) * 10) / 10;
}

module.exports = { measureUplink };
