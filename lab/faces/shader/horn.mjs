// Пишет рог для rage.js и телефона: node lab/faces/shader/horn.mjs. Берёт то, что испёк lab/faces/horn/bake.py в lab/faces/build/horn.
//
// horn.bin — для RageHorn.kt и ready-horn.js, числа младшим байтом вперёд: вершин и треугольников (по 2 байта), длина сжатого (4 байта),
// сжатое deflate. В нём — у вершин место (3 × 2 байта), нормаль (3), точка на картинке (2 × 2), доля длины от корня (2); номера вершин (по 2).
// Каждое число — разница с прошлым таким же; младшие байты лежат отдельно от старших.
import fs from 'node:fs'
import path from 'node:path'
import zlib from 'node:zlib'
import {fileURLToPath} from 'node:url'
import {pack} from './pack-picture.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const from = path.join(here, '../build/horn')
const target = path.join(here, '../../../feature/faces/src/commonMain/resources/faces')
// на экране рог — точек пятьсот в длину, крупнее картинка не видна
const SIDE = 512
const ROWS = 64
const LEVELS = 63
/** Дальше этого от корня точек нет. */
const REACH = 1.2

const file = fs.readFileSync(path.join(from, 'horn.bin'))
const [count, numbers, side] = [0, 4, 8].map(at => file.readUInt32LE(at))
const vertex = (i, k) => file.readFloatLE(12 + (i * 9 + k) * 4)
const plain = []
const row = (list, bytes) => {
  let last = 0
  const all = list.map(x => { const d = x - last; last = x; return d })
  for (let b = 0; b < bytes; b++) for (const d of all) plain.push(d >> b * 8 & 255)
}
const column = (k, scale) => Array.from({length: count}, (_, i) => {
  const x = Math.round(vertex(i, k) * scale)
  if (Math.abs(x) > 32767) throw new Error(`вершина ${i}: число ${k} не влезает`)
  return x
})
for (const k of [0, 1, 2]) row(column(k, 32767 / REACH), 2)
for (const k of [3, 4, 5]) row(column(k, 127), 1)
for (const k of [6, 7, 8]) row(column(k, 32767 / REACH), 2)
row(Array.from({length: numbers}, (_, i) => file.readUInt16LE(12 + count * 36 + i * 2)), 2)
const packed = zlib.deflateSync(Buffer.from(plain), {level: 9})
const head = Buffer.alloc(8)
head.writeUInt16LE(count, 0)
head.writeUInt16LE(numbers / 3, 2)
head.writeUInt32LE(packed.length, 4)
fs.writeFileSync(path.join(target, 'horn.bin'), Buffer.concat([head, packed]))
console.log(`вершин ${count}, треугольников ${numbers / 3}, байт ${packed.length + 8}`)

/** Вдвое мельче. */
function halved(pixels, side) {
  const half = side / 2
  const out = Buffer.alloc(half * half * 4)
  for (let y = 0; y < half; y++) for (let x = 0; x < half; x++) for (let c = 0; c < 4; c++) {
    const i = (y * 2 * side + x * 2) * 4 + c
    out[(y * half + x) * 4 + c] = pixels[i] + pixels[i + 4] + pixels[i + side * 4] + pixels[i + side * 4 + 4] + 2 >> 2
  }
  return out
}
for (const name of ['color', 'relief']) {
  let pixels = fs.readFileSync(path.join(from, `horn-${name}.rgba`))
  for (let s = side; s > SIDE; s /= 2) pixels = halved(pixels, s)
  const made = pack(pixels, SIDE, ROWS, LEVELS)
  fs.writeFileSync(path.join(target, `horn-${name}.bin`), made)
  console.log(`horn-${name}.bin: ${SIDE}×${SIDE}, байт ${made.length}`)
}
