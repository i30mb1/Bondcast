// Эталон для RageSceneTest: прогоняет расчёт rage.js без видеокарты и пишет, что ушло бы в вершины и числа шейдеров, в RageGolden.kt.
// node lab/faces/shader/golden-rage.mjs
import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'
import {digest, fakeGl, H, play, print, W, write} from './golden-tools.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const ready = path.join(here, '../../../feature/faces/src/commonMain/resources/faces')
globalThis.fetch = async address => new Response(fs.readFileSync(address.startsWith('/smoke/') ? path.join(ready, address.slice(7)) : path.join(here, 'triangles.json')))
const {create} = await import('./rage.js')

// программу узнаём по числу, которого нет у других
const PASSES = {horn: 'form', face: 'eyeH', teeth: 'jaw', smoke: 'blush', picture: 'sootK'}
const NUMBERS = {
  face: ['middle', 'shown', 'vein', 'brow', 'other', 'fO', 'fA', 'fL', 'mA', 'mB', 'fC', 'fN', 'fE', 'eyeW', 'eyeH', 'drop', 'fH', 'fB', 'fV', 'mood', 'stir', 'rootAt', 'rootK'],
  horn: ['ax', 'S', 'slot', 'fire', 'heat', 'life', 'root', 'form'],
  teeth: ['slot', 'turn', 'cell', 'jaw'],
  smoke: ['slot', 'S', 'fire', 'blush'],
  picture: ['fO', 'fA', 'mouth', 'look', 'fire', 'wave', 'teeth', 'shake', 'flush', 'sootK', 'whole', 'hornK'],
}

async function run(count, shifts, every, parts) {
  let pass = null
  const {gl, seen} = fakeGl([null, null, 'puffs0', 'puffs1', 'puffs2', 'puffs3', 'bits', 'rings'], (mode, a, b, n) => {
    if (pass) drawn.push({pass, n, ...Object.fromEntries(NUMBERS[pass].map(name => [name, seen.uniforms[name]]))})
    return false
  })
  let drawn = []
  gl.useProgram = p => { pass = Object.keys(PASSES).find(k => p.names.includes(PASSES[k])) ?? null }
  const effect = await create(gl, W, H, 1, parts)
  const out = []
  play(effect, seen, count, shifts, i => {
    if (i % every === every - 1) {
      out.push(`frame ${i}`, ['share', ...seen.uniforms.share.map(print)].join(' '), digest('bits', seen.streams.bits, 8), digest('rings', seen.streams.rings, 12))
      shifts.forEach((_, slot) => out.push(digest(`puffs:${slot}`, seen.streams[`puffs${slot}`], 16)))
      const next = {}
      for (const draw of drawn) {
        const k = next[draw.pass] = (next[draw.pass] ?? -1) + 1
        if (draw.pass === 'smoke') out.push(`visible:${k} ${draw.n}`)
        for (const name of NUMBERS[draw.pass]) out.push([`${draw.pass}.${name}:${k}`, ...draw[name].map(print)].join(' '))
      }
    }
    drawn = []
  })
  return out.join('\n')
}

write('rage', 'Rage', {
  ONE: await run(130, [0], 7),
  TWO: await run(130, [0, 900], 13),
  HORNS: await run(130, [0, 900], 13, ['steam', 'fire', 'horns']),
  BARE: await run(130, [0], 26, []),
})
