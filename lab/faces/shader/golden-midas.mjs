// Эталон для MidasSceneTest: прогоняет расчёт midas.js без видеокарты и пишет, что ушло бы в буферы, в MidasGolden.kt.
// node lab/faces/shader/golden-midas.mjs — точки лица берёт из VomitGolden.kt, как они записаны — в golden.mjs.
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

function unpack() {
  const moving = vomit.match(/MOVING = """([^"]*)"""/)[1].split(' ').map(Number)
  const values = read(vomit.match(/POINTS = """([^"]*)"""/)[1])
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

// ---------- видеокарта понарошку: запоминает буферы, числа шейдеров и вырез
const BUFFERS = [null, 'surface', 'threads'] // в порядке создания
const STRIDE = {surface: 7, threads: 12}
const seen = {buffers: 0, bound: null, streams: {}, uniforms: {}, cut: [], flow: null}
const number = (name, ...x) => { seen.uniforms[name] = x }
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
  createBuffer: () => ({name: BUFFERS[seen.buffers++]}),
  bindBuffer: (type, b) => { if (type === 'ARRAY_BUFFER') seen.bound = b },
  bufferSubData: (type, at, data, from, length) => { (seen.streams[seen.bound.name] ??= []).push(data.slice(0, length)) },
  uniform1f: number,
  uniform2f: number,
  uniform3f: number,
  uniform4f: number,
  uniform2fv: (name, x) => number(name, ...x),
  uniform4fv: (name, x) => number(name, ...x),
  scissor: (...cut) => { seen.cut = cut },
  texSubImage2D: (type, level, x, y, width, height, format, kind, data) => { if (width === 96) seen.flow = data },
}
const gl = new Proxy(calls, {get: (own, name) => own[name] ?? (/^[A-Z]/.test(name) ? name : () => ({}))})
globalThis.fetch = async name => ({json: async () => JSON.parse(fs.readFileSync(path.join(here, path.basename(name)), 'utf8'))})

// ---------- запись
const print = x => String(+x.toPrecision(8))

// средние по столбцам и одна строка целиком
function digest(name, data) {
  const stride = STRIDE[name]
  const n = data.length / stride
  if (!n) return `${name} 0`
  const mean = new Array(stride).fill(0)
  for (let i = 0; i < data.length; i++) mean[i % stride] += data[i] / n
  const row = Math.floor(n * .37)
  return [name, n, ...mean.map(print), ...[...data.slice(row * stride, (row + 1) * stride)].map(print)].join(' ')
}

const {create} = await import('./midas.js')
const points = unpack()

async function run({quality, shifts, every}) {
  Object.assign(seen, {buffers: 0})
  const effect = await create(gl, W, H, quality)
  const counts = []
  const details = []
  const last = FRAMES - 1
  for (let i = 0; i < COUNT; i++) {
    const s = i % (last * 2) // туда и обратно
    const from = points[s <= last ? s : last * 2 - s]
    const faces = shifts.map(shift => Float32Array.from(from, (v, k) => v / 8 * 1.5 + (k % 3 === 0 ? shift : 0)))
    Object.assign(seen, {streams: {}, uniforms: {}})
    effect.draw({camera: {}, faces, time: i / FPS, dt: 1 / FPS})
    const threads = seen.streams.threads?.[0] ?? []
    counts.push(threads.length / STRIDE.threads)
    if (i % every !== every - 1) continue
    details.push(`frame ${i}`)
    // сначала поверхности для плиток, потом они же для экрана
    details.push(digest('surface', Float32Array.from(seen.streams.surface.slice(0, shifts.length).flatMap(a => [...a]))))
    details.push(digest('threads', threads))
    for (const name of ['pour', 'lids', 'drift', 'fO', 'cheeks', 'brow', 'eyes', 'gaze', 'box', 'shutter']) {
      details.push([name, ...seen.uniforms[name].map(print)].join(' '))
    }
    details.push(['cut', ...seen.cut].join(' '))
  }
  return {counts: counts.join(' '), details: details.join('\n')}
}

const one = await run({quality: 1, shifts: [0], every: 8})
const flow = []
for (let o = 0; o < 96 * 96; o += 131) flow.push([o, ...seen.flow.slice(o * 4, o * 4 + 4)].map(print).join(' '))
const two = await run({quality: 0, shifts: [0, 900], every: 24})

const field = (name, text) => `    const val ${name} = """${text}"""\n`
fs.writeFileSync(path.join(tests, 'MidasGolden.kt'), `package n7.bondcast.faces

/** Что посчитал lab/faces/shader/midas.js. Пишет lab/faces/shader/golden-midas.mjs, руками не править. */
internal object MidasGolden {
${field('FLOW', flow.join('\n'))}${field('ONE_COUNTS', one.counts)}${field('ONE', one.details)}${field('TWO_COUNTS', two.counts)}${field('TWO', two.details)}}
`)
console.log('нитей больше всего', Math.max(...one.counts.split(' ')))
