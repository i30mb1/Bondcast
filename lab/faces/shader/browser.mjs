// Свой Chrome без окна и свой сервер для него: этим пользуются replay.mjs и smoke.mjs.
import fs from 'node:fs'
import http from 'node:http'
import path from 'node:path'
import {spawn, spawnSync} from 'node:child_process'

const types = {'.js': 'text/javascript', '.mjs': 'text/javascript', '.json': 'application/json', '.html': 'text/html', '.jpg': 'image/jpeg'}

/** Видеокарта одна на все прогоны, поэтому очередь. @return освободить. */
async function wait(lock) {
  for (;;) {
    try {
      fs.mkdirSync(lock)
      break
    } catch {
      const born = fs.statSync(lock, {throwIfNoEntry: false})?.mtimeMs ?? Date.now()
      if (Date.now() - born > 200000) fs.rmSync(lock, {recursive: true, force: true})
      else await new Promise(r => setTimeout(r, 500))
    }
  }
  // показ длиннее, чем ждут остальные: отмечаемся, что живы
  const alive = setInterval(() => fs.utimesSync(lock, new Date(), new Date()), 20000)
  return () => {
    clearInterval(alive)
    fs.rmSync(lock, {recursive: true, force: true})
  }
}

/**
 * Открывает страницу и ждёт, пока она пришлёт /done.
 *
 * @param lock папка-замок @param out куда положить временный профиль
 * @param file адрес → путь к файлу или готовые байты @param post что делать с присланным: адрес и байты
 * @return {done, log}: байты из /done или null и строки, присланные в /log
 */
export async function open({lock, out, query, file, post}) {
  const free = await wait(lock)
  const log = []
  let result = null
  let finish
  const finished = new Promise(r => finish = r)
  const server = http.createServer((q, a) => {
    const url = new URL(q.url, 'http://x')
    if (q.method === 'POST') {
      const body = []
      q.on('data', d => body.push(d))
      q.on('end', () => {
        const data = Buffer.concat(body)
        if (url.pathname === '/log') log.push(data.toString())
        else if (url.pathname === '/done') {
          result = data.length ? data : null
          finish()
        } else post(url, data)
        a.end()
      })
      return
    }
    const found = file(decodeURIComponent(url.pathname))
    const send = (e, d) => {
      if (e) a.statusCode = 404
      else {
        a.setHeader('content-type', types[path.extname(typeof found === 'string' ? found : url.pathname) || (url.pathname === '/' ? '.html' : '')] ?? 'application/octet-stream')
        a.setHeader('cache-control', 'no-store')
      }
      a.end(d)
    }
    if (typeof found === 'string') fs.readFile(found, send)
    else send(null, found)
  }).listen(0, '127.0.0.1')
  await new Promise(r => server.on('listening', r))
  fs.mkdirSync(out, {recursive: true})
  const profile = fs.mkdtempSync(path.join(out, 'chrome-'))
  const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
    '--headless=new', `--user-data-dir=${profile}`, '--no-first-run', '--disable-extensions', '--force_high_performance_gpu', '--use-angle=d3d11',
    '--window-size=640,360', `http://127.0.0.1:${server.address().port}/?${query}`,
  ], {stdio: 'ignore'})
  const clock = setTimeout(() => {
    log.push('не уложился в пять минут')
    finish()
  }, 300000)
  await finished
  clearTimeout(clock)
  spawnSync('taskkill', ['/pid', String(chrome.pid), '/t', '/f'])
  free()
  server.close()
  server.closeAllConnections()
  for (let i = 0; i < 25; i++) {
    try {
      fs.rmSync(profile, {recursive: true, force: true})
      break
    } catch {
      // Chrome закрывается не сразу и держит свои файлы
      await new Promise(r => setTimeout(r, 200))
    }
  }
  return {done: result, log}
}
