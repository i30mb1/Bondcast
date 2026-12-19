// Домашние адреса этого компьютера — для телефона, который спросил «ты мой сервер?» (docs/telemetry.md).
// Снаружи их даёт start.bat через LAN_IPS: из контейнера адрес хоста не виден.
const net = require('net');

const PRIVATE_RE = /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/;
const MAX_ADDRESSES = 4;

function homeAddresses(list) {
  const all = String(list || '').split(',').map((s) => s.trim());
  return [...new Set(all.filter((a) => net.isIPv4(a) && PRIVATE_RE.test(a)))].slice(0, MAX_ADDRESSES);
}

module.exports = { homeAddresses };
