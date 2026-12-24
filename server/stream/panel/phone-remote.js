// Рассказ телефона приносит контейнер telemetry (telemetry/long-poll.js), он же ждёт ответа с командами. Маршрут — до
// авторизации панели: логина у контейнера нет, вместо него ключ из пароля.
const crypto = require('crypto');

const panelKey = (password, label) => crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update(label).digest('hex');

function sameKey(given, right) {
  const digest = (s) => crypto.createHash('sha256').update(String(s || '')).digest();
  return crypto.timingSafeEqual(digest(given), digest(right));
}

// poll(рассказ) — { answer, leave } из phone-line.js. Поля проверил telemetry, isTold — только что это вообще рассказ.
function mountPhoneRemote(app, { path, label, isTold, poll, getPassword }) {
  let known = null; // после заминки панель десять секунд не спрашивает пароль, а телефону ждать незачем
  app.post(path, async (req, res, next) => {
    try {
      if (req.headers.origin || !req.is('application/json')) return res.status(403).json({ error: 'не с сервера' });
      known = (await getPassword()) || known;
      if (!known || !sameKey(req.headers['x-bondcast-key'], panelKey(known, label))) return res.status(403).json({ error: 'другой ключ' });
      if (!isTold(req.body)) return res.status(400).json({ error: 'непонятная просьба' });
      if (res.destroyed) return undefined;
      const { answer, leave } = poll(req.body);
      res.on('close', leave);
      const seen = await answer;
      if (res.destroyed) return undefined;
      return seen ? res.set('Cache-Control', 'no-store').json(seen) : res.status(409).json({ error: 'телефон спросил заново' });
    } catch (e) {
      return next(e);
    }
  });
}

module.exports = { mountPhoneRemote, panelKey };
