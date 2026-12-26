// Пишет дым для rage.js и телефона: node lab/faces/shader/smoke.mjs [--lock <папка-замок>]
// Считает его smoke-bake.js в своём Chrome. Запускать, только если дым поменяли.
// Порядок байтов — в pack-picture.mjs.
import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'
import {open} from './browser.mjs'
import {pack} from './pack-picture.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const target = path.join(here, '../../../feature/faces/src/commonMain/resources/faces')
const out = path.join(here, '../build/smoke')
const args = process.argv.slice(2)
const lock = args.includes('--lock') ? args[args.indexOf('--lock') + 1] : path.join(out, 'lock')
// по полосе за кадр камеры: на телефоне несколько миллисекунд
const BANDS = 8
const LEVELS = 63

// свет меняется плавно, ему хватает клеток помельче; плотность и жар держат край облака
const FILES = [['smoke-light.bin', 0, 64], ['smoke-body.bin', 1, 96]]

const page = `<!doctype html><script type=module>
import {bake, GRID} from './smoke-bake.js'
const post = (p, body) => fetch(p, {method: 'POST', body})
try {
  const cell = +new URLSearchParams(location.search).get('cell')
  for (const [i, pixels] of bake(new OffscreenCanvas(8, 8).getContext('webgl2'), cell).entries()) await post('/pixels?i=' + i, pixels)
  await post('/done', String(cell * GRID))
} catch (e) {
  await post('/log', String(e.stack))
  await post('/done', '')
}
</script>`

fs.mkdirSync(target, {recursive: true})
fs.mkdirSync(out, {recursive: true})
for (const [name, which, cell] of FILES) {
  const pixels = []
  const {done, log} = await open({
    lock, out, query: 'cell=' + cell,
    file: p => p === '/' ? Buffer.from(page) : path.join(here, p),
    post: (url, data) => pixels[url.searchParams.get('i')] = data,
  })
  if (!done) throw new Error(log.join('\n'))
  const packed = pack(pixels[which], +done, +done / BANDS, LEVELS)
  fs.writeFileSync(path.join(target, name), packed)
  console.log(name, `${+done}×${+done}, байт ${packed.length}`)
}
