// Эталон для HoleSceneTest: прогоняет расчёт hole.js без видеокарты и пишет, что ушло бы в буферы и шейдеры, в HoleGolden.kt.
// node lab/faces/shader/golden-hole.mjs — лицо берёт из эталона рвоты: VomitGolden.kt пишет golden.mjs.
import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const tests = path.join(here, '../../../feature/faces/src/commonTest/kotlin/n7/bondcast/faces')
const vomit = fs.readFileSync(path.join(tests, 'VomitGolden.kt'), 'utf8')
const FRAMES = 29
const POINTS = 478
const FPS = 24
const COUNT = 120
const DIGITS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

// ---------- точки лица; как они записаны — в golden.mjs
const moving = vomit.match(/MOVING = """([^"]*)"""/)[1].split(' ').map(Number)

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

const points = unpack(vomit.match(/POINTS = """([^"]*)"""/)[1])

// ---------- видеокарта понарошку: запоминает буферы и числа шейдеров
const BUFFERS = ['triangles', 'head', 'mouth', 'sparks'] // в порядке создания
const seen = {buffers: 0, bound: null, streams: {}, uniforms: {}, rays: null}
const save = (name, ...x) => { seen.uniforms[name] = x }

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
  uniform1f: save,
  uniform2f: save,
  uniform3f: save,
  uniform4f: save,
  uniform4fv: (name, x) => save(name, ...x),
  texImage2D: (...a) => { if (a[2] === 'R16F') seen.rays = a.at(-1) },
}
const gl = new Proxy(calls, {get: (own, name) => own[name] ?? (/^[A-Z]/.test(name) ? name : () => ({}))})
globalThis.fetch = async () => ({json: async () => JSON.parse(fs.readFileSync(path.join(here, 'triangles.json'), 'utf8'))})

// ---------- запись
const STRIDE = {head: 7, mouth: 4, sparks: 8}
const NUMBERS = ['mO', 'mA', 'mJ', 'mK', 'bl', 'puff', 'eye', 'hC', 'hS', 'tA', 'tB', 'wave', 'lip', 'ball', 'O2', 'look', 'lamp', 'dark', 'pose', 'fire']
const print = x => String(+x.toPrecision(8))

// средние по столбцам и одна строка целиком
function digest(name) {
  const stride = STRIDE[name]
  const data = Float32Array.from((seen.streams[name] ?? []).flatMap(a => [...a]))
  const n = data.length / stride
  if (!n) return `${name} 0`
  const mean = new Array(stride).fill(0)
  for (let i = 0; i < data.length; i++) mean[i % stride] += data[i] / n
  const row = Math.floor(n * .37)
  return [name, n, ...mean.map(print), ...[...data.slice(row * stride, (row + 1) * stride)].map(print)].join(' ')
}

const {create} = await import('./hole.js')

async function run({W, H, quality, shifts}) {
  Object.assign(seen, {buffers: 0, uniforms: {}})
  const effect = await create(gl, W, H, quality)
  const counts = []
  const details = []
  const last = FRAMES - 1
  for (let i = 0; i < COUNT; i++) {
    const s = i % (last * 2) // туда и обратно
    const from = points[s <= last ? s : last * 2 - s]
    const faces = shifts.map(shift => Float32Array.from(from, (v, k) => v / 8 * 1.5 + (k % 3 === 0 ? shift : 0)))
    // поза и пламя живут, пока дыра снаружи: в кадре их нет — в записи тоже
    Object.assign(seen, {streams: {}, uniforms: {}})
    effect.draw({camera: {}, faces, time: i / FPS, dt: 1 / FPS, target: null})
    counts.push(['mouth', 'sparks'].map(n => (seen.streams[n]?.[0].length ?? 0) / STRIDE[n]).join(' '))
    if (i % 6 !== 5) continue
    details.push(`frame ${i}`)
    for (const name of Object.keys(STRIDE)) details.push(digest(name))
    for (const name of NUMBERS) if (seen.uniforms[name]) details.push([name, ...seen.uniforms[name].map(print)].join(' '))
  }
  return {counts: counts.join('\n'), details: details.join('\n')}
}

const wide = await run({W: 1920, H: 1080, quality: 1, shifts: [0]})
const rays = [0, 191, 24000, 24100, 25000, 26000, 30000, 40000, 49151].map(i => `${i} ${print(seen.rays[i])}`).join('\n')
const upright = await run({W: 1080, H: 1920, quality: 0, shifts: [-500, 300]})

const file = path.join(tests, 'HoleGolden.kt')
const field = (name, text) => `    const val ${name} = """${text}"""\n`
fs.writeFileSync(file, `package n7.bondcast.faces

/** Что посчитал lab/faces/shader/hole.js. Пишет lab/faces/shader/golden-hole.mjs, руками не править. */
internal object HoleGolden {
${field('RAYS', rays)}${field('WIDE_COUNTS', wide.counts)}${field('WIDE', wide.details)}${field('UPRIGHT_COUNTS', upright.counts)}${field('UPRIGHT', upright.details)}}
`)
console.log('искр до', Math.max(...wide.counts.split('\n').map(l => +l.split(' ')[1])), 'байт', fs.statSync(file).size)
