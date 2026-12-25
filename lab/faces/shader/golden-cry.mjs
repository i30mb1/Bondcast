// Эталон для CrySceneTest: прогоняет расчёт cry.js без видеокарты и пишет, что ушло бы в вершины и числа шейдеров, в CryGolden.kt.
// node lab/faces/shader/golden-cry.mjs
import fs from 'node:fs'
import {digest, fakeGl, H, play, print, W, write} from './golden-tools.mjs'

const triangles = JSON.parse(fs.readFileSync(new URL('./triangles.json', import.meta.url), 'utf8'))
globalThis.fetch = async () => ({json: async () => triangles})
const {create} = await import('./cry.js')

const FACE = ['fO', 'fA', 'fL', 'mT', 'mU', 'hd', 'ro', 'bR', 'bL', 'bA', 'nS', 'gz', 'cry', 'fade', 'eC', 'eS', 'eD', 'eB', 'other', 'gate']

async function run(count, shifts, every) {
  const {gl, seen} = fakeGl(['head', null, 'blobs', 'drops'], mode => mode === 'TRIANGLES')
  const effect = await create(gl, W, H)
  const out = []
  play(effect, seen, count, shifts, i => {
    if (i % every !== every - 1) return
    out.push(`frame ${i}`, digest('blobs', seen.streams.blobs, 10), digest('drops', seen.streams.drops, 8), ['cheeks', ...seen.uniforms.cheeks.map(print)].join(' '))
    // сетка головы у всех лиц одна: наполняется по очереди
    seen.streams.head.forEach((data, k) => out.push(digest(`head${k}`, [data], 7)))
    // числа лица ушли и в складки, и в кадр; у кадра есть gate
    for (const all of seen.draws.filter(d => d.gate)) for (const name of FACE) out.push([`${name}${all.slot[0]}`, ...all[name].map(print)].join(' '))
  })
  return out.join('\n')
}

write('cry', 'Cry', {ONE: await run(130, [0], 9), TWO: await run(130, [0, 900], 17)})
