// Пишет готовую картинку для ReadyPicture.kt и ready-picture.js, числа младшим байтом вперёд:
//   ширина, высота, строк в полосе (по 2 байта), уровней яркости (1 байт), пусто (1 байт);
//   потом полосы снизу вверх: длина (4 байта) и сжатое deflate — строки подряд, в строке все r, все g, все b, все a. Вместо самого
//   уровня — разница со средним соседей слева и снизу.
import zlib from 'node:zlib'

/** @param pixels rgba по байту, первая строка нижняя. @param rows строк в полосе: полоса разбирается за раз. @param levels не больше 127. */
export function pack(pixels, side, rows, levels) {
  const head = Buffer.alloc(8)
  head.writeUInt16LE(side, 0)
  head.writeUInt16LE(side, 2)
  head.writeUInt16LE(rows, 4)
  head[6] = levels
  const level = (x, y, c) => x < 0 || y < 0 ? 0 : Math.round(pixels[(y * side + x) * 4 + c] * levels / 255)
  const parts = [head]
  for (let from = 0; from < side; from += rows) {
    const here = Math.min(rows, side - from)
    const plain = Buffer.alloc(here * side * 4)
    let at = 0
    for (let y = from; y < from + here; y++) for (let c = 0; c < 4; c++) for (let x = 0; x < side; x++) {
      plain[at++] = level(x, y, c) - ((level(x - 1, y, c) + level(x, y - 1, c)) >> 1) & 255
    }
    const packed = zlib.deflateSync(plain, {level: 9})
    const size = Buffer.alloc(4)
    size.writeUInt32LE(packed.length)
    parts.push(size, packed)
  }
  return Buffer.concat(parts)
}
