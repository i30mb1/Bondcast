// Пишет челюсти для rage.js и телефона: node lab/faces/shader/jaws.mjs. Считает их jaws-bake.js. Запускать, только если зубы поменяли.
//
// Файл — для RageJaws.kt и ready-jaws.js, числа младшим байтом вперёд. Челюсти подряд: две подробные, две грубые, в паре нижняя первой; у каждой: вершин и треугольников
// (по 2 байта), длина сжатого (4 байта), сжатое deflate. В нём — у вершин место (3 × 2 байта), нормаль (3), впадины, зуб, высота и глубина
// во рту (4); номера вершин (по 2 байта). Каждое число — разница с прошлым таким же; младшие байты лежат отдельно от старших.
import fs from 'node:fs'
import path from 'node:path'
import zlib from 'node:zlib'
import {fileURLToPath} from 'node:url'
import {bake, FINE, ROUGH} from './jaws-bake.js'

const here = path.dirname(fileURLToPath(import.meta.url))
const target = path.join(here, '../../../feature/faces/src/commonMain/resources/faces/jaws.bin')
const REACH = .6

const jaws = [...bake(FINE), ...bake(ROUGH)]
const file = jaws.flatMap(({vertices, triangles}) => {
  const plain = []
  /** Ряд чисел разницами: bytes — сколько байт на число. */
  const row = (numbers, bytes) => {
    let last = 0
    const all = numbers.map(x => { const d = x - last; last = x; return d })
    for (let b = 0; b < bytes; b++) for (const d of all) plain.push(d >> b * 8 & 255)
  }
  const column = (k, scale) => { const out = []; for (let i = k; i < vertices.length; i += 10) out.push(Math.round(vertices[i] * scale)); return out }
  for (let k = 0; k < 3; k++) row(column(k, 32767 / REACH), 2)
  for (let k = 3; k < 6; k++) row(column(k, 127), 1)
  for (const [k, scale] of [[6, 255], [7, 1], [8, 255], [9, 255]]) row(column(k, scale), 1)
  row(triangles, 2)
  const packed = zlib.deflateSync(Buffer.from(plain), {level: 9})
  const head = Buffer.alloc(8)
  head.writeUInt16LE(vertices.length / 10, 0)
  head.writeUInt16LE(triangles.length / 3, 2)
  head.writeUInt32LE(packed.length, 4)
  return [head, packed]
})
fs.writeFileSync(target, Buffer.concat(file))
console.log(jaws.map(j => `вершин ${j.vertices.length / 10}, треугольников ${j.triangles.length / 3}`).join('; '), 'байт', fs.statSync(target).size)
