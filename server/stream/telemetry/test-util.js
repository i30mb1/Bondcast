// Общее для тестов: временная папка, поддельный телефон и запрос по HTTP.
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const { signature } = require('./sign');

const tempDir = () => fs.mkdtempSync(path.join(os.tmpdir(), 'bondcast-telemetry-'));

const listen = (server) => new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server.address().port)));

function request(port, { method = 'GET', url = '/', headers = {}, body } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request({ host: '127.0.0.1', port, method, path: url, headers, agent: false }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8');
        let data = null;
        try { data = JSON.parse(text); } catch (e) { /* не JSON */ }
        resolve({ status: res.statusCode, headers: res.headers, text, data });
      });
    });
    req.on('error', reject);
    req.end(body);
  });
}

function signed(password, session, offset, body, { time = Date.now(), url = '/v1/telemetry' } = {}) {
  const buf = Buffer.from(body);
  const sign = signature(password, { session, offset: String(offset), time: String(time) }, buf).toString('hex');
  return {
    method: 'POST',
    url,
    body: buf,
    headers: { 'X-Bondcast-Session': session, 'X-Bondcast-Offset': String(offset), 'X-Bondcast-Time': String(time), 'X-Bondcast-Sign': sign, 'Content-Length': buf.length },
  };
}

module.exports = { tempDir, listen, request, signed };
