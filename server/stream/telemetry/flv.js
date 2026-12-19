// Разбор потока FLV на целые теги. Нужен записи видео по двум причинам: файл всегда
// кончается целым кадром, а по меткам времени в тегах видно, какой секунде файла
// соответствуют часы сервера. Сами кадры не меняются.
const HEADER_BYTES = 9 + 4;
const TAG_HEADER = 11;
const MAX_TAG = 16 * 1024 * 1024;

// onTag({ type, ts, data }) — data вместе с заголовком и хвостовым размером тега.
function createFlvParser({ onHeader, onTag }) {
  let parts = [];
  let size = 0;
  let need = HEADER_BYTES;
  let started = false;

  return function feed(chunk) {
    parts.push(chunk);
    size += chunk.length;
    if (size < need) return;
    let buf = parts.length === 1 ? parts[0] : Buffer.concat(parts);
    if (!started) {
      if (buf.toString('latin1', 0, 3) !== 'FLV') throw new Error('сервер прислал не видео');
      onHeader(buf.subarray(0, HEADER_BYTES));
      buf = buf.subarray(HEADER_BYTES);
      started = true;
    }
    for (;;) {
      need = TAG_HEADER;
      if (buf.length < need) break;
      const body = buf.readUIntBE(1, 3);
      if (body > MAX_TAG) throw new Error('видеопоток повреждён');
      need = TAG_HEADER + body + 4;
      if (buf.length < need) break;
      // Старший байт времени лежит отдельно, после трёх младших.
      const ts = ((buf[7] << 24) | buf.readUIntBE(4, 3)) >>> 0;
      onTag({ type: buf[0] & 0x1f, ts, data: buf.subarray(0, need) });
      buf = buf.subarray(need);
    }
    parts = buf.length ? [buf] : [];
    size = buf.length;
  };
}

// Тот же тег с другой меткой времени. Копия: исходный буфер общий с соседними тегами.
function shiftTag(data, ts) {
  const out = Buffer.from(data);
  out.writeUIntBE(ts & 0xffffff, 4, 3);
  out[7] = (ts >>> 24) & 0xff;
  return out;
}

module.exports = { createFlvParser, shiftTag };
