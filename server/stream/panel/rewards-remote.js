// Рассказ телефона о наградах и заказах приносит контейнер telemetry (telemetry/rewards.js), он же ждёт ответа с командами.
const crypto = require('crypto');

const panelKey = (password) => crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update('v1-panel-rewards').digest('hex');

function sameKey(given, password) {
  const digest = (s) => crypto.createHash('sha256').update(String(s || '')).digest();
  return crypto.timingSafeEqual(digest(given), digest(panelKey(password)));
}

// Поля проверил telemetry, здесь — только что это вообще рассказ.
const isTold = (b) => b && typeof b.device === 'string' && (b.rewards === null || Array.isArray(b.rewards)) && Array.isArray(b.orders) && Array.isArray(b.results);

// До авторизации панели: логина у контейнера нет, вместо него ключ.
function mountRewardsRemote(app, { rewards, getPassword }) {
  let known = null; // после заминки панель десять секунд не спрашивает пароль, а телефону ждать незачем
  app.post('/api/rewards/remote', async (req, res, next) => {
    try {
      if (req.headers.origin || !req.is('application/json')) return res.status(403).json({ error: 'не с сервера' });
      known = (await getPassword()) || known;
      if (!known || !sameKey(req.headers['x-bondcast-key'], known)) return res.status(403).json({ error: 'другой ключ' });
      if (!isTold(req.body)) return res.status(400).json({ error: 'непонятная просьба' });
      if (res.destroyed) return undefined;
      const { answer, leave } = rewards.poll(req.body);
      res.on('close', leave);
      const seen = await answer;
      if (res.destroyed) return undefined;
      return seen ? res.set('Cache-Control', 'no-store').json(seen) : res.status(409).json({ error: 'телефон спросил заново' });
    } catch (e) {
      return next(e);
    }
  });
}

module.exports = { mountRewardsRemote, panelKey };
