// Загрузка файла мема: один файл — один запрос, потоком на диск. Имя из браузера — только для показа, на диске — sha256.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { fileKind } = require('./memes-convert');

const MAX_FILE = 100 * 1024 * 1024;
const HEAD = 4096;
const MAX_NAME = 200;
const MAX_AT_ONCE = 4;
const DRAIN_MS = 10 * 1000;
const WRONG_KIND = 'Такой файл не подходит. Можно: mp3, wav, ogg, m4a, png, jpg, webp, gif, mp4, mov, webm';
const MOVING_WEBP = 'Анимированный webp не подходит — сохраните его как gif или webm';

const problem = (message, status) => Object.assign(new Error(message), { status });

// Без папок и без знаков, которые переворачивают или прячут часть строки.
function cleanName(raw) {
  const name = String(raw || '').split(/[\\/]/).pop().replace(/[\p{Cc}\u202A-\u202E\u2066-\u2069]/gu, '').trim();
  if (!name) return null;
  if (name.length <= MAX_NAME) return name;
  const ext = path.extname(name).slice(0, 10);
  return name.slice(0, MAX_NAME - ext.length) + ext;
}

function createMemesUpload({ memes, logger, maxFile = MAX_FILE }) {
  let active = 0;
  let coming = 0; // байты файлов, которые сейчас принимаем

  async function receive(req, name, target) {
    const tooBig = problem(`Файл больше ${Math.round(maxFile / 1024 / 1024)} МБ`, 413);
    if (Number(req.headers['content-length']) > maxFile) throw tooBig;
    const tmp = path.join(memes.tmpDir, crypto.randomBytes(8).toString('hex'));
    const hash = crypto.createHash('sha256');
    let head = Buffer.alloc(0);
    let size = 0;
    let kind = null;
    const learn = () => {
      kind = fileKind(head);
      if (!kind) throw problem(head.toString('latin1', 8, 12) === 'WEBP' ? MOVING_WEBP : WRONG_KIND, 415);
    };
    try {
      const out = await fs.promises.open(tmp, 'wx', 0o644);
      try {
        // Обычный перебор на ошибке закрыл бы соединение, и человек не узнал бы, чем файл плох.
        for await (const chunk of req.iterator({ destroyOnReturn: false })) {
          size += chunk.length;
          coming += chunk.length;
          if (size > maxFile) throw tooBig;
          if (memes.used() + coming > memes.maxTotal) throw problem('Место для мемов кончилось — уберите лишние', 413);
          if (!kind) {
            head = Buffer.concat([head, chunk.subarray(0, HEAD)]);
            if (head.length >= HEAD) learn();
          }
          hash.update(chunk);
          await out.writeFile(chunk);
        }
      } finally {
        await out.close();
      }
      if (!size) throw problem('Файл пустой', 400);
      if (!kind) learn();
      const sha = hash.digest('hex');
      memes.check(target); // пока файл шёл, награду могли удалить
      if (fs.existsSync(memes.origPath(sha))) fs.rmSync(tmp);
      else fs.renameSync(tmp, memes.origPath(sha));
      return memes.add({ sha, size, kind, name, ...target });
    } catch (e) {
      fs.rmSync(tmp, { force: true });
      if (e.code === 'ENOSPC') throw problem('На диске сервера кончилось место', 507);
      throw e;
    } finally {
      coming -= size;
    }
  }

  return async function upload(req, res) {
    const say = (status, body) => {
      if (res.destroyed) return;
      // Остаток тела принимаем в никуда: закрой мы соединение раньше, браузер показал бы обрыв вместо ответа.
      if (!req.readableEnded) {
        req.on('error', () => {});
        req.resume();
        const timer = setTimeout(() => req.socket.destroy(), DRAIN_MS);
        req.on('close', () => clearTimeout(timer));
      }
      res.set('Cache-Control', 'no-store').status(status).json(body);
    };
    if (!req.is('application/octet-stream')) return say(415, { error: 'непонятный запрос — обновите страницу панели' });
    const name = cleanName(req.query.name);
    if (!name) return say(400, { error: 'У файла нет имени' });
    if (active >= MAX_AT_ONCE) return say(429, { error: 'Слишком много файлов сразу — попробуйте ещё раз' });
    active += 1;
    try {
      const target = { reward: String(req.query.reward || '') || null, replace: String(req.query.replace || '') || null };
      memes.check(target);
      return say(200, { id: await receive(req, name, target) });
    } catch (e) {
      if (req.destroyed && !req.readableEnded) return undefined; // вкладку закрыли
      if (!e.status) logger.log('panel', 'error', `мемы: файл не принят: ${e.message}`);
      return say(e.status || 500, { error: e.status ? e.message : 'Не получилось сохранить файл' });
    } finally {
      active -= 1;
    }
  };
}

const mountMemesUpload = (app, upload) => app.post('/api/memes/files', upload);

module.exports = { createMemesUpload, mountMemesUpload, cleanName };
