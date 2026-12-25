// Эталон для GumSceneTest: прогоняет расчёт gum.js без видеокарты и пишет, что ушло бы в буферы и числа шейдеров, в GumGolden.kt.
// node lab/faces/shader/golden-gum.mjs — точки лица берутся из эталона рвоты (Синтел), см. golden.mjs.
import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const tests = path.join(here, '../../../feature/faces/src/commonTest/kotlin/n7/bondcast/faces')
const vomit = fs.readFileSync(path.join(tests, 'VomitGolden.kt'), 'utf8')
const FRAMES = 29
const POINTS = 478
const W = 1920
const H = 1080
const FPS = 24
const COUNT = 120
const DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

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

// как в golden.mjs: остальные точки едут вместе с носом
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
    for (let i = 0; i < f.length; i++) f[i] ??= first[i] - first[3 + i % 3] + f[3 + i % 3]
    frames.push(f)
  }
  return frames
}

const field = name => vomit.match(new RegExp(`const val ${name} = """([^"]*)"""`))[1]
const points = unpack(read(field('POINTS')), field('MOVING').split(' ').map(Number))

// ---------- видеокарта понарошку
const STREAMS = ['skin', null, 'web', null, 'ropes', 'shreds'] // в порядке создания, null — номера вершин
const seen = {buffers: 0, bound: null, streams: {}, uniforms: {}, box: [], light: 0}
const keep = (name, ...x) => { seen.uniforms[name] = x }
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
  createBuffer: () => ({name: STREAMS[seen.buffers++]}),
  bindBuffer: (type, b) => { if (type === 'ARRAY_BUFFER') seen.bound = b },
  bufferSubData: (type, at, data, from, length) => { (seen.streams[seen.bound.name] ??= []).push(data.slice(0, length)) },
  uniform1f: keep,
  uniform2f: keep,
  uniform3f: keep,
  uniform4f: keep,
  uniform3fv: (name, x) => keep(name, ...x),
  uniform4fv: (name, x) => keep(name, ...x),
  scissor: (...box) => { seen.box = box },
  blendColor: (r, g, b, a) => { seen.light = a },
}
const gl = new Proxy(calls, {get: (own, name) => own[name] ?? (/^[A-Z]/.test(name) ? name : () => ({}))})
globalThis.fetch = async () => ({json: async () => JSON.parse(fs.readFileSync(path.join(here, 'face.json'), 'utf8'))})

// ---------- запись
const STRIDE = {skin: 11, web: 6, ropes: 9, shreds: 12}
const print = x => String(+x.toPrecision(8))

// средние по столбцам и одна строка целиком
function digest(name) {
  const data = (seen.streams[name] ?? []).flatMap(a => [...a])
  const stride = STRIDE[name]
  const n = data.length / stride
  if (!n) return `${name} 0`
  const mean = new Array(stride).fill(0)
  for (let i = 0; i < data.length; i++) mean[i % stride] += data[i] / n
  const row = Math.floor(n * .37)
  return [name, n, ...mean.map(print), ...data.slice(row * stride, (row + 1) * stride).map(print)].join(' ')
}

const {create} = await import('./gum.js')

async function run({quality, shifts, every}) {
  Object.assign(seen, {buffers: 0, streams: {}})
  const effect = await create(gl, W, H, quality)
  const out = []
  const last = FRAMES - 1
  for (let i = 0; i < COUNT; i++) {
    const s = i % (last * 2) // туда и обратно
    const from = points[s <= last ? s : last * 2 - s]
    const faces = shifts.map(shift => Float32Array.from(from, (v, k) => v / 8 * 1.5 + (k % 3 === 0 ? shift : 0)))
    Object.assign(seen, {streams: {}, uniforms: {}, box: []})
    effect.draw({camera: {}, faces, time: i / FPS, dt: 1 / FPS, target: null})
    if (i % every !== every - 1) continue
    out.push(`frame ${i}`)
    for (const name of Object.keys(STRIDE)) out.push(digest(name))
    // последние — о пузыре последнего лица
    for (const name of ['cheeks', 'fO', 'fA', 'fJ', 'fK', 'ball', 'oval', 'M', 'axisX', 'axisY', 'axisZ', 'shape', 'lag', 'jelly', 'mouth']) {
      if (seen.uniforms[name]) out.push([name, ...seen.uniforms[name].map(print)].join(' '))
    }
    out.push(`light ${print(seen.light)}`, `box ${seen.box.join(' ')}`)
  }
  return out.join('\n')
}

const one = await run({quality: 1, shifts: [0], every: 8})
const two = await run({quality: 0, shifts: [0, 900], every: 9})
const file = path.join(tests, 'GumGolden.kt')
fs.writeFileSync(file, `package n7.bondcast.faces

/** Что посчитал lab/faces/shader/gum.js. Пишет lab/faces/shader/golden-gum.mjs, руками не править. */
internal object GumGolden {
    const val ONE = """${one}"""
    const val TWO_LIGHT = """${two}"""
}
`)
console.log('байт', fs.statSync(file).size)
