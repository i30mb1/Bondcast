// Сверяет перенос эффекта с образцом: проигрывает запись вызовов общего кода (RecordArt.kt) рядом с <эффект>.js и считает разницу кадров.
// node lab/faces/shader/replay.mjs <эффект>:<ролик>:<land|port>[:light][:часть…] --clips <папка с gl/data и media/frames> [--video] [--at 0.5,1,2]
// --was <коммит> — вместо общего кода прежний образец: поправили сам образец, а вид измениться не должен.
// Перед этим записать: ./gradlew :feature:faces:testAndroidHostTest --tests "*RecordArt*" -Pfaces.record=<то же> -Pfaces.clips=<та же папка>
import fs from 'node:fs'
import path from 'node:path'
import {spawnSync} from 'node:child_process'
import {fileURLToPath} from 'node:url'
import {open} from './browser.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const root = path.join(here, '../../..')
const args = process.argv.slice(2)
const option = name => args.includes(name) ? args[args.indexOf(name) + 1] : null
const job = args[0]
const clips = option('--clips')
if (!job || job.startsWith('--') || !clips) {
  console.log('node replay.mjs hole:calm:land --clips <папка>')
  process.exit(2)
}
const name = job.replaceAll(':', '-')
const record = path.join(root, 'feature/faces/build/record', name)
if (!fs.existsSync(path.join(record, 'calls.jsonl'))) {
  console.log(`нет записи ${record}, сначала RecordArt`)
  process.exit(2)
}
const out = path.join(root, 'lab/faces/build/replay')
const shots = path.join(out, name)
fs.rmSync(shots, {recursive: true, force: true})
fs.mkdirSync(shots, {recursive: true})

// ---------- тексты шейдеров: компилятор строже, чем драйвер настольной карты
const sdk = path.join(process.env.LOCALAPPDATA ?? '', 'Android/Sdk')
function check() {
  const programs = fs.readFileSync(path.join(record, 'calls.jsonl'), 'utf8').split('\n').filter(l => l.startsWith('["program"')).map(l => JSON.parse(l))
  const folder = path.join(shots, 'glsl')
  fs.mkdirSync(folder, {recursive: true})
  for (const [, , program, header, vertex, fragment] of programs) {
    fs.writeFileSync(path.join(folder, program + '.vert'), header + vertex)
    fs.writeFileSync(path.join(folder, program + '.frag'), header + fragment)
  }
  const ndk = path.join(sdk, 'ndk')
  const glslc = (fs.existsSync(ndk) ? fs.readdirSync(ndk).sort().reverse() : [])
    .map(v => path.join(ndk, v, 'shader-tools/windows-x86_64/glslc.exe')).find(f => fs.existsSync(f))
  const validator = path.join(sdk, 'emulator/lib64/vulkan/glslangValidator.exe')
  let bad = 0
  const run = (tool, params, what) => {
    const r = spawnSync(tool, params, {encoding: 'utf8'})
    if (r.status === 0) return
    bad++
    console.log(`${what} не собрался:\n${r.stdout ?? ''}${r.stderr ?? ''}`)
  }
  for (const [, , program] of programs) {
    // SPIR-V он делает только с 3.10, а 3.00 — его часть
    if (glslc) for (const stage of ['vert', 'frag']) {
      run(glslc, ['-std=310es', '--target-env=opengl', '-fauto-bind-uniforms', '-fauto-map-locations', '-w', '-o', path.join(folder, 'out.spv'),
        path.join(folder, `${program}.${stage}`)], `${program}.${stage}`)
    }
    // а этот понимает ровно 3.00 и сверяет вершинный с фрагментным
    if (fs.existsSync(validator)) run(validator, ['-l', path.join(folder, program + '.vert'), path.join(folder, program + '.frag')], program)
  }
  const tools = [glslc && 'glslc 310es', fs.existsSync(validator) && 'glslangValidator 300es'].filter(Boolean).join(' и ')
  console.log(`шейдеры: программ ${programs.length}, плохих ${bad}, проверял ${tools || 'никто — нет NDK'}`)
  return bad === 0
}
const isClean = check()

// ---------- рисуем в своём Chrome
const was = option('--was')
/** Образец, каким он был в коммите. */
const old = p => spawnSync('git', ['show', `${was}:lab/faces/shader/${p}`], {cwd: here, maxBuffer: 1 << 26}).stdout
function file(p) {
  if (p === '/') return path.join(here, 'replay.html')
  if (p.startsWith('/record/')) return path.join(record, p.slice(8))
  if (p.startsWith('/frames/')) return path.join(clips, 'media', p)
  if (p === '/data/triangles.json') return path.join(here, 'triangles.json')
  if (p.startsWith('/data/')) return path.join(clips, 'gl', p)
  if (p.startsWith('/effect/')) return path.join(here, p.slice(8))
  if (p.startsWith('/smoke/')) return path.join(root, 'feature/faces/src/commonMain/resources/faces', p.slice(7))
  if (p.startsWith('/was/')) return old(p.slice(5))
  return path.join(here, p)
}
const isVideo = args.includes('--video')
const at = option('--at') ?? '0.3,0.8,1.4,2.2,3.2,4.4'
const {done, log} = await open({
  lock: path.join(clips, 'gl/render.lock'), out, query: `at=${isVideo ? 'all' : at}${was ? '&was' : ''}`, file,
  post: (url, data) => fs.writeFileSync(path.join(shots, url.searchParams.get('i').padStart(4, '0') + '.jpg'), data),
})
const result = done && JSON.parse(done)

// ---------- итог
if (log.length) console.log(log.slice(0, 30).join('\n'))
if (!result) process.exit(1)
const average = result.reduce((s, r) => s + r.mean, 0) / result.length
const worst = result.reduce((a, b) => b.mean > a.mean ? b : a)
fs.writeFileSync(path.join(shots, 'difference.csv'), 'frame,seconds,mean,seen\n' + result.map(r => `${r.i},${r.t.toFixed(3)},${r.mean.toFixed(4)},${r.seen.toFixed(5)}`).join('\n'))
console.log(`${name}: кадров ${result.length}, разница из 255 в среднем ${average.toFixed(3)}, худший кадр ${worst.i} (${worst.t.toFixed(2)} с) — ${worst.mean.toFixed(3)}, заметно другой там ${(worst.seen * 100).toFixed(2)} % картинки`)
const pictures = fs.readdirSync(shots).filter(f => /^\d+\.jpg$/.test(f)).length
function ffmpeg(...params) {
  const r = spawnSync('C:/Program Files/FFmpeg/ffmpeg.exe', ['-v', 'error', '-y', '-framerate', '24', '-i', path.join(shots, '%04d.jpg'), ...params], {encoding: 'utf8'})
  if (r.status) console.log(r.stderr)
}
const target = path.join(out, name + (isVideo ? '.mp4' : '.jpg'))
if (isVideo) ffmpeg('-vf', 'scale=in_range=pc:out_range=tv:out_color_matrix=bt709,format=yuv420p', '-c:v', 'libx264', '-crf', '18', '-movflags', '+faststart', target)
else ffmpeg('-vf', `tile=1x${pictures}`, '-frames:v', '1', '-q:v', '3', target)
console.log(`слева образец, посередине ${was ? 'прежний' : 'общий код'}, справа разница ×8: ${target}`)
process.exit(isClean && !log.length ? 0 : 1)
