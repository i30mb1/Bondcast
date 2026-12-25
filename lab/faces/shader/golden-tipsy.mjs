// Эталон для TipsySceneTest: прогоняет расчёт tipsy.js без видеокарты и пишет, что ушло бы в вершины и числа шейдеров, в TipsyGolden.kt.
// node lab/faces/shader/golden-tipsy.mjs
import {digest, fakeGl, H, play, print, W, write} from './golden-tools.mjs'

const {create} = await import('./tipsy.js')
const long = {bA: 4, bB: 4, fm: 2}
const names = ['slot', 'show', 'quad', 'head', 'sway', 'flap', 'other', 'cheek', 'mO', 'mA', 'mJ', 'mK', 'fx', 'fk', 'fN', 'fC', 'fS', 'fW', 'eC', 'eS', 'eD', 'eL', 'eG', 'eP', 'eM']

async function run(count, shifts, every) {
  const {gl, seen} = fakeGl(['mouth', 'bits'], (mode, from, vertices) => vertices === 89 * 2)
  const effect = await create(gl, W, H)
  const out = []
  play(effect, seen, count, shifts, i => {
    if (i % every !== every - 1) return
    out.push(`frame ${i}`, digest('mouth', seen.streams.mouth, 4), digest('bits', seen.streams.bits, 12))
    out.push(['share', ...seen.uniforms.share.map(print)].join(' '), digest('spots', [seen.uniforms.spots], 3))
    for (const all of seen.draws) {
      for (const name of names) out.push([`${name}${all.slot[0]}`, ...all[name].map(print)].join(' '))
      for (const name in long) out.push(digest(`${name}${all.slot[0]}`, [all[name]], long[name]))
    }
  })
  return out.join('\n')
}

write('tipsy', 'Tipsy', {ONE: await run(127, [0], 7), TWO: await run(127, [0, 900], 13)})
