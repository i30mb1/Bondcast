// Телефон забирает мемы через контейнер telemetry (telemetry/memes.js): он принял запрос с подписью, файлы лежат у панели.
const crypto = require('crypto');
const fs = require('fs');
const { pipeline } = require('stream');

const panelKey = (password) => crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update('v1-panel-memes').digest('hex');

function sameKey(given, password) {
  const digest = (s) => crypto.createHash('sha256').update(String(s || '')).digest();
  return crypto.timingSafeEqual(digest(given), digest(panelKey(password)));
}

// До авторизации панели: логина у контейнера нет, вместо него ключ.
function mountMemesRemote(app, { memes, getPassword }) {
  let known = null; // после заминки панель десять секунд не спрашивает пароль, а телефону ждать незачем
  async function onlyServer(req, res, next) {
    if (req.headers.origin || !req.is('application/json')) return res.status(403).json({ error: 'не с сервера' });
    known = (await getPassword()) || known;
    if (!known || !sameKey(req.headers['x-bondcast-key'], known)) return res.status(403).json({ error: 'другой ключ' });
    return next();
  }

  app.post('/api/memes/remote/list', onlyServer, (req, res) => {
    const { rewards, have } = req.body;
    if ((rewards !== null && !Array.isArray(rewards)) || !Number.isInteger(have)) return res.status(400).json({ error: 'непонятная просьба' });
    return res.json(memes.forPhone({ rewards, have }));
  });

  app.post('/api/memes/remote/file', onlyServer, (req, res) => {
    const { sha256, offset } = req.body;
    if (!Number.isInteger(offset) || offset < 0) return res.status(400).end();
    const file = memes.ready(sha256);
    if (!file) return res.status(410).end();
    if (offset > file.size) return res.status(416).end();
    res.set({ 'Content-Type': 'application/octet-stream', 'Content-Length': file.size - offset, 'Cache-Control': 'no-store' });
    if (offset === file.size) return res.end();
    // Обрыв посреди файла telemetry увидит по длине.
    return pipeline(fs.createReadStream(file.path, { start: offset }), res, (e) => { if (!e) memes.delivered(sha256); });
  });
}

module.exports = { mountMemesRemote, panelKey };
