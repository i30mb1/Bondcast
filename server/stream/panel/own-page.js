// Запросы, которые меняют OBS, принимаем только со своей страницы. Пароля у панели обычно
// нет, а браузер послушно отправит POST на localhost с любого открытого сайта — ответа тот
// не увидит, но кнопка будет нажата. Адрес, по которому открыта панель, знает сам браузер
// (Origin), поэтому localhost, домашний адрес и имя компьютера работают без настройки.
function fromForeignSite(headers) {
  // Sec-Fetch-Site страница подделать не может, но по http браузер шлёт его лишь на localhost.
  const site = headers['sec-fetch-site'];
  if (site) return site !== 'same-origin' && site !== 'none';
  const { origin, host } = headers;
  if (!origin) return false; // не браузер: у скриптов на самом компьютере Origin нет
  try {
    return new URL(origin).host !== String(host || '').toLowerCase();
  } catch (e) {
    return true; // «null» — страница из файла или из песочницы
  }
}

function ownPageOnly(req, res, next) {
  if (req.method === 'GET' || req.method === 'HEAD' || !fromForeignSite(req.headers)) return next();
  return res.status(403).json({ error: 'Запрос пришёл не со страницы панели' });
}

module.exports = { fromForeignSite, ownPageOnly };
