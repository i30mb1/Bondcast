// Внешний слушатель: единственное, что в этом контейнере видно из интернета.
// Правила ответа — docs/telemetry.md. До проверки подписи сервер ничего не пишет и
// ничего о себе не говорит: ни что за эфиры лежат, ни сколько места осталось.
const http = require('http');
const {
  REWARDS_ID, VOICE_ID, DONATIONS_ID, homeSignature, obsSignature, memesSignature, rewardsSignature, donationsSignature, voiceSignature, parseHeaders, verify,
} = require('./sign');
const { homeAddresses } = require('./home');

const MAX_BODY = 256 * 1024;
const PING_ID = 'ping-check';
const HOME_ID = 'home-check';
const OBS_ID = 'obs-remote';
const MEMES_LIST_ID = 'memes-list';
const MEMES_FILE_ID = 'memes-file';
const OWN_IDS = [PING_ID, HOME_ID, OBS_ID, MEMES_LIST_ID, MEMES_FILE_ID, REWARDS_ID, VOICE_ID, DONATIONS_ID]; // это просьбы, а не эфиры
const MAX_COMMAND = 2 * 1024;
const NONCE_RE = /^[0-9a-f]{32}$/;
const MAX_CONNECTIONS = 100;
const MAX_PER_ADDRESS = 20;
const RATES = {
  // Запросов в секунду с адреса, ещё до подписи.
  address: { rate: 20, burst: 60 },
  // Docker Desktop прячет всех клиентов за адресом своей сети — тут «адрес» это весь интернет сразу.
  shared: { rate: 200, burst: 400 },
  // Неверных подписей с адреса.
  failure: { rate: 0.5, burst: 30 },
  // Кусков одного эфира: запас на догон после долгого обрыва.
  session: { rate: 10, burst: 60 },
};

const PRIVATE_RE = /^(10\.|127\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|::1$|f[cd])/i;

// Ведро токенов на ключ. Ключи приходят снаружи, поэтому их число ограничено.
function createBuckets({ rate, burst }, now, maxKeys = 5000) {
  const buckets = new Map();
  return (key) => {
    const t = now();
    const b = buckets.get(key) || { left: burst, at: t };
    b.left = Math.min(burst, b.left + ((t - b.at) / 1000) * rate);
    b.at = t;
    const ok = b.left >= 1;
    if (ok) b.left -= 1;
    buckets.delete(key); // в конец очереди: выкидываем того, кто дольше всех молчал
    buckets.set(key, b);
    if (buckets.size > maxKeys) buckets.delete(buckets.keys().next().value);
    return ok;
  };
}

// null — тело больше предела, undefined — клиент отвалился на полпути.
function readBody(req) {
  return new Promise((resolve) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY) {
        chunks.length = 0;
        resolve(null);
      } else {
        chunks.push(chunk);
      }
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('close', () => resolve(undefined));
    req.on('error', () => resolve(undefined));
  });
}

function createIngest({ store, now = Date.now, log = () => {}, rates = {}, maxConnections = MAX_CONNECTIONS, maxPerAddress = MAX_PER_ADDRESS, lanIps = '', obsRemote = null, memes = null, rewards = null, donations = null, voice = null }) {
  const r = { ...RATES, ...rates };
  const takeAddress = createBuckets(r.address, now);
  const takeShared = createBuckets(r.shared, now);
  const takeFailure = createBuckets(r.failure, now);
  const takeSession = createBuckets(r.session, now);
  let lastFailureLog = 0;
  const homeBody = JSON.stringify({ home: homeAddresses(lanIps) });

  function reply(res, status, body, headers = {}) {
    const data = typeof body === 'string' || Buffer.isBuffer(body) ? body : body ? JSON.stringify(body) : '';
    res.writeHead(status, {
      ...(data.length ? { 'Content-Type': 'application/json' } : {}),
      ...headers,
      ...(status === 204 ? {} : { 'Content-Length': Buffer.byteLength(data) }), // у 204 длины быть не должно
      'Cache-Control': 'no-store',
    });
    res.end(data);
  }

  // Отказ, не принимая тело. Отвечаем, когда клиент дослал своё (в никуда, в память не
  // копим): закрытое раньше соединение сбрасывается, и ответ теряется вместе с ним.
  // Кто шлёт дольше двух секунд — обойдётся без вежливости.
  function refuse(req, res, status) {
    let done = false;
    const finish = (late) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      if (res.destroyed) return;
      reply(res, status);
      if (late) res.on('finish', () => req.socket.destroy());
    };
    const timer = setTimeout(() => finish(true), 2000);
    req.on('end', () => finish(false));
    req.on('close', () => finish(false));
    if (req.readableEnded) finish(false);
    else req.resume();
  }

  async function handle(req, res) {
    const receivedAt = now();
    const address = (req.socket.remoteAddress || '').replace(/^::ffff:/, '');
    const take = PRIVATE_RE.test(address) ? takeShared : takeAddress;
    if (!take(address)) return refuse(req, res, 429);

    const isPing = req.url === '/v1/ping';
    const isHome = req.url === '/v1/home';
    const isObs = req.url === '/v1/obs' && obsRemote !== null;
    const isMemes = req.url === '/v1/memes' && memes !== null;
    const isMemesFile = req.url === '/v1/memes/file' && memes !== null;
    const isRewards = req.url === '/v1/rewards' && rewards !== null;
    const isDonations = req.url === '/v1/donations' && donations !== null;
    const isVoice = req.url === '/v1/voice' && voice !== null;
    const isAsk = isPing || isHome || isObs || isMemes || isMemesFile || isRewards || isDonations || isVoice;
    if (req.method !== 'POST' || (!isAsk && req.url !== '/v1/telemetry')) return refuse(req, res, 404);
    const head = parseHeaders(req.headers);
    if (!head) return refuse(req, res, 400);
    if (Number(req.headers['content-length']) > MAX_BODY) return refuse(req, res, 413);

    const body = await readBody(req);
    if (body === undefined) return undefined;
    if (body === null) return refuse(req, res, 413);

    if (!verify(store.getPassword(), head, body)) {
      if (!takeFailure(address)) return refuse(req, res, 429);
      if (receivedAt - lastFailureLog > 60000) {
        lastFailureLog = receivedAt;
        log(`подпись не сошлась (${address}) — в приложении другой пароль`);
      }
      return reply(res, 401);
    }
    req.socket.trusted = true;

    const offset = Number(head.offset);
    if (isPing) {
      return head.session === PING_ID && offset === 0 && body.length === 0 ? reply(res, 200, { ok: true }) : reply(res, 400);
    }
    if (isHome) {
      const nonce = body.toString('latin1');
      if (head.session !== HOME_ID || offset !== 0 || !NONCE_RE.test(nonce)) return reply(res, 400);
      return reply(res, 200, homeBody, { 'X-Bondcast-Sign': homeSignature(store.getPassword(), nonce, homeBody) });
    }
    if (isObs) {
      if (head.session !== OBS_ID || offset !== 0 || body.length > MAX_COMMAND) return reply(res, 400);
      const seen = await obsRemote(body);
      if (res.destroyed) return undefined;
      if (seen && seen.repeated) return reply(res, 409);
      return seen ? reply(res, 200, seen.body, { 'X-Bondcast-Sign': obsSignature(store.getPassword(), seen.nonce, seen.body) }) : reply(res, 400);
    }
    if (isMemes) {
      if (head.session !== MEMES_LIST_ID || offset !== 0) return reply(res, 400);
      const seen = await memes.list(body);
      if (res.destroyed) return undefined;
      return seen.status ? reply(res, seen.status) : reply(res, 200, seen.body, { 'X-Bondcast-Sign': memesSignature(store.getPassword(), seen.nonce, seen.body) });
    }
    if (isMemesFile) {
      if (head.session !== MEMES_FILE_ID) return reply(res, 400);
      const refused = await memes.file(body, offset, res);
      return refused && !res.destroyed ? reply(res, refused) : undefined;
    }
    if (isRewards || isDonations) {
      if (head.session !== (isRewards ? REWARDS_ID : DONATIONS_ID) || offset !== 0) return reply(res, 400);
      if (voice) voice.soon().catch(() => {});
      const seen = await (isRewards ? rewards : donations).poll(body, res);
      if (res.destroyed) return undefined;
      const sign = isRewards ? rewardsSignature : donationsSignature;
      return seen.status ? reply(res, seen.status) : reply(res, 200, seen.body, { 'X-Bondcast-Sign': sign(store.getPassword(), seen.nonce, seen.body) });
    }
    if (isVoice) {
      if (head.session !== VOICE_ID || offset !== 0) return reply(res, 400);
      const said = await voice.say(body, res);
      if (res.destroyed) return undefined;
      return said.status ? reply(res, said.status) : reply(res, 200, said.sound, { 'Content-Type': 'audio/wav', 'X-Bondcast-Sign': voiceSignature(store.getPassword(), said.nonce, said.sound) });
    }
    if (body.length === 0 || OWN_IDS.includes(head.session)) return reply(res, 400);
    if (!takeSession(head.session)) return reply(res, 429);
    const { status, size } = await store.append({ id: head.session, offset, sentAt: Number(head.time), receivedAt, body, from: address });
    return status === 200 || status === 409 ? reply(res, status, { size }) : reply(res, status);
  }

  const server = http.createServer({
    maxHeaderSize: 8 * 1024,
    headersTimeout: 10 * 1000,
    // 256 КБ за минуту — это 35 кбит/с: медленнее живая сеть не бывает, медленнее только атака.
    requestTimeout: 60 * 1000,
    keepAliveTimeout: 30 * 1000,
    connectionsCheckingInterval: 5 * 1000,
  }, (req, res) => {
    handle(req, res).catch((e) => {
      log(`сбой приёма: ${e.message}`);
      if (!res.headersSent) reply(res, 500);
      else req.socket.destroy();
    });
  });

  const sockets = new Set(); // порядок вставки = возраст
  server.on('connection', (socket) => {
    const address = (socket.remoteAddress || '').replace(/^::ffff:/, '');
    socket.address4 = address;
    socket.on('error', () => socket.destroy());
    const own = PRIVATE_RE.test(address) ? 0 : [...sockets].filter((s) => s.address4 === address).length;
    if (own >= maxPerAddress) {
      socket.destroy();
      return;
    }
    // Мест нет — освобождает самое старое соединение без верной подписи. Просто отказывать
    // новым нельзя: сотня молчащих соединений закрыла бы дверь и самому стримеру.
    if (sockets.size >= maxConnections) {
      const list = [...sockets];
      const victim = list.find((s) => !s.trusted) || list[0];
      sockets.delete(victim); // сразу, а не по 'close': иначе десять новых разом выгнали бы одного и того же
      victim.destroy();
    }
    sockets.add(socket);
    socket.on('close', () => sockets.delete(socket));
  });
  server.on('clientError', (e, socket) => socket.destroy());

  return server;
}

module.exports = { createIngest, MAX_BODY, PING_ID };
