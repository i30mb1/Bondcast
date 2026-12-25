// Общее для эталонов новых видов: точки лица Синтел и видеокарта понарошку, которая вместо рисования запоминает числа.
import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const tests = path.join(here, '../../../feature/faces/src/commonTest/kotlin/n7/bondcast/faces')
const FRAMES = 29
const POINTS = 478
const FPS = 24
const DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

export const W = 1920
export const H = 1080
export const print = x => String(+x.toPrecision(8))

// точки берутся из эталона рвоты, как записаны — см. golden.mjs
function read(text) {
  const out = []
  let z = 0
  let shift = 0
  for (const c of text) {
    const d = DIGITS.indexOf(c)
    if (d < 0) continue
    z |= (d & 31) << shift
    shift += 5
    if (d & 32) continue
    out.push(z & 1 ? -(z >> 1) : z >> 1)
    z = shift = 0
  }
  return out
}

function unpack(values, moving) {
  let at = 0
  const first = new Array(POINTS * 3)
  for (let i = 0; i < first.length; i++) first[i] = values[at++] + (i > 2 ? first[i - 3] : 0)
  const frames = [first]
  for (let k = 1; k < FRAMES; k++) {
    const f = new Array(POINTS * 3)
    for (const p of moving) for (let c = p * 3; c < p * 3 + 3; c++) {
      f[c] = values[at++] + (k > 1 ? 2 * frames[k - 1][c] - frames[k - 2][c] : first[c])
    }
    // остальные точки едут вместе с носом
    for (let i = 0; i < f.length; i++) f[i] ??= first[i] - first[3 + i % 3] + f[3 + i % 3]
    frames.push(f)
  }
  return frames
}

const vomit = fs.readFileSync(path.join(tests, 'VomitGolden.kt'), 'utf8')
const field = name => vomit.match(new RegExp(`const val ${name} = """([^"]*)"""`))[1]
const points = unpack(read(field('POINTS')), field('MOVING').split(' ').map(Number))

/**
 * Видеокарта понарошку. streams — имена буферов вершин по порядку создания, null — номера вершин.
 * seen: uniforms — числа по имени, streams — данные буферов; на каждое рисование с лицом (onDraw вернёт true) в seen.draws уходят все числа.
 */
export function fakeGl(streams = [], onDraw = () => false) {
  const seen = {buffers: 0, bound: null, streams: {}, uniforms: {}, draws: []}
  const keep = (name, ...x) => { seen.uniforms[name] = x }
  const draw = (...x) => { if (onDraw(...x)) seen.draws.push({...seen.uniforms}) }
  const calls = {
    getExtension: () => true,
    getShaderParameter: () => true,
    createProgram: () => ({text: ''}),
    createShader: () => ({}),
    shaderSource: (s, text) => { s.text = text },
    attachShader: (p, s) => { p.text += s.text },
    getProgramParameter: (p, what) => {
      if (what !== 'ACTIVE_UNIFORMS') return true
      p.names = [...p.text.matchAll(/uniform \w+ ([^;]+);/g)].flatMap(m => m[1].split(',').map(n => n.trim().replace(/\[\d+\]/, '')))
      return p.names.length
    },
    getActiveUniform: (p, i) => ({name: p.names[i]}),
    getUniformLocation: (p, name) => name,
    checkFramebufferStatus: () => 'FRAMEBUFFER_COMPLETE',
    createBuffer: () => ({name: streams[seen.buffers++]}),
    bindBuffer: (type, b) => { if (type === 'ARRAY_BUFFER') seen.bound = b },
    bufferSubData: (type, at, data, from, length) => { (seen.streams[seen.bound.name] ??= []).push(data.slice(from, from + length)) },
    uniform1i: keep, uniform1f: keep, uniform2f: keep, uniform3f: keep, uniform4f: keep,
    drawArrays: draw, drawArraysInstanced: draw, drawElements: draw,
  }
  for (const name of ['uniform1fv', 'uniform2fv', 'uniform3fv', 'uniform4fv']) calls[name] = (at, x) => keep(at, ...x)
  const gl = new Proxy(calls, {get: (own, name) => own[name] ?? (/^[A-Z]/.test(name) ? name : () => ({}))})
  return {gl, seen}
}

/** Прогоняет показ; see(кадр) — после каждого. shifts — на сколько точек сдвинуто каждое лицо. */
export function play(effect, seen, count, shifts, see) {
  const last = FRAMES - 1
  for (let i = 0; i < count; i++) {
    const s = i % (last * 2) // туда и обратно
    const from = points[s <= last ? s : last * 2 - s]
    const faces = shifts.map(shift => Float32Array.from(from, (v, k) => v / 8 * 1.5 + (k % 3 === 0 ? shift : 0)))
    Object.assign(seen, {streams: {}, uniforms: {}, draws: []})
    effect.draw({camera: {}, faces, time: i / FPS, dt: 1 / FPS, target: null})
    see(i)
  }
}

/** Средние по столбцам и одна строка целиком: то же считает `digest` в тестах. */
export function digest(name, arrays = [], stride) {
  const data = arrays.flatMap(a => [...a])
  const n = data.length / stride
  if (!n) return `${name} 0`
  const mean = new Array(stride).fill(0)
  for (let i = 0; i < data.length; i++) mean[i % stride] += data[i] / n
  const row = Math.floor(n * .37)
  return [name, n, ...mean.map(print), ...data.slice(row * stride, (row + 1) * stride).map(print)].join(' ')
}

/** @param runs имя → текст. */
export function write(look, name, runs) {
  const file = path.join(tests, `${name}Golden.kt`)
  const texts = Object.entries(runs).map(([key, text]) => `    const val ${key} = """${text}"""\n`).join('')
  fs.writeFileSync(file, `package n7.bondcast.faces

/** Что посчитал lab/faces/shader/${look}.js. Пишет lab/faces/shader/golden-${look}.mjs, руками не править. */
internal object ${name}Golden {
${texts}}
`)
  console.log('байт', fs.statSync(file).size)
}
