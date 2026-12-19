// Внутренний слушатель — только для панели, по сети bondcast-net. Наружу порт не
// публикуется: здесь и пароль, и все данные, и удаление.
const fs = require('fs');
const http = require('http');
const { ID_RE } = require('./sign');
const { readRows } = require('./store');
const { createColumns, createServerColumns } = require('./columns');

const MAX_BODY = 256 * 1024;
const LIVE_TICK_MS = 1000;
// Сервер видит начало и конец соединения чуть раньше и позже, чем телефон пишет строки.
const SERVER_MARGIN_MS = 10 * 1000;
const CURSOR_RE = /^(\d{1,15}):(\d{1,15})$/;

function createApi({ store, recorder, now = Date.now, log = () => {} }) {
  const json = (res, status, body) => {
    const text = JSON.stringify(body);
    res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text) });
    res.end(text);
  };

  async function readJson(req) {
    const chunks = [];
    let size = 0;
    for await (const chunk of req) {
      size += chunk.length;
      if (size > MAX_BODY) return null;
      chunks.push(chunk);
    }
    try {
      return JSON.parse(Buffer.concat(chunks).toString('utf8'));
    } catch (e) {
      return null;
    }
  }

  async function overview() {
    const videos = await recorder.list();
    return {
      sessions: store.list(),
      usage: { ...store.usage(), free: await store.freeSpace(), video: videos.reduce((sum, v) => sum + v.size, 0) },
      record: recorder.state(),
      videos,
    };
  }

  // Часть эфира: строки телефона с байта from и строки сервера после serverT. Курсор —
  // где остановились; с него продолжает живое обновление, ничего не повторяя.
  async function slice(id, from, serverT, phone = createColumns()) {
    const info = store.get(id);
    const to = store.scannedOf(id);
    const server = createServerColumns(info.stream);
    await readRows(store.dataPath(id), phone.push, { from, to });
    const until = info.live ? now() : info.end + SERVER_MARGIN_MS;
    let last = serverT;
    if (until > serverT) {
      await store.serverRows(serverT, until, (row) => {
        last = Math.max(last, row.t);
        server.push(row);
      });
    }
    return { info, cursor: `${Math.max(from, to)}:${Math.round(last)}`, phone: phone.take(), server: server.take() };
  }

  const isEmpty = (part) => !part.phone.t.length && !part.phone.events.length && !part.server.t.length && !part.server.events.length;

  function stream(req, res, id, cursor) {
    let [, from, serverT] = cursor.map(Number);
    let busy = false;
    let lastWrite = now();
    let wasLive = null;
    const phone = createColumns(); // один на всё соединение: помнит, какая сеть на каком месте
    res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache' });
    res.flushHeaders();

    const tick = async () => {
      if (busy) return;
      busy = true;
      try {
        const info = store.get(id);
        if (!info) {
          res.end();
          return;
        }
        // Страница не забирает — не копим, переподключится и продолжит с курсора.
        if (res.writableLength > 8 * 1024 * 1024) {
          res.destroy();
          return;
        }
        const part = await slice(id, from, serverT, phone);
        [, from, serverT] = CURSOR_RE.exec(part.cursor).map(Number);
        if (!isEmpty(part) || info.live !== wasLive) {
          wasLive = info.live;
          lastWrite = now();
          res.write(`id: ${part.cursor}\ndata: ${JSON.stringify(part)}\n\n`);
          // Эфир кончился — ждать больше нечего (страница по live: false тоже закроет).
          if (!info.live) res.end();
        } else if (now() - lastWrite > 15000) {
          lastWrite = now();
          res.write(':keep-alive\n\n');
        }
      } catch (e) {
        log(`живые данные эфира ${id}: ${e.message}`);
      } finally {
        busy = false;
      }
    };
    const timer = setInterval(tick, LIVE_TICK_MS);
    tick();
    res.on('close', () => clearInterval(timer));
    res.on('error', () => clearInterval(timer));
  }

  function sendFile(res, file, type) {
    const input = fs.createReadStream(file);
    input.on('open', () => res.writeHead(200, { 'Content-Type': type }));
    input.on('error', () => (res.headersSent ? res.destroy() : json(res, 404, { error: 'файла нет' })));
    // Человек закрыл вкладку посреди загрузки — файл надо отпустить.
    res.on('close', () => input.destroy());
    input.pipe(res);
  }

  async function handle(req, res) {
    const url = new URL(req.url, 'http://telemetry');
    const [, root, name, what] = url.pathname.split('/').map(decodeURIComponent);
    const route = `${req.method} ${root}${name ? '/*' : ''}${what ? `/${what}` : ''}`;

    if (route === 'GET health') return json(res, 200, { ok: true });
    if (route === 'GET overview') return json(res, 200, await overview());
    if (route === 'GET password') return json(res, 200, { password: store.getPassword() });
    if (route === 'POST server') {
      const body = await readJson(req);
      const rows = (body && Array.isArray(body.rows) ? body.rows : []).filter((row) => row && Number.isFinite(row.t) && typeof row.k === 'string');
      for (const row of rows) await store.appendServer(row);
      return json(res, 200, { ok: true });
    }
    if (route === 'POST record') {
      const body = await readJson(req);
      if (!body || typeof body.on !== 'boolean') return json(res, 400, { error: 'on: true или false' });
      await recorder.setOn(body.on);
      log(`запись видео ${body.on ? 'включена' : 'выключена'}`);
      return json(res, 200, recorder.state());
    }

    if (root === 'videos' && name) {
      const file = recorder.pathOf(name);
      if (!file) return json(res, 404, { error: 'файла нет' });
      if (route === 'GET videos/*') return sendFile(res, file, 'video/x-flv');
      if (route === 'DELETE videos/*') {
        if (recorder.isActive(name)) return json(res, 409, { error: 'это видео ещё пишется' });
        return (await recorder.remove(name)) ? json(res, 200, { ok: true }) : json(res, 404, { error: 'файла нет' });
      }
    }

    if (root === 'sessions' && name) {
      const info = ID_RE.test(name) ? store.get(name) : null;
      if (!info) return json(res, 404, { error: 'такого эфира нет' });
      if (route === 'GET sessions/*') return json(res, 200, await slice(name, 0, Math.max(0, info.start - SERVER_MARGIN_MS)));
      if (route === 'GET sessions/*/live') {
        // Last-Event-ID браузер шлёт сам при переподключении — он свежее адреса.
        const cursor = CURSOR_RE.exec(req.headers['last-event-id'] || '') || CURSOR_RE.exec(url.searchParams.get('from') || '');
        return cursor ? stream(req, res, name, cursor) : json(res, 400, { error: 'нет курсора' });
      }
      if (route === 'GET sessions/*/raw') return sendFile(res, store.dataPath(name), 'application/x-ndjson');
      if (route === 'GET sessions/*/server') {
        res.writeHead(200, { 'Content-Type': 'application/x-ndjson' });
        await store.serverRows(info.start - SERVER_MARGIN_MS, info.end + SERVER_MARGIN_MS, (row) => res.write(`${JSON.stringify(row)}\n`));
        return res.end();
      }
      if (route === 'DELETE sessions/*') {
        // Телефон увидел бы «размер 0» и залил всё заново.
        if (info.live) return json(res, 409, { error: 'этот эфир ещё идёт' });
        await store.remove(name);
        log(`эфир ${name} удалён из панели`);
        return json(res, 200, { ok: true });
      }
    }
    return json(res, 404, { error: 'нет такого адреса' });
  }

  return http.createServer((req, res) => {
    handle(req, res).catch((e) => {
      // без имён: в имени видео есть имя потока, а лог пересылают посторонним
      log(`${req.method} /${req.url.split(/[/?]/)[1]}: ${e.code || e.name}`);
      if (res.headersSent) res.destroy();
      else json(res, 500, { error: 'сбой' });
    });
  });
}

module.exports = { createApi };
