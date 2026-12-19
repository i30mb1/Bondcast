// Ссылка в QR-коде для приложения. Формат зашит в мобильном парсере
// (feature/qr, QrPayloadParserImpl.parseBondcast), описан в docs/telemetry.md.

const PRIVATE_RE = /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)\d/;
const MAX_HOMES = 4;

// address — куда ходит приложение, которое знает один адрес. homes — домашние адреса того же компьютера, если address
// внешний; outside — внешний, если address домашний. Новое приложение берёт оба и выбирает само, поэтому код любого
// режима сканируют один раз. Старое незнакомый ключ пропускает и работает через address, как раньше.
function bondcastLink({ address, name, password, homes = [], outside = null }) {
  const host = encodeURIComponent(address);
  let link = `bondcast://config?host=${host}&srtlaHost=${host}&srtlaPort=5000&port=10080&name=${encodeURIComponent(name)}&bonding=1`;
  // Пароль данных об эфире. Сервис не ответил — ключа нет, и код остаётся прежним.
  if (!password) return link;
  link += `&telemetry=${encodeURIComponent(password)}`;
  // Второй адрес — только вместе с паролем: по нему телефон отличает этот компьютер от чужого
  // устройства с таким же домашним адресом, а вслепую туда не пойдёт.
  if (PRIVATE_RE.test(address)) return outside ? `${link}&outside=${encodeURIComponent(outside)}` : link;
  const home = homes.filter((h) => h !== address && PRIVATE_RE.test(h)).slice(0, MAX_HOMES);
  return home.length ? `${link}&home=${home.join(',')}` : link;
}

module.exports = { bondcastLink };
