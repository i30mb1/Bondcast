// Эталон для VomitSceneTest: прогоняет расчёт vomit.js без видеокарты и пишет, что ушло бы в буферы, в VomitGolden.kt.
// node lab/faces/shader/golden.mjs [точки лица.json] — без файла точки берутся из уже записанного эталона (только Синтел).
import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const file = path.join(here, '../../../feature/faces/src/commonTest/kotlin/n7/bondcast/faces/VomitGolden.kt')
const source = fs.readFileSync(path.join(here, 'vomit.js'), 'utf8')
const FRAMES = 29
const POINTS = 478
const W = 1920
const H = 1080
const FPS = 24
const COUNT = 120
const DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

// ---------- точки лица: восьмые доли пикселя ролика 1280 x 720, целиком первый кадр, дальше — только те, что нужны расчёту
const list = name => JSON.parse(source.match(new RegExp(`const ${name} = (\\[[^\\]]*\\])`))[1])
const moving = [...new Set([1, 10, 13, 14, 152, 234, 454, ...['INNER', 'OVAL', 'LOWER_IN', 'LOWER_OUT', 'CHIN', 'CHEEKS'].flatMap(list)])].sort((a, b) => a - b)

// число по пять бит, как в картах исходников: младший бит первой цифры — знак
function write(values) {
  let out = ''
  for (const v of values) {
    let z = v < 0 ? -v * 2 + 1 : v * 2
    do {
      out += DIGITS[(z & 31) | (z > 31 ? 32 : 0)]
      z >>= 5
    } while (z)
  }
  return out
}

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

function pack(name) {
  const raw = JSON.parse(fs.readFileSync(name, 'utf8')).faces.slice(0, FRAMES).map(f => f[0].map(v => Math.round(v * 8)))
  const out = []
  for (let i = 0; i < POINTS * 3; i++) out.push(raw[0][i] - (i > 2 ? raw[0][i - 3] : 0))
  for (let k = 1; k < FRAMES; k++) for (const p of moving) for (let c = p * 3; c < p * 3 + 3; c++) {
    out.push(raw[k][c] - (k > 1 ? 2 * raw[k - 1][c] - raw[k - 2][c] : raw[0][c]))
  }
  return write(out)
}

// остальные точки едут вместе с носом
function unpack(text) {
  const values = read(text)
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

const packed = process.argv[2] ? pack(process.argv[2]) : fs.readFileSync(file, 'utf8').match(/POINTS = """([^"]*)"""/)[1]
const points = unpack(packed)

// ---------- видеокарта понарошку: запоминает буферы, числа шейдеров и вырезы
const STREAMS = [null, 'segs', 'dabs', 'drops', 'mask', 'tone', 'skin'] // в порядке создания
const seen = {buffers: 0, bound: null, streams: {}, uniforms: {}, boxes: [], light: 0, noise: null}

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
  uniform1f: (name, x) => { seen.uniforms[name] = [x] },
  uniform4fv: (name, x) => { seen.uniforms[name] = [...x] },
  scissor: (...box) => { seen.boxes.push(box) },
  blendColor: (r, g, b, a) => { seen.light = a },
  texImage2D: (...a) => { seen.noise = a.at(-1) },
}
const gl = new Proxy(calls, {get: (own, name) => own[name] ?? (/^[A-Z]/.test(name) ? name : () => ({}))})
globalThis.fetch = async () => ({json: async () => JSON.parse(fs.readFileSync(path.join(here, 'triangles.json'), 'utf8'))})

// ---------- запись
const STRIDE = {segs: 16, drops: 12, dabs: 8, mask: 6, tone: 6, skin: 5}
const print = x => String(+x.toPrecision(8))

// средние по столбцам и одна строка целиком
function digest(name) {
  const all = seen.streams[name] ?? []
  const stride = STRIDE[name]
  const data = all.length === 1 ? all[0] : Float32Array.from(all.flatMap(a => [...a]))
  const n = data.length / stride
  if (!n) return `${name} 0`
  const mean = new Array(stride).fill(0)
  for (let i = 0; i < data.length; i++) mean[i % stride] += data[i] / n
  const row = Math.floor(n * .37)
  return [name, n, ...mean.map(print), ...[...data.slice(row * stride, (row + 1) * stride)].map(print)].join(' ')
}

const {create} = await import('./vomit.js')

async function run({palette, quality, shifts, every}) {
  Object.assign(seen, {buffers: 0, streams: {}})
  const effect = await create(gl, W, H, palette, quality)
  const counts = []
  const details = []
  const last = FRAMES - 1
  for (let i = 0; i < COUNT; i++) {
    const s = i % (last * 2) // туда и обратно
    const from = points[s <= last ? s : last * 2 - s]
    const faces = shifts.map(shift => Float32Array.from(from, (v, k) => v / 8 * 1.5 + (k % 3 === 0 ? shift : 0)))
    Object.assign(seen, {streams: {}, uniforms: {}, boxes: []})
    effect.draw({camera: {}, faces, time: i / FPS, dt: 1 / FPS, target: null})
    counts.push(['segs', 'drops', 'dabs', 'mask'].map(n => (seen.streams[n]?.[0].length ?? 0) / STRIDE[n]).join(' '))
    if (i % every !== every - 1) continue
    details.push(`frame ${i}`)
    for (const name of Object.keys(STRIDE)) details.push(digest(name))
    for (const name of ['cheeks', 'grav', 'fO', 'fA', 'fJ', 'fK', 'S0']) details.push([name, ...seen.uniforms[name].map(print)].join(' '))
    details.push(['light', print(seen.light)].join(' '))
    details.push(['boxes', ...seen.boxes.flat()].join(' '))
  }
  return {counts: counts.join('\n'), details: details.join('\n')}
}

const natural = await run({palette: 'natural', quality: 1, shifts: [0], every: 8})
const noise = seen.noise
const rainbow = await run({palette: 'rainbow', quality: 0, shifts: [0, 900], every: 24})
const noiseAt = [0, 1, 2, 3, 40001, 90002, 150003, 200000, 262143].map(i => `${i} ${print(noise[i])}`).join('\n')

const wrap = text => text.replace(/\s/g, '').match(/.{1,150}/g).join('\n')
const field = (name, text) => `    const val ${name} = """${text}"""\n`
fs.writeFileSync(file, `package n7.bondcast.faces

/** Что посчитал lab/faces/shader/vomit.js. Пишет lab/faces/shader/golden.mjs, руками не править. */
internal object VomitGolden {
${field('MOVING', moving.join(' '))}${field('POINTS', wrap(packed))}${field('NOISE', noiseAt)}${field('NATURAL_COUNTS', natural.counts)}${field('NATURAL', natural.details)}${field('RAINBOW_COUNTS', rainbow.counts)}${field('RAINBOW', rainbow.details)}}
`)
console.log('максимум частей', Math.max(...natural.counts.split('\n').map(l => +l.split(' ')[0])), 'байт', fs.statSync(file).size)
