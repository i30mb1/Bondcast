// Ссылка в QR-коде для приложения. Формат зашит в мобильном парсере
// (feature/qr, QrPayloadParserImpl.parseBondcast), описан в docs/telemetry.md.

const PRIVATE_RE = /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)\d/;
const MAX_HOMES = 4;

// address — куда телефон ходит всегда, homes — домашние адреса того же компьютера. Приложение, которое о них
// не знает, лишний ключ пропускает и работает через address, как раньше.
function bondcastLink({ address, name, password, homes = [] }) {
  const host = encodeURIComponent(address);
  let link = `bondcast://config?host=${host}&srtlaHost=${host}&srtlaPort=5000&port=10080&name=${encodeURIComponent(name)}&bonding=1`;
  // Пароль данных об эфире. Сервис не ответил — ключа нет, и код остаётся прежним.
  if (!password) return link;
  link += `&telemetry=${encodeURIComponent(password)}`;
  // Домашний адрес — только вместе с паролем: по нему телефон отличает этот компьютер от чужого
  // устройства с таким же адресом, а вслепую туда не пойдёт.
  const home = homes.filter((h) => h !== address && PRIVATE_RE.test(h)).slice(0, MAX_HOMES);
  return home.length ? `${link}&home=${home.join(',')}` : link;
}

module.exports = { bondcastLink };
