// Пишет дым для rage.js и телефона: node lab/faces/shader/smoke.mjs [--lock <папка-замок>]
// Считает его smoke-bake.js в своём Chrome. Запускать, только если дым поменяли.
//
// Файл — для ReadyPicture.kt и ready-picture.js, числа младшим байтом вперёд:
//   ширина, высота, строк в полосе (по 2 байта), уровней яркости (1 байт), пусто (1 байт);
//   потом полосы снизу вверх: длина (4 байта) и сжатое deflate — строки подряд, в строке все r, все g, все b, все a. Вместо самого
//   уровня — разница со средним соседей слева и снизу.
import fs from 'node:fs'
import path from 'node:path'
import zlib from 'node:zlib'
import {fileURLToPath} from 'node:url'
import {open} from './browser.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const target = path.join(here, '../../../feature/faces/src/commonMain/resources/faces')
const out = path.join(here, '../build/smoke')
const args = process.argv.slice(2)
const lock = args.includes('--lock') ? args[args.indexOf('--lock') + 1] : path.join(out, 'lock')
// по полосе за кадр камеры: на телефоне несколько миллисекунд
const BANDS = 8
const LEVELS = 63

// свет меняется плавно, ему хватает клеток помельче; плотность и жар держат край облака
const FILES = [['smoke-light.bin', 0, 64], ['smoke-body.bin', 1, 96]]

export function pack(pixels, side) {
  const band = side / BANDS
  const head = Buffer.alloc(8)
  head.writeUInt16LE(side, 0)
  head.writeUInt16LE(side, 2)
  head.writeUInt16LE(band, 4)
  head[6] = LEVELS
  const level = (x, y, c) => x < 0 || y < 0 ? 0 : Math.round(pixels[(y * side + x) * 4 + c] * LEVELS / 255)
  const parts = [head]
  for (let from = 0; from < side; from += band) {
    const rows = Math.min(band, side - from)
    const plain = Buffer.alloc(rows * side * 4)
    let at = 0
    for (let y = from; y < from + rows; y++) for (let c = 0; c < 4; c++) for (let x = 0; x < side; x++) {
      plain[at++] = level(x, y, c) - ((level(x - 1, y, c) + level(x, y - 1, c)) >> 1) & 255
    }
    const packed = zlib.deflateSync(plain, {level: 9})
    const size = Buffer.alloc(4)
    size.writeUInt32LE(packed.length)
    parts.push(size, packed)
  }
  return Buffer.concat(parts)
}

const page = `<!doctype html><script type=module>
import {bake, GRID} from './smoke-bake.js'
const post = (p, body) => fetch(p, {method: 'POST', body})
try {
  const cell = +new URLSearchParams(location.search).get('cell')
  for (const [i, pixels] of bake(new OffscreenCanvas(8, 8).getContext('webgl2'), cell).entries()) await post('/pixels?i=' + i, pixels)
  await post('/done', String(cell * GRID))
} catch (e) {
  await post('/log', String(e.stack))
  await post('/done', '')
}
</script>`

fs.mkdirSync(target, {recursive: true})
fs.mkdirSync(out, {recursive: true})
for (const [name, which, cell] of FILES) {
  const pixels = []
  const {done, log} = await open({
    lock, out, query: 'cell=' + cell,
    file: p => p === '/' ? Buffer.from(page) : path.join(here, p),
    post: (url, data) => pixels[url.searchParams.get('i')] = data,
  })
  if (!done) throw new Error(log.join('\n'))
  const packed = pack(pixels[which], +done)
  fs.writeFileSync(path.join(target, name), packed)
  console.log(name, `${+done}×${+done}, байт ${packed.length}`)
}
