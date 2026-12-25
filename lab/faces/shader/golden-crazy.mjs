// Эталон для CrazySceneTest: прогоняет расчёт crazy.js без видеокарты и пишет, что ушло бы в вершины и числа шейдеров, в CrazyGolden.kt.
// node lab/faces/shader/golden-crazy.mjs
import {digest, fakeGl, H, play, print, W, write} from './golden-tools.mjs'

const {create} = await import('./crazy.js')

async function run(count, shifts, every) {
  const {gl, seen} = fakeGl(['mouth'], mode => mode === 'TRIANGLE_STRIP')
  const effect = await create(gl, W, H)
  const out = []
  play(effect, seen, count, shifts, i => {
    if (i % every !== every - 1) return
    out.push(`frame ${i}`, digest('mouth', seen.streams.mouth, 4), ['share', ...seen.uniforms.share.map(print)].join(' '))
    for (const all of seen.draws) for (const name of ['slot', 'show', 'head', 'other', 'cheek', 'mO', 'mA', 'mJ', 'mK', 'eC', 'eS', 'eD', 'eL', 'eG', 'eP', 'eM']) {
      out.push([`${name}${all.slot[0]}`, ...all[name].map(print)].join(' '))
    }
  })
  return out.join('\n')
}

write('crazy', 'Crazy', {ONE: await run(130, [0], 7), TWO: await run(130, [0, 900], 13)})
