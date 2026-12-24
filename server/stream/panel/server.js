const express = require('express');
const http = require('http');
const net = require('net');
const Docker = require('dockerode');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { PassThrough } = require('stream');
const { EventEmitter } = require('events');
const QRCode = require('qrcode');
const { bondcastLink } = require('./bondcast-link');
const { WebSocketServer } = require('ws');
const { OBSWebSocket } = require('obs-websocket-js');
const { createLogger } = require('./logger');
const { createSceneSwitcher } = require('./scene-switcher');
const { createSrtHealth, parseStatsLine } = require('./srt-health');
const { createTelemetry, streamHash } = require('./telemetry');
const { createReceiver } = require('./receiver');
const { sanitizeHostSample, parseContainerSample, locateLoss } = require('./net-check');
const { createObsPicture, mountObsPicture } = require('./obs-picture');
const { createEncoderFile } = require('./obs-encoder-file');
const { createObsLink, mountObsLink, mountObsLinkReport } = require('./obs-link');
const { createObsRemote, mountObsRemote } = require('./obs-remote');
const { createObsCamera, mountObsCamera } = require('./obs-camera');
const { createMemes, mountMemes } = require('./memes');
const { createConverter } = require('./memes-convert');
const { createMemesUpload, mountMemesUpload } = require('./memes-upload');
const { mountMemesRemote } = require('./memes-remote');
const { createStageShot, createCapture, mountStageShot } = require('./stage-shot');
const { createRewards, mountRewards } = require('./rewards');
const { mountRewardsRemote } = require('./rewards-remote');
const { createDonations, mountDonations, mountDonationsRemote } = require('./donations');
const { mountVotes } = require('./twitch-votes');
const { createVoice, mountVoice, CONTAINER: VOICE_CONTAINER } = require('./voice');
const { fingerprint } = require('./build-context');
const { createObsCall } = require('./obs-call');
const { measureFps } = require('./stream-fps');
const { measureUplink } = require('./uplink-check');
const { ownPageOnly } = require('./own-page');
const { createDoor, guard, mountDoor, refuseStats, OUTSIDE_PORT } = require('./door');
const { portListening } = require('./host-dial');
const { createOutside } = require('./outside');
const { createMemory } = require('./memory');
const { createAir } = require('./air');
const { createKeeper, TICK_MS: KEEPER_TICK_MS } = require('./keeper');
const { createPhoneFeed } = require('./phone-feed');
const { createNow } = require('./now');
const { isVersionNewer, readUpdateProgress } = require('./update');
const {
  enhancedName, isEnhancedName, enhanceOptions, enhanceEnv, parseWorkerLog, workerSummary, createEnhanceObs,
} = require('./enhance-obs');

// Единый логгер стека: сюда пишет и сама панель, и коллектор докеровских логов
// (см. attachCollector ниже). Папка /logs bind-монтирована с хоста — файл оттуда
// человек пересылает как есть, когда просят разобраться, почему не работает.
const logger = createLogger({
  dir: process.env.LOGS_DIR || '/logs',
  level: process.env.LOG_LEVEL || 'info',
  tzOffsetMin: Number(process.env.TZ_OFFSET_MIN) || 0,
});

// Внутри Linux-контейнера (Dockerfile) сокет всегда /var/run/docker.sock.
// При локальном запуске на Windows (без контейнера) dockerode сам находит named pipe Docker Desktop.
const docker = process.env.DOCKER_SOCKET ? new Docker({ socketPath: process.env.DOCKER_SOCKET }) : new Docker();

// Панель умеет управлять только этими контейнерами — сознательно не даём
// произвольный docker-контроль через API, раз панель торчит в сеть.
const TELEMETRY_CONTAINER = 'bondcast-telemetry';
const ALLOWED = ['srs', 'srtla-rec', TELEMETRY_CONTAINER];

// Параметры для пересоздания контейнера с нуля, если его удалили (docker rm),
// а не просто остановили. Повторяют сервисы из корневого docker-compose.yml.
//
// PROJECT_ROOT — абсолютный Windows-путь к docs/stream на хосте, пробрасывается
// из docker-compose.yml (задаёт start.bat). Он нужен только здесь: Docker Engine
// API принимает bind-mount строго как хостовый путь, а не путь внутри контейнера
// панели, поэтому просто смонтировать "./srs/srs.conf" как в compose нельзя.
const PROJECT_ROOT = process.env.PROJECT_ROOT;
const hostPath = (relWindowsPath) => `${PROJECT_ROOT}\\${relWindowsPath}`;

const NETWORK = 'bondcast-net';

// Имя стрима идёт в SRT streamid / URL-адреса — то же ограничение символов, что уже
// негласно подразумевает генератор имён в app.js (adjective-noun-число).
const STREAM_NAME_RE = /^[a-zA-Z0-9_-]{1,64}$/;
// Имя голоса идёт в voices.json и в innerHTML оверлея — не URL-путь и не
// файловое имя, поэтому ограничение мягче: просто разумная длина, без переводов строк.
const VOICE_NAME_RE = /^[^\r\n]{1,40}$/;
// GigaAM модели, которые реально пригодны как ASR-декодер для нашего asr.py
// (transcribe() → текст) — не весь список из gigaam._MODEL_HASHES: например "ssl" —
// это self-supervised backbone без текстового выхода, предлагать его в UI бессмысленно.
const ASR_MODELS = ['v3_e2e_rnnt', 'v3_e2e_ctc'];

// Субтитры (asr-obs) — отдельный тяжёлый GPU-контейнер, живёт вне ALLOWED/SPECS:
// его Env зависит от того, к какому стриму сейчас подключили, поэтому generic
// start/stop/recreate ему не подходят — см. /api/captions/* ниже.
const CAPTIONS_CONTAINER = 'asr-worker';
const CAPTIONS_IMAGE = 'bondcast-asr-worker:latest';
const CAPTIONS_OVERLAY_PORT = 8082;
const ENROLL_CONTAINER = 'asr-enroll';
const ENROLL_DURATION_SEC = 15;

// Улучшение картинки (enhance/) — такой же тяжёлый GPU-контейнер под конкретный
// стрим, как субтитры: образ собирается по кнопке, контейнер пересоздаётся при
// включении. Публикует обработанный эфир обратно в SRS под именем <стрим>_enh — этот
// служебный поток в списках стримов не показываем. Что делать с кадром, воркер решает
// сам; что делать с OBS — enhance-obs.js.
const ENHANCE_CONTAINER = 'enhance-worker';
const ENHANCE_IMAGE = 'bondcast-enhance:latest';

// Тот же каталог, что панель монтирует себе на запись для сборки образа
// (docker-compose.yml: ./asr-obs:/build-context/asr-obs) — переиспользуем его и для
// голосов: панель пишет их напрямую на диск, без похода в контейнер
// asr-worker/asr-enroll, они лишь читают то же самое через свой bind.
const ASR_OBS_DIR = '/build-context/asr-obs';
// Директория (не отдельный файл) с несколькими именованными голосами:
// voices.json — манифест [{id,name,threshold}], <id>.npy — эталон каждого.
// Монтируется целиком в оба контейнера (asr-worker :ro, asr-enroll rw) —
// asr-worker сам следит за mtime манифеста и подхватывает новые/переименованные/
// удалённые голоса живьём, без пересоздания контейнера.
const VOICES_DIR = path.join(ASR_OBS_DIR, 'voices');
const VOICES_MANIFEST_PATH = path.join(VOICES_DIR, 'voices.json');
// Директория создаётся один раз здесь, при старте панели — этим полностью
// устраняется старый баг "bind-mount несуществующего ФАЙЛА молча создаёт
// вместо него директорию": теперь bind-mount'ится директория, которая уже
// существует к моменту первого создания любого контейнера; файлы внутри нёе
// создаются/удаляются штатно, без фантомных директорий на их месте.
fs.mkdirSync(VOICES_DIR, { recursive: true });

function readVoices() {
  try {
    const parsed = JSON.parse(fs.readFileSync(VOICES_MANIFEST_PATH, 'utf8'));
    return Array.isArray(parsed) ? parsed : [];
  } catch (e) {
    return [];
  }
}

function writeVoicesAtomic(voices) {
  // rename — атомарная замена на одной ФС, важно: Python параллельно читает
  // этот же манифест по mtime (может быть прямо во время эфира), временный
  // файл исключает шанс увидеть его недописанным.
  const tmpPath = `${VOICES_MANIFEST_PATH}.tmp`;
  fs.writeFileSync(tmpPath, JSON.stringify(voices, null, 2));
  fs.renameSync(tmpPath, VOICES_MANIFEST_PATH);
}

function voiceEmbeddingPath(id) {
  return path.join(VOICES_DIR, `${id}.npy`);
}

function hasVoiceEmbedding(id) {
  try {
    const st = fs.statSync(voiceEmbeddingPath(id));
    return st.isFile() && st.size > 0;
  } catch (e) {
    return false;
  }
}

// Оформление оверлея субтитров (размер шрифта, кол-во строк, цвета/фон) —
// раньше кодировалось в query-параметрах ссылки для OBS, из-за чего каждую
// правку нужно было заново копировать в Browser Source. Теперь панель хранит
// его сама (этот файл) и отдаёт публично через GET (см. app.get ниже, ДО
// app.use(auth) — статичная страница оверлея на отдельном порту 8082 читает
// анонимно, без логина панели), а overlay/index.html периодически перечитывает
// и применяет живьём — сама ссылка на оверлей остаётся постоянной навсегда.
const OVERLAY_STYLE_PATH = path.join(ASR_OBS_DIR, 'overlay_style.json');
const OVERLAY_STYLE_DEFAULTS = { size: 34, lines: 3, guestColor: '#34c759', bgColor: '#000000', bgOpacity: 60, showSpeaker: true };
const OVERLAY_COLOR_RE = /^#[0-9a-f]{6}$/i;

function readOverlayStyle() {
  try {
    const parsed = JSON.parse(fs.readFileSync(OVERLAY_STYLE_PATH, 'utf8'));
    return { ...OVERLAY_STYLE_DEFAULTS, ...parsed };
  } catch (e) {
    return { ...OVERLAY_STYLE_DEFAULTS };
  }
}

function writeOverlayStyleAtomic(style) {
  const tmpPath = `${OVERLAY_STYLE_PATH}.tmp`;
  fs.writeFileSync(tmpPath, JSON.stringify(style, null, 2));
  fs.renameSync(tmpPath, OVERLAY_STYLE_PATH);
  shareOverlayStyle(style);
}

// Копия рядом со страницей оверлея: OBS бывает и на другом компьютере, а панель оттуда закрыта (door.js).
function shareOverlayStyle(style) {
  try {
    fs.writeFileSync(path.join(ASR_OBS_DIR, 'overlay', 'style.json'), JSON.stringify(style));
  } catch (e) {
    logger.log('panel', 'warn', `вид субтитров не дошёл до оверлея: ${e.message}`);
  }
}
shareOverlayStyle(readOverlayStyle());

// --- Проверка обновлений -----------------------------------------------------
// VERSION пишет installer/setup.iss при установке/обновлении (bind-mount файла,
// не env — см. docker-compose.yml) — читаем заново на каждый запрос, поэтому
// update.ps1 меняет её "на лету", без пересоздания панели: свежая версия видна
// сразу на следующий опрос /api/update/status.
const VERSION_PATH = '/build-context/VERSION';
function readCurrentVersion() {
  try {
    return fs.readFileSync(VERSION_PATH, 'utf8').trim() || 'dev';
  } catch (e) {
    return 'dev';
  }
}

// В памяти, переживать перезапуск панели незачем - опрашивается заново при
// каждом старте (тот же принцип, что buildStatus/captionsReady выше).
let latestVersionCache = { version: null, note: null, checkedAt: null };

async function checkForUpdate() {
  try {
    const res = await fetch('https://api.github.com/repos/i30mb1/Bondcast/releases/latest', {
      headers: { 'User-Agent': 'BondcastStream-Panel' },
    });
    if (!res.ok) return;
    const data = await res.json();
    const tag = String(data.tag_name || '').replace(/^v/, '');
    // Первая строка текста релиза — шуточное мини-описание в духе Discord-патчноутов
    // (см. gh release create при публикации), остальное — подробный список изменений,
    // его читают на GitHub, не в баннере панели. Без первой строки просто пусто —
    // не показываем весь markdown-текст релиза как есть.
    const note = String(data.body || '').split('\n').map((l) => l.trim()).find(Boolean) || null;
    if (tag) latestVersionCache = { version: tag, note: note ? note.slice(0, 140) : null, checkedAt: Date.now() };
  } catch (e) {
    // сеть моргнула/GitHub недоступен — не критично, попробуем на следующем тике
  }
}
checkForUpdate();
setInterval(checkForUpdate, 30 * 60 * 1000);

// Адрес сетевой карты, если start.bat нашёл включённый VPN (см. get-bind-ip.ps1), иначе 0.0.0.0.
const BIND_IP = process.env.BIND_IP || '0.0.0.0';
const BEHIND_VPN = BIND_IP !== '0.0.0.0';

const SPECS = {
  srs: {
    name: 'srs',
    // Тот же тег, что в docker-compose.yml (почему именно r3 — там же). Менять вместе.
    Image: 'bondcast-srs:6.0-r3-srtla2',
    Cmd: ['./objs/srs', '-c', 'conf/srs.conf'],
    ExposedPorts: { '1935/tcp': {}, '1985/tcp': {}, '8080/tcp': {}, '10080/udp': {} },
    HostConfig: {
      RestartPolicy: { Name: 'unless-stopped' },
      PortBindings: {
        '1935/tcp': [{ HostPort: '1935' }],
        '1985/tcp': [{ HostIp: '127.0.0.1', HostPort: '1985' }],
        '8080/tcp': [{ HostPort: '8080' }],
        '10080/udp': [{ HostIp: BIND_IP, HostPort: '10080' }],
      },
      Binds: [`${hostPath('srs\\srs.conf')}:/usr/local/srs/conf/srs.conf`],
      NetworkMode: NETWORK,
    },
  },
  'srtla-rec': {
    name: 'srtla-rec',
    Image: 'srtla-rec:latest',
    Entrypoint: ['srtla_rec'],
    Cmd: ['--srtla_port', '5000', '--srt_hostname', 'srs', '--srt_port', '10081'],
    // stop_grace_period из docker-compose.yml: srtla_rec не ловит SIGTERM.
    StopTimeout: 1,
    ExposedPorts: { '5000/udp': {} },
    HostConfig: {
      RestartPolicy: { Name: 'unless-stopped' },
      PortBindings: { '5000/udp': [{ HostIp: BIND_IP, HostPort: '5000' }] },
      NetworkMode: NETWORK,
    },
  },
  [TELEMETRY_CONTAINER]: {
    name: TELEMETRY_CONTAINER,
    Image: 'bondcast-telemetry:latest',
    Env: [`TZ_OFFSET_MIN=${process.env.TZ_OFFSET_MIN || 0}`, `LAN_IPS=${process.env.LAN_IPS || ''}`],
    ExposedPorts: { '5000/tcp': {} },
    HostConfig: {
      RestartPolicy: { Name: 'unless-stopped' },
      PortBindings: { '5000/tcp': [{ HostIp: BIND_IP, HostPort: '5000' }] },
      Binds: [`${hostPath('telemetry-data')}:/data`],
      NetworkMode: NETWORK,
      // Единственный наш HTTP, открытый в интернет, — те же ограничения, что в docker-compose.yml.
      ReadonlyRootfs: true,
      CapDrop: ['ALL'],
      SecurityOpt: ['no-new-privileges:true'],
      Memory: 512 * 1024 * 1024,
      PidsLimit: 100,
    },
  },
};

async function ensureNetwork() {
  try {
    await docker.createNetwork({ Name: NETWORK });
  } catch (e) {
    if (e.statusCode !== 409) throw e; // 409 = уже существует, это ок
  }
}

// srtla_rec узнаёт адрес "srs" один раз, при своём старте, и дальше шлёт туда
// вслепую. Запущенный или пересозданный SRS мог получить в сети другой адрес —
// тогда бондинг молча уходил бы в пустоту до полного перезапуска стека. Когда
// SRS поднимает compose, srtla-rec за ним перезапускает он сам (restart: true в
// docker-compose.yml); здесь — то же для запуска кнопкой в панели, мимо compose.
async function resyncSrtlaRec() {
  try {
    const srtlaRec = docker.getContainer('srtla-rec');
    const info = await srtlaRec.inspect();
    if (!info.State.Running) return;
    // t: 1 — srtla_rec не ловит SIGTERM, без этого остановка ждёт штатные 10 с.
    await srtlaRec.restart({ t: 1 });
    logger.log('panel', 'info', 'srtla-rec перезапущен вслед за SRS — заново узнаёт его адрес');
  } catch (e) {
    if (e.statusCode !== 404) logger.log('panel', 'warn', `не удалось перезапустить srtla-rec вслед за SRS: ${e.message}`);
  }
}

const app = express();
// Порт для других устройств — ниже, рядом с основным: здесь важно только, через какой пришли.
const outsideServer = http.createServer(app);
const outsideSockets = new Set();
outsideServer.on('connection', (socket) => { outsideSockets.add(socket); socket.on('close', () => outsideSockets.delete(socket)); });
outsideServer.on('error', (e) => logger.log('panel', 'error', `вход для других устройств не открылся: ${e.message}`));
const isOutside = (req) => req.socket.server === outsideServer;
const door = createDoor({
  dir: process.env.DATA_DIR || '/data',
  log: (level, text) => logger.log('panel', level, text),
  listen: (isOpen) => {
    if (isOpen && !outsideServer.listening) outsideServer.listen(process.env.OUTSIDE_PORT || OUTSIDE_PORT);
    if (!isOpen && outsideServer.listening) outsideServer.close();
    outsideSockets.forEach((socket) => socket.destroy()); // сменили пароль или закрыли — открытые страницы тоже отключаются
    logger.log('panel', 'info', isOpen ? 'панель открыта другим устройствам, с паролем' : 'панель закрыта для других устройств');
  },
});
app.use(guard(door, isOutside));
app.use(['/api/rewards/remote', '/api/donations/remote'], express.json({ limit: '1mb' })); // сотня заказов или донатов больше обычных 100 КБ
app.use(express.json());

// timingSafeEqual требует буферы одной длины - сравниваем хеши фиксированного
// размера вместо сырых строк, иначе сама длина пароля утекала бы через тайминг.
function safeEqual(a, b) {
  const hashA = crypto.createHash('sha256').update(a).digest();
  const hashB = crypto.createHash('sha256').update(b).digest();
  return crypto.timingSafeEqual(hashA, hashB);
}

function auth(req, res, next) {
  const user = process.env.PANEL_USER;
  const pass = process.env.PANEL_PASS;
  if (!user || !pass || isOutside(req)) return next(); // у входа для других устройств пароль свой

  const header = req.headers.authorization || '';
  const [, encoded] = header.split(' ');
  const decoded = encoded ? Buffer.from(encoded, 'base64').toString() : '';
  if (safeEqual(decoded, `${user}:${pass}`)) return next();

  res.set('WWW-Authenticate', 'Basic realm="stream-panel"');
  return res.status(401).send('Auth required');
}
// Публично, без авторизации — см. комментарий у OVERLAY_STYLE_PATH выше:
// overlay/index.html читает это анонимно с отдельного порта (8082), у него
// нет и не может быть логина панели (PANEL_USER/PANEL_PASS), даже если он задан.
// CORS обязателен по той же причине: 8082 и 8081 — разные origin для браузера,
// без Access-Control-Allow-Origin fetch() со страницы оверлея молча падает
// ("Failed to fetch") ещё до того, как auth/PANEL_PASS вообще стали бы иметь значение.
app.get('/api/captions/overlay-style', (req, res) => {
  res.set('Access-Control-Allow-Origin', '*');
  res.json(readOverlayStyle());
});

// Прогресс тихой установки (update.ps1 на хосте) — панель сама рисует его в
// баннере (см. app.js), а не update.ps1 отдельным окошком: пользователь жал
// кнопку "Обновить" в панели, там же логично видеть, что происходит. update.ps1
// шлёт сюда сам, у него нет способа авторизоваться (тот же принцип, что и
// GET выше) — публично, до auth. GET ниже панель опрашивает обычным способом,
// уже за auth, как всё остальное.
let updateProgress = { status: 'idle', percent: 0, message: '' };
let lastLoggedUpdateStatus = null;
const BOOT_VERSION = readCurrentVersion();
app.post('/api/update/progress', (req, res) => {
  updateProgress = readUpdateProgress(req.body, BOOT_VERSION);
  // Установщик шлёт прогресс часто; в лог кладём только смену статуса, иначе
  // получим сотню строк «идёт загрузка, 37%».
  if (updateProgress.status !== lastLoggedUpdateStatus) {
    lastLoggedUpdateStatus = updateProgress.status;
    logger.log('panel', 'info', `обновление: ${updateProgress.status} ${updateProgress.message}`.trim());
  }
  res.json({ ok: true });
});

// --- Замер «где теряются пакеты» ---------------------------------------------
// Панель видит, что эфир упёрся в потолок (srt-health.js), но не видит, где он
// стоит: счётчики сетевой карты Windows из контейнера недоступны. Их снимает
// net-check.ps1 на хосте — тот же мост через протокол, что у обновления
// (bondcast-netcheck://run), — дважды с паузой в NETCHECK_SEC и шлёт сюда. В те же
// моменты панель сама снимает счётчики контейнера SRS, разницу считает net-check.js.
const NETCHECK_SEC = 30;
// Сколько ждём запуска скрипта после кнопки: при первом запуске браузер спрашивает,
// можно ли открыть программу, и человеку нужно время ответить.
const NETCHECK_WAIT_MS = 2 * 60 * 1000;
// Сколько ждём второй отчёт после первого: сам замер плюс запас на медленный компьютер.
const NETCHECK_MEASURE_MS = (NETCHECK_SEC + 30) * 1000;
// status: idle → waiting (нажали кнопку) → measuring (пришёл первый отчёт) →
// finishing (пришёл второй, считаем) → done | error.
let netcheck = { status: 'idle' };
// Итог последнего доведённого до конца замера — для выгрузки логов: новый запуск
// кнопкой состояние выше сбрасывает, а в файле прошлый результат всё ещё нужен.
let lastNetcheckResult = null;

// Замер, который не дождался хоста, сам переходит в ошибку — иначе панель ждала бы
// вечно. code: 'no-host' страница показывает как «замер не запустился» с подсказкой.
function expireNetcheck() {
  const now = Date.now();
  const waitedOut = netcheck.status === 'waiting' && now - netcheck.startedAt > NETCHECK_WAIT_MS;
  const measuredOut = (netcheck.status === 'measuring' || netcheck.status === 'finishing') && now - netcheck.measuringSince > NETCHECK_MEASURE_MS;
  if (waitedOut || measuredOut) {
    netcheck = { status: 'error', code: 'no-host', startedAt: netcheck.startedAt, finishedAt: now, message: 'компьютер не прислал счётчики' };
    logger.log('panel', 'warn', `замер сети: ${waitedOut ? 'скрипт на компьютере не запустился' : 'скрипт на компьютере не прислал второй отчёт'}`);
  }
}

// Сколько итог замера висит на странице: дольше он уже ни о чём — сеть могла измениться.
const NETCHECK_SHOW_MS = 30 * 60 * 1000;

// То, что видит страница (и /api/streams, и /api/netcheck).
function netcheckView() {
  expireNetcheck();
  const finished = netcheck.status === 'done' || netcheck.status === 'error';
  if (finished && Date.now() - netcheck.finishedAt > NETCHECK_SHOW_MS) netcheck = { status: 'idle' };
  return {
    status: netcheck.status === 'finishing' ? 'measuring' : netcheck.status,
    seconds: NETCHECK_SEC,
    startedAt: netcheck.startedAt || null,
    finishedAt: netcheck.finishedAt || null,
    result: netcheck.result || null,
    code: netcheck.code || null,
    message: netcheck.message || null,
  };
}

// «Улучшение картинки» публикует в SRS свой поток изнутри компьютера — он попадает
// в счётчики контейнера, но не сетевой карты, и замер с ним врёт.
async function enhancedStreamActive() {
  try {
    return (await getActiveSrsStreams({ includeEnhanced: true })).some((s) => isEnhancedName(s.name));
  } catch (e) {
    return false;
  }
}

// Отчёт хоста — публично, до auth: у скрипта нет способа авторизоваться (тот же
// принцип, что у прогресса обновления выше). Поэтому принимаем его только пока
// замер запущен кнопкой из панели (а она уже за auth), и из тела берём одни числа
// счётчиков — см. sanitizeHostSample.
app.post('/api/netcheck/report', async (req, res) => {
  const body = req.body || {};
  expireNetcheck();
  if (netcheck.status !== 'waiting' && netcheck.status !== 'measuring') {
    return res.status(409).json({ error: 'замер не запущен из панели' });
  }
  if (body.status === 'error') {
    // Текст уходит в лог и на страницу — без переводов строк и не длиннее строки.
    const message = String(body.message || '').replace(/\s+/g, ' ').trim().slice(0, 300) || 'скрипт на компьютере не смог снять счётчики';
    netcheck = { status: 'error', startedAt: netcheck.startedAt, finishedAt: Date.now(), message };
    logger.log('panel', 'warn', `замер сети: ${message}`);
    return res.json({ ok: true });
  }
  const host = sanitizeHostSample(body.sample);
  if (!host) return res.status(400).json({ error: 'в отчёте нет счётчиков' });

  // try/catch обязателен: исключение в async-обработчике Express 4 не ловит, и оно
  // уронило бы всю панель — а этот маршрут открыт без пароля.
  try {
    if (body.status === 'measuring' && netcheck.status === 'waiting') {
      // Статус меняем до await: второй такой же отчёт не должен начать замер заново.
      const current = { status: 'measuring', startedAt: netcheck.startedAt, measuringSince: Date.now(), hostA: host, containerA: null, enhanceActive: false };
      netcheck = current;
      [current.containerA, current.enhanceActive] = await Promise.all([sampleSrsContainer(), enhancedStreamActive()]);
      return res.json({ ok: true, seconds: NETCHECK_SEC });
    }
    if (body.status === 'done' && netcheck.status === 'measuring') {
      const current = netcheck;
      current.status = 'finishing'; // до await: повторный отчёт не должен посчитать итог дважды
      const [containerB, enhanceNow] = await Promise.all([sampleSrsContainer(), enhancedStreamActive()]);
      const result = locateLoss({
        hostA: current.hostA,
        hostB: host,
        containerA: current.containerA,
        containerB,
        lanIps: (process.env.LAN_IPS || '').split(',').map((s) => s.trim()).filter(Boolean),
        srt: srtHealth.totalsBetween(current.measuringSince, Date.now()),
        enhanceActive: current.enhanceActive || enhanceNow,
      });
      // Пока считали, замер могли перезапустить кнопкой — чужое состояние не затираем.
      if (netcheck === current) netcheck = { status: 'done', startedAt: current.startedAt, finishedAt: Date.now(), result };
      lastNetcheckResult = result;
      logger.log('panel', result.verdict === 'error' ? 'warn' : 'info', `замер сети: ${describeNetcheck(result)}`);
      return res.json({ ok: true });
    }
  } catch (e) {
    netcheck = { status: 'error', startedAt: netcheck.startedAt, finishedAt: Date.now(), message: 'панель не смогла обработать счётчики' };
    logger.log('panel', 'error', `замер сети: ${e.message}`);
    return res.status(500).json({ error: 'не удалось обработать отчёт' });
  }
  return res.status(409).json({ error: 'отчёт не по порядку' });
});

mountObsLinkReport(app, { report: (...args) => obsLink.report(...args) }); // создаётся ниже
mountObsRemote(app, { handle: (action) => obsRemote(action), getPassword: () => telemetry.getPassword() }); // тоже
// Мемы за баллы Twitch (memes.js). Папка недоступна — без мемов, но панель работает.
const memes = createMemes({
  dir: path.join(process.env.DATA_DIR || '/data', 'memes'),
  convert: createConverter({ ffmpeg: process.env.FFMPEG, ffprobe: process.env.FFPROBE }),
  logger,
  frame: () => stageShot.view(), // создаётся ниже
});
try {
  memes.open();
} catch (e) {
  logger.log('panel', 'error', `мемы: папка не открылась: ${e.message}`);
}
mountMemesRemote(app, { memes, getPassword: () => telemetry.getPassword() });
const rewards = createRewards({ dir: path.join(process.env.DATA_DIR || '/data', 'memes'), memes, logger });
try {
  rewards.open();
} catch (e) {
  logger.log('panel', 'error', `награды: папка не открылась: ${e.message}`);
}
mountRewardsRemote(app, { rewards, getPassword: () => telemetry.getPassword() });
const donations = createDonations({ logger });
mountDonationsRemote(app, { donations, getPassword: () => telemetry.getPassword() });
app.use(auth);
// С чужих сайтов кнопки панели не нажать: иначе открытая рядом страница могла бы остановить
// сервер посреди эфира или поменять OBS (own-page.js). Скрипты без браузера проходят.
app.use('/api', ownPageOnly);
mountDoor(app, { door, isOutside, addresses: () => (process.env.LAN_IPS || process.env.HOST_IPS || '').split(',').map((s) => s.trim()).filter(Boolean) });
mountMemes(app, memes);
mountMemesUpload(app, createMemesUpload({ memes, logger }));
mountRewards(app, rewards);
mountVotes(app, rewards.votes);
mountDonations(app, donations);
// Голос для сообщений зрителей (voice/): образ собирается по кнопке, дальше контейнер работает всегда.
const voice = createVoice({
  docker, logger, ensureNetwork, gpuImage: SPECS.srs.Image, memory: createMemory(path.join(process.env.DATA_DIR || '/data', 'voice.json')),
});
mountVoice(app, voice);
app.use(express.static(path.join(__dirname, 'public')));

function checkAllowed(req, res, next) {
  if (!ALLOWED.includes(req.params.name)) {
    return res.status(403).json({ error: `container "${req.params.name}" is not managed by this panel` });
  }
  next();
}

// Логи отдельно от start/stop/recreate: у asr-worker/asr-enroll нет статичного SPECS
// (Env зависит от текущего стрима/энроллмента), но посмотреть их лог — безопасно и
// нужно для диагностики, так что список для /logs шире, чем ALLOWED.
const LOGGABLE = [...ALLOWED, CAPTIONS_CONTAINER, ENROLL_CONTAINER, ENHANCE_CONTAINER, VOICE_CONTAINER];
function checkLoggable(req, res, next) {
  if (!LOGGABLE.includes(req.params.name)) {
    return res.status(403).json({ error: `container "${req.params.name}" is not managed by this panel` });
  }
  next();
}

// --- Сбор логов сервисов ---------------------------------------------------
// Панель — единственное место, где логи всех контейнеров сходятся в одну
// хронологию. Именно она нужна при расследовании: «телефон отвалился → что в
// этот момент сказал srtla-rec → что SRS». Через docker logs по отдельности
// такую картину не собрать.
const COLLECTED = ['srs', 'srtla-rec', TELEMETRY_CONTAINER, 'overlay', CAPTIONS_CONTAINER, ENHANCE_CONTAINER, VOICE_CONTAINER];
const collectorStreams = new Map(); // имя контейнера -> активный лог-стрим

// Сервисы пишут в свободной форме, уровня в машинном виде у них нет — достаём
// его из текста, иначе фильтр по уровню во вкладке «Диагностика» бесполезен.
function levelOfServiceLine(line) {
  if (/\b(error|fatal|traceback|panic)\b/i.test(line)) return 'error';
  if (/\bwarn(ing)?\b/i.test(line)) return 'warn';
  return 'info';
}

// Статистика приёма SRT из лога SRS — по ней панель сама замечает, что эфир упёрся
// в ограничение сети (см. srt-health.js). В лог кладём только смену состояния:
// сами строки статистики там уже есть.
const srtHealth = createSrtHealth();

// Данные об эфире (контейнер telemetry) — см. telemetry.js и docs/telemetry.md.
const telemetry = createTelemetry({
  baseUrl: process.env.TELEMETRY_URL || `http://${TELEMETRY_CONTAINER}:5001`,
  fetchStreams: () => getActiveSrsStreams(),
  log: (level, message) => logger.log('panel', level, message),
});

function noteSrtHealth(text) {
  const stats = parseStatsLine(text);
  if (stats) telemetry.noteSrt(stats);
  const event = srtHealth.feed(text);
  if (!event || !event.changed) return;
  const v = event.verdict;
  if (!v) {
    logger.log('panel', 'info', `приём SRT [${event.cid}]: снова в порядке — пакеты больше не выбрасываются`);
  } else if (v.state === 'limited') {
    const sign = v.reason === 'shortfall' ? 'доходит меньше, чем шлёт кодер' : `повторов ${Math.round(v.retransShare * 100)} %`;
    logger.log('panel', 'warn',
      `приём SRT [${event.cid}]: упёрся в потолок ≈${v.ceilingMbps.toFixed(1)} Мбит/с (${Math.round(v.ceilingPps)} пакетов/с), ` +
      `${sign} — на пути ограничение скорости; кодеру подойдёт битрейт до ${v.suggestKbps} кбит/с`);
  } else {
    logger.log('panel', 'warn', `приём SRT [${event.cid}]: пакеты опаздывают и выбрасываются (${v.dropped} за 30 с)`);
  }
}

function attachCollector(name) {
  if (collectorStreams.has(name)) return;
  const container = docker.getContainer(name);
  // tail: 0 — только новое. С ненулевым хвостом после каждого рестарта контейнера
  // в файл заново падал бы кусок уже собранных строк.
  container.logs({ follow: true, stdout: true, stderr: true, tail: 0 }, (err, stream) => {
    if (err || !stream) {
      // Контейнер может ещё не существовать (asr-worker поднимается лениво) —
      // это штатно, подписка случится по docker-событию start.
      logger.log('panel', 'debug', `нет подписки на лог ${name}: ${err ? err.message : 'нет потока'}`);
      return;
    }
    collectorStreams.set(name, stream);

    const stdout = new PassThrough();
    const stderr = new PassThrough();
    docker.modem.demuxStream(stream, stdout, stderr);

    // Чанк докера рвётся по границе буфера, а не по строке — без склейки
    // длинные сообщения (стектрейсы asr-worker) попадали бы в лог кусками.
    let buffer = '';
    const onData = (chunk) => {
      buffer += chunk.toString('utf8');
      const lines = buffer.split(/\r?\n/);
      buffer = lines.pop();
      for (const line of lines) {
        const text = line.trim();
        if (text) logger.log(name, levelOfServiceLine(text), text);
        if (text && name === 'srs') noteSrtHealth(text);
        if (text && name === 'srtla-rec') telemetry.noteSrtlaLine(text);
      }
    };
    stdout.on('data', onData);
    stderr.on('data', onData);

    const done = () => {
      if (buffer.trim()) logger.log(name, levelOfServiceLine(buffer), buffer.trim());
      buffer = '';
      collectorStreams.delete(name);
    };
    stream.on('end', done);
    stream.on('error', done);
  });
}

function startCollectors() {
  for (const name of COLLECTED) attachCollector(name);

  // Контейнер могли перезапустить, пересоздать кнопкой в панели или поднять
  // лениво (asr-worker) — старый стрим при этом умирает. Без переподписки лог
  // сервиса замолкал бы навсегда до рестарта самой панели.
  docker.getEvents({ filters: { type: ['container'], event: ['start'] } }, (err, stream) => {
    if (err || !stream) {
      logger.log('panel', 'warn', `не подписаться на события docker: ${err ? err.message : 'нет потока'}`);
      return;
    }
    stream.on('data', (chunk) => {
      let event;
      try {
        event = JSON.parse(chunk.toString('utf8'));
      } catch (e) {
        return; // в одном чанке может приехать несколько событий — пропускаем битые
      }
      const name = event && event.Actor && event.Actor.Attributes && event.Actor.Attributes.name;
      if (!COLLECTED.includes(name)) return;
      logger.log('panel', 'info', `контейнер ${name} запустился — подписываюсь на его лог`);
      collectorStreams.delete(name);
      attachCollector(name);
    });
    stream.on('error', (e) => logger.log('panel', 'warn', `поток событий docker оборвался: ${e.message}`));
  });
}

startCollectors();

telemetry.routes(app);

const receiver = createReceiver({
  containerState: () => containerPortState(5000, 'tcp'),
  answers: async () => Boolean(await telemetry.getPassword()),
});
app.get('/api/receiver', async (req, res) => res.json(await receiver.state()));

app.get('/api/connections', async (req, res) => {
  // os.networkInterfaces() тут бесполезен — панель сама сидит в Docker-сети и видит
  // только свой внутренний bridge-IP, а не реальный LAN-адрес хоста. Поэтому список
  // хостовых IP вычисляет start.bat (PowerShell, снаружи контейнеров) и прокидывает
  // через переменную окружения HOST_IPS (см. docker-compose.yml).
  const localAddresses = (process.env.HOST_IPS || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

  // get-host-ips.ps1 видит только LAN-адреса физических адаптеров — за NAT/роутером
  // это не тот адрес, на который телефон сможет достучаться снаружи. Свой внешний IP
  // комп тоже не знает сам (это адрес роутера на его WAN-стороне) — проще спросить
  // публичный сервис, чем выковыривать его локально. Тот же приём уже используется
  // в /api/reachability. Сам по себе этот адрес отвечает, только если на роутере
  // настроен проброс портов — панель это не проверяет, а лишь отдаёт оба варианта
  // (см. scope ниже) и даёт человеку выбрать, откуда он будет стримить.
  const [now, telemetryPassword] = await Promise.all([outside.address(), telemetry.getPassword()]);

  // LAN-адрес(а) этой машины — отдельно от HOST_IPS, куда start.bat кладёт ПУБЛИЧНЫЙ
  // адрес. Нужны панели не только для диагностики: по ним работает режим «дома, по
  // Wi-Fi» — телефон в той же сети достучится напрямую, без проброса портов на
  // роутере. Это самый простой первый успех, и раньше его нельзя было даже показать:
  // в QR всегда уходил внешний адрес, а он без проброса не отвечает.
  const lanAddresses = (process.env.LAN_IPS || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

  // scope — по нему панель выбирает адрес под выбранный режим ('lan' — телефон в той
  // же Wi-Fi, 'internet' — телефон в мобильной сети). Один и тот же адрес может
  // прийти и из LAN_IPS, и из HOST_IPS (когда ipify не ответил и start.bat упал на
  // LAN) — дедуплицируем по адресу, первым выигрывает LAN.
  const entries = [];
  const seen = new Set();
  const addEntry = (address, label) => {
    if (!address || seen.has(address)) return;
    seen.add(address);
    const isPublic = !isPrivateIp(address);
    entries.push({ address, label, isPublic, scope: isPublic ? 'internet' : 'lan' });
  };
  lanAddresses.forEach((address) => addEntry(address, address));
  // Свежий внешний адрес — раньше снятого при запуске: провайдер мог его сменить, и по старому телефон не дойдёт.
  // Включённый после запуска VPN сюда не попадает — см. outside.js.
  addEntry(now.address, now.address);
  localAddresses.forEach((address) => addEntry(address, address));

  const rawName = String(req.query.name || 'livestream').trim() || 'livestream';
  const name = STREAM_NAME_RE.test(rawName) ? rawName : 'livestream';

  const publicAddress = entries.find((entry) => entry.isPublic)?.address;
  const hosts = await Promise.all(
    entries.map(async ({ address, label, isPublic, scope }) => {
      const bondcastUri = bondcastLink({
        address,
        name,
        password: telemetryPassword,
        homes: isPublic ? lanAddresses : [],
        outside: isPublic ? null : publicAddress,
      });
      // Рендерим QR на сервере (не в браузере) — так шаг с QR не зависит от CDN.
      const qrDataUrl = await QRCode.toDataURL(bondcastUri, { width: 220, margin: 1 });

      return {
        label,
        isPublic,
        // 'lan' — адрес виден только внутри домашней сети (режим «дома, по Wi-Fi»),
        // 'internet' — публичный адрес, до него нужен проброс порта на роутере.
        scope,
        // Разбито на Сервер/Ключ так же, как это два отдельных поля в OBS (Custom → Server/Stream Key) -
        // без имени в конце, чтобы не заставлять пользователя вручную резать готовую ссылку.
        obsSrtUrl: `srt://${address}:10080`,
        obsSrtStreamId: `#!::r=live/${name},m=publish`,
        // Прямой RTMP-вход в SRS (в обход srtla-rec/бондинга) — для приложений без
        // поддержки SRT, только два поля (URL + ключ), как PRISM Live.
        rtmpUrl: `rtmp://${address}:1935/live`,
        playFlv: `http://${address}:8080/live/${name}.flv`,
        playHls: `http://${address}:8080/live/${name}.m3u8`,
        playSrt: `srt://${address}:10080?streamid=#!::r=live/${name},m=request`,
        mobileSrtlaHost: address,
        mobileSrtlaPort: 5000,
        bondcastUri,
        qrDataUrl,
      };
    }),
  );

  res.json({ name, hosts, telemetry: Boolean(telemetryPassword) });
});

// Одна страница разом проверяет до пяти портов, и все пять проверок спрашивают про
// ОДИН и тот же внешний адрес — без кэша это пять одинаковых запросов к ipify/ip-api
// на каждый цикл (а у бесплатного ip-api.com лимит 45 запросов в минуту с адреса, за
// которым легко словить временный бан ровно в момент, когда пользователь разбирается,
// почему у него порт закрыт). Кэшируем ПРОМИС, а не результат: пять проверок стартуют
// одновременно, и кэш по готовому значению они все успевали бы промахнуть.
function memoizeAsync(fn, ttlMs) {
  const cache = new Map();
  return (key = '') => {
    const hit = cache.get(key);
    if (hit && Date.now() - hit.at < ttlMs) return hit.promise;
    const promise = Promise.resolve(fn(key))
      // Неудачу не кэшируем — иначе один сетевой сбой замораживал бы "не знаю"
      // на весь TTL, хотя следующая попытка через секунду отработала бы нормально.
      .then((value) => {
        if (value === null || value === undefined) cache.delete(key);
        return value;
      })
      .catch((e) => {
        cache.delete(key);
        throw e;
      });
    cache.set(key, { at: Date.now(), promise });
    return promise;
  };
}

// Внешний IP этого компа — не вычислить локально (это WAN-адрес роутера), поэтому
// спрашиваем публичный сервис (бесплатный, без ключа). Используется и в /api/connections
// (для списка адресов), и в /api/reachability (для пометки про VPN).
const fetchPublicIp = memoizeAsync(async () => {
  // Контейнер выходит в интернет через VPN и увидел бы чужой адрес. Настоящий start.bat
  // уже узнал мимо туннеля и положил в HOST_IPS.
  if (BEHIND_VPN) {
    return (process.env.HOST_IPS || '').split(',').map((a) => a.trim()).find((a) => a && !isPrivateIp(a)) || null;
  }
  try {
    const res = await fetch('https://api.ipify.org?format=json', { signal: AbortSignal.timeout(5000) });
    return (await res.json()).ip;
  } catch (e) {
    return null;
  }
}, 30 * 1000);

// check-host.net отдаёт по каждому узлу одну запись: {address,time} — TCP-коннект удался;
// {address,timeout} — UDP, ответа не дождались; {error:"..."} — сырая строка ошибки сокета.
// Раньше эта строка выбрасывалась (смотрели только "есть error или нет"), а в ней и лежит
// самое полезное для диагноза:
//   refused ("Connection refused") — пакет ДОШЁЛ, и на том конце ответили "тут никто не
//     слушает" (TCP RST либо ICMP port unreachable на UDP). Значит путь снаружи внутрь
//     работает, а проблема на приёмной стороне — сервис не поднят или правило проброса
//     ведёт на машину, где его нет.
//   timeout ("Connection timed out") — пакет молча утонул. Так выглядит и отсутствующий
//     проброс, и фаервол с политикой drop, и серый IP провайдера.
// Это два принципиально разных диагноза с разными действиями пользователя — см.
// diagnoseClosed() в app.js. Живьём проверено, что check-host.net отдаёт ровно строку
// "Connection timed out"; остальные варианты ловим по подстроке, формат у них тот же.
function classifyProbeError(raw) {
  const text = String(raw || '').toLowerCase();
  if (text.includes('refus')) return 'refused';
  if (text.includes('timed out') || text.includes('timeout')) return 'timeout';
  if (text.includes('unreach') || text.includes('no route')) return 'unreachable';
  return 'other';
}

// Проверка «виден ли порт снаружи» — своей внешней точки у нас нет, поэтому дёргаем
// check-host.net (публичный, бесплатный, без ключа): он шлёт TCP/UDP-пробу со своих узлов
// и смотрит, вернулся ли ICMP-unreachable/таймаут — не требует ответа от нашего сервиса.
async function probePortExternally(publicIp, port, proto) {
  const submitRes = await fetch(
    `https://check-host.net/check-${proto}?host=${publicIp}:${port}&max_nodes=3`,
    { headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(8000) },
  );
  const submit = await submitRes.json();
  // Свою причину отказа check-host.net кладёт в error (например, упёрлись в лимит
  // проверок с этого адреса) — раньше она терялась, и пользователь видел глухое
  // "отклонил запрос", неотличимое от реальной проблемы с портом.
  if (!submit.ok) throw new Error(`check-host.net отклонил запрос${submit.error ? `: ${submit.error}` : ''}`);

  // Узлы отвечают асинхронно — опрашиваем, пока все не отдадут результат (или не кончится время).
  let result = null;
  for (let i = 0; i < 6; i++) {
    await new Promise((r) => setTimeout(r, 1500));
    const pollRes = await fetch(`https://check-host.net/check-result/${submit.request_id}`, {
      headers: { Accept: 'application/json' },
      signal: AbortSignal.timeout(8000),
    });
    result = await pollRes.json();
    if (Object.values(result).every((v) => v !== null)) break;
  }

  // UDP без ответа от порта не отличить от "молча уронили пакет" — единственный
  // надёжный сигнал "закрыто" это ICMP port-unreachable (error не пустой), а "нет
  // ошибки" от ОДНОГО узла ничего не доказывает (у отдельного узла может быть свой
  // сетевой затык на пути, ICMP до него просто не долетел). Раньше здесь стояло
  // .some() — по факту любой один "тихий" узел мог дать ложное "порт открыт", хотя
  // остальные узлы честно видели "Connection refused". Теперь верим порту открытым,
  // только если ни один опрошенный узел не сообщил об ошибке.
  const perNode = Object.entries(result || {})
    .filter(([, entries]) => Array.isArray(entries) && entries[0])
    .map(([node, entries]) => ({ node, error: entries[0].error || null }));
  if (perNode.length === 0) throw new Error('check-host.net не ответил ни с одного узла');

  const failures = perNode.filter((n) => n.error);
  const reachable = failures.length === 0;
  const kinds = [...new Set(failures.map((n) => classifyProbeError(n.error)))];
  return {
    reachable,
    // open / refused / timeout / unreachable / other / mixed (последнее — узлы разошлись,
    // и не в пользу какого-то одного вывода). "refused" перевешивает "timeout", даже если
    // так ответил один узел из трёх: отказ — это положительное свидетельство (пакет дошёл,
    // и на том конце ответили), а таймаут — отсутствие свидетельства (у конкретного узла
    // мог не сложиться маршрут). Та же асимметрия, что и в правиле про "открыт" выше.
    // Замерено вживую на порту 1935: два узла отдали "Connection refused", третий —
    // "Connection timed out"; вывод тут делают первые два.
    verdict: reachable ? 'open' : kinds.includes('refused') ? 'refused' : kinds.length === 1 ? kinds[0] : 'mixed',
    // Замерено вживую: и открытый UDP-порт (8.8.8.8:53), и заведомо закрытый
    // (8.8.8.8:12345) дают одинаковый ответ {address,timeout} без error. То есть
    // "открыт" по UDP — это на самом деле "нам не прислали ICMP-ошибку", молчание
    // фаервола выглядит ровно так же. Честно помечаем, насколько твёрдый вывод:
    // "закрыт" по UDP доказателен (ICMP пришёл), "открыт" — нет.
    conclusive: proto === 'tcp' || !reachable,
    checkedNodes: perNode.length,
    failedNodes: failures.length,
    // Ссылка на человекочитаемый отчёт check-host.net с разбивкой по узлам —
    // для случая "панель говорит закрыт, а я не верю".
    reportUrl: submit.permanent_link || null,
  };
}

// RFC1918 + loopback/link-local — если адрес из HOST_IPS такой, снаружи его не постучать
// в принципе (это LAN-адрес, не публичный) — нужен либо статик-IP, либо проброс порта.
function isPrivateIp(ip) {
  return /^(10\.|127\.|192\.168\.|169\.254\.)/.test(ip) || /^172\.(1[6-9]|2\d|3[0-1])\./.test(ip);
}

// ip-api.com умеет напрямую сказать, помечен ли конкретный IP как известный VPN/прокси/Tor-
// выход (бесплатно, без ключа) — см. тот же приём в start.bat. Раньше вместо этого сравнивали
// targetIp с "текущим видимым публичным IP" и решали "VPN, если они разошлись" — но если VPN был
// включён и при старте контейнера (когда HOST_IPS зафиксировал внешний IP), и сейчас, оба замера
// совпадают, расхождения не видно, и проверка молчала про VPN, хотя адрес им и остаётся.
//
// hosting — отдельным полем, но НЕ как признак "это VPS, а не VPN": замеры по ip-api
// показывают, что обычным адресам дата-центров (Hetzner, DigitalOcean, Scaleway, Google)
// ставится proxy:false + hosting:true, а реальному VPN-выходу — proxy:true + hosting:true.
// То есть proxy:true и есть признак VPN/прокси, а hosting лишь уточняет "адрес дата-центра"
// (у Bondcast сервер сам может быть таким VPS, см. CLAUDE.md — self-hosted srtla_rec).
//
// mobile — тот самый флаг, который ставит крест на пробросе портов в принципе: у сотовых
// операторов абонент почти всегда сидит за CGNAT провайдера, публичный адрес общий на
// тысячи абонентов, и пробрасывать на роутере нечего (проверено на ip-api: AS31213
// МегаФон → mobile:true). Раздача с телефона/4G-модем — самый частый случай, когда
// "открыть порт" невозможно, сколько ни правь роутер.
// Возвращаем сырые флаги — diagnoseClosed() в app.js формулирует текст сама.
const ipReputation = memoizeAsync(async (ip) => {
  try {
    const res = await fetch(`http://ip-api.com/json/${encodeURIComponent(ip)}?fields=proxy,hosting,mobile,isp,reverse`, { signal: AbortSignal.timeout(5000) });
    const data = await res.json();
    return {
      vpnLikely: Boolean(data.proxy),
      hostingLikely: Boolean(data.hosting),
      mobileLikely: Boolean(data.mobile),
      isp: data.isp || null,
      reverse: data.reverse || null,
    };
  } catch (e) {
    return null;
  }
}, 5 * 60 * 1000);

// Какой из наших контейнеров обязан слушать этот порт. 4455 (управление OBS) сюда не
// входит намеренно: OBS — обычная программа на хосте, а не наш контейнер, для него
// локальную сторону проверяет hostPortListening() ниже.
const PORT_OWNERS = {
  '5000/udp': 'srtla-rec',
  '5000/tcp': TELEMETRY_CONTAINER,
  '10080/udp': 'srs',
  '1935/tcp': 'srs',
  '8080/tcp': 'srs',
};

// Локальная сторона вопроса «почему порт закрыт»: прежде чем отправлять человека
// крутить роутер, стоит убедиться, что на этой машине вообще есть кому отвечать.
// Самые частые причины закрытого порта не имеют к роутеру никакого отношения —
// контейнер остановлен, удалён, крутится в рестарт-цикле или не смог занять порт
// на хосте (его держит другая программа, либо он попал в зарезервированный
// Windows/Hyper-V диапазон — как раз про 5000 это классика).
async function containerPortState(port, proto) {
  const spec = `${port}/${proto}`;
  const owner = PORT_OWNERS[spec];
  if (!owner) return null;
  try {
    const info = await docker.getContainer(owner).inspect();
    const bindings = (info.HostConfig && info.HostConfig.PortBindings) || {};
    return {
      container: owner,
      found: true,
      running: Boolean(info.State.Running),
      state: info.State.Status,
      restartCount: info.RestartCount || 0,
      exitCode: info.State.ExitCode,
      // Сюда Docker кладёт причину, по которой контейнер не смог стартовать —
      // в частности "Bind for 0.0.0.0:5000 failed: port is already allocated" и
      // виндовое "An attempt was made to access a socket in a way forbidden by
      // its access permissions" (порт попал в зарезервированный диапазон).
      error: info.State.Error || '',
      // Контейнер может быть жив и слушать порт у себя внутри, но не отдавать его
      // наружу — так бывает после ручного docker run/старого контейнера, созданного
      // без -p. Снаружи это неотличимо от закрытого роутера, а лечится совсем иначе.
      published: Array.isArray(bindings[spec]) && bindings[spec].length > 0,
    };
  } catch (e) {
    if (e.statusCode === 404) {
      return { container: owner, found: false, running: false, published: false };
    }
    return { container: owner, dockerError: e.message };
  }
}

// Дозвон контейнер → хост на тот же порт. Отвечает на вопрос «сервис слушает на этой
// машине?» отдельно от вопроса «пускают ли до него снаружи» — а именно на стыке этих
// двух вопросов и живёт половина причин. host.docker.internal — тот же спецхост, через
// который панель ходит в OBS (см. ensureObsConnected). Только TCP: UDP так не проверить,
// на UDP-порт никто не обязан отвечать.
function dialTcp(host, port, timeoutMs = 1500) {
  return new Promise((resolve) => {
    const socket = new net.Socket();
    let settled = false;
    const finish = (value) => {
      if (settled) return;
      settled = true;
      socket.destroy();
      resolve(value);
    };
    socket.setTimeout(timeoutMs);
    socket.once('connect', () => finish(true));
    socket.once('timeout', () => finish(null)); // локальный коннект не должен «висеть» — считаем неизвестным
    socket.once('error', (e) => finish(e.code === 'ECONNREFUSED' ? false : e.code === 'ENOTFOUND' || e.code === 'EAI_AGAIN' ? 'no-host' : null));
    socket.connect(port, host);
  });
}

// 127.0.0.1 указывает на хост, только когда мы НЕ в контейнере (панель запущена
// прямо на Windows через `node server.js`, см. цикл разработки в CLAUDE.md). Внутри
// контейнера это сам контейнер, и его ECONNREFUSED соврал бы «сервис не слушает» —
// а это готовый неверный диагноз, который увёл бы человека чинить не то. Поэтому
// на обычном Linux-движке Docker (где нет host.docker.internal) честно отвечаем
// «не знаю», а не выдумываем.
const INSIDE_CONTAINER = fs.existsSync('/.dockerenv');

async function hostPortListening(port, proto) {
  if (proto !== 'tcp') return null;
  return portListening(port, { bindIp: BIND_IP, insideContainer: INSIDE_CONTAINER, dial: dialTcp });
}

// Адрес роутера берём точный, с хоста (GATEWAY_IPS, см. get-gateway-ips.ps1): угадывать
// его нельзя, у одного 192.168.1.1, у другого 192.168.0.1, 192.168.31.1 или 10.0.0.1.
// Догадка «последний октет → 1» остаётся только фолбэком для старого start.bat, который
// GATEWAY_IPS ещё не передаёт, и помечается флагом — чтобы в тексте не утверждать лишнего.
function guessGatewayIp(lanIp) {
  const m = /^(\d+\.\d+\.\d+)\.\d+$/.exec(lanIp || '');
  return m ? `${m[1]}.1` : null;
}

// По какой схеме открывается веб-морда роутера: часть отдаёт только https, часть только
// http, кто-то держит её на 8080. Дать заведомо мёртвую ссылку хуже, чем не дать никакой,
// поэтому проверяем дозвоном — панель дотягивается до роутера через NAT хоста, так что
// проверка честная. Таймаут короткий: роутер в одном сегменте, отвечает мгновенно.
// Пустая строка (а не null) на «веб-морды не нашли» — намеренно: memoizeAsync не кэширует
// null/undefined, и отрицательный результат переспрашивался бы на каждой проверке порта.
const gatewayWebUrl = memoizeAsync(async (ip) => {
  if (!ip) return '';
  for (const [port, scheme] of [[80, 'http'], [443, 'https'], [8080, 'http']]) {
    if ((await dialTcp(ip, port, 700)) === true) return `${scheme}://${ip}${port === 80 || port === 443 ? '' : `:${port}`}`;
  }
  return '';
}, 60 * 1000);

// Что карточка «Сейчас» помнит между запусками панели — рядом с запасом настроек OBS.
const memory = createMemory(path.join(process.env.DATA_DIR || '/data', 'now.json'));

const ipList = (value) => (value || '').split(',').map((s) => s.trim()).filter(Boolean);
const outside = createOutside({
  storedIps: ipList(process.env.HOST_IPS),
  lanIp: ipList(process.env.LAN_IPS)[0] || null,
  behindVpn: BEHIND_VPN,
  isPrivate: isPrivateIp,
  publicIp: () => fetchPublicIp(),
  reputation: ipReputation,
  memory,
});

// Последние пробы порта 5000: ими же пользуется карточка «Сейчас» (now.js).
const lastProbes = new Map();
function rememberProbe(answer) {
  lastProbes.set(`${answer.port}/${answer.proto}`, { ...answer, at: Date.now() });
  return answer;
}
const probeOf = (spec) => {
  const probe = lastProbes.get(spec);
  return probe ? { ...probe, agoMs: Date.now() - probe.at } : null;
};

// --- Достижимость порта снаружи -------------------------------------------
// Каждый запрос дёргает check-host.net и ждёт его до ~9с (6 опросов по 1.5с) —
// нормальная страница разом шлёт шесть (checkPort() по всем PORTS_TO_CHECK),
// но ничего не мешает клиенту наспамить параллельных запросов и подвесить сервер
// пачкой висящих промисов (или получить у check-host.net бан за flood). Лимит —
// не по времени (это ломало бы штатный параллельный чек трёх портов), а по числу
// одновременных проверок с одного IP.

const reachabilityInFlight = new Map();
const MAX_CONCURRENT_REACHABILITY_PER_IP = 8;

app.get('/api/reachability', async (req, res) => {
  const port = Number(req.query.port) || 5000;
  const proto = req.query.proto === 'tcp' ? 'tcp' : 'udp';

  const clientIp = req.ip;
  const inFlight = reachabilityInFlight.get(clientIp) || 0;
  if (inFlight >= MAX_CONCURRENT_REACHABILITY_PER_IP) {
    return res.status(429).json({ error: 'слишком много одновременных проверок — подожди немного' });
  }
  reachabilityInFlight.set(clientIp, inFlight + 1);
  res.on('finish', () => {
    const left = (reachabilityInFlight.get(clientIp) || 1) - 1;
    if (left <= 0) reachabilityInFlight.delete(clientIp);
    else reachabilityInFlight.set(clientIp, left);
  });

  const localIps = (process.env.HOST_IPS || '').split(',').map((s) => s.trim()).filter(Boolean);
  const localIp = localIps[0];
  // LAN-адрес этой машины — отдельно от HOST_IPS (start.bat кладёт туда ПУБЛИЧНЫЙ адрес,
  // если его удалось узнать, см. комментарий про natLikely ниже). Нужен и для вывода
  // "между тобой и интернетом есть роутер", и для инструкции по пробросу: в правило
  // роутера вписывается именно LAN-адрес, а не публичный.
  const lanIps = (process.env.LAN_IPS || '').split(',').map((s) => s.trim()).filter(Boolean);
  if (!localIp) {
    return res.status(502).json({ error: 'HOST_IPS не задан — запусти ярлык «Запустить трансляцию»' });
  }

  // Для инструкции по роутеру нужен именно приватный адрес, поэтому он и предпочитается;
  // но собственный адрес машины важен и тогда, когда он публичный (сервер на VPS) — по
  // нему видно обратное: NAT'а нет вовсе, значит и пробрасывать нечего, вся оборона на
  // самой машине. Поэтому lanIp — «свой адрес» вообще, а natLikely ниже смотрит, приватный ли он.
  const lanIp = lanIps.find(isPrivateIp) || lanIps[0] || (isPrivateIp(localIp) ? localIp : null);
  const gatewayIps = (process.env.GATEWAY_IPS || '').split(',').map((s) => s.trim()).filter(Boolean);
  const gatewayIp = gatewayIps[0] || guessGatewayIp(lanIp);
  const gatewayGuessed = !gatewayIps[0] && Boolean(gatewayIp);

  // Локальная сторона — считаем всегда, даже если внешняя проверка потом упадёт:
  // "контейнер не запущен" видно и без check-host.net, и это готовый ответ на
  // вопрос "почему закрыт", который не нужно искать в роутере.
  const [container, hostListening, gatewayUrl] = await Promise.all([
    containerPortState(port, proto).catch((e) => ({ dockerError: e.message })),
    hostPortListening(port, proto).catch(() => null),
    gatewayWebUrl(gatewayIp).catch(() => ''),
  ]);
  const local = { ...(container || {}), hostListening };

  // Проверяем внешний (публичный) адрес, а не localIp: если тот приватный (ipify не ответил при
  // запуске), проба по нему всегда говорила бы «закрыт». И ровно тот, что стоит в коде для
  // телефона: свежий, если провайдер его сменил, а при включённом позже VPN — прежний (outside.js).
  // ipChanged — адрес сменился сам; VPN сюда не входит, у него свой признак.
  const seen = await outside.facts();
  const { address: targetIp, fresh: freshPublicIp, changed: ipChanged } = seen;
  if (!targetIp || isPrivateIp(targetIp)) {
    return res.status(502).json({ localIp, localIps, lanIps, local, error: 'Не удалось узнать внешний IP — проверь интернет' });
  }

  // "Между этой машиной и интернетом есть NAT" — прежняя проверка isPrivateIp(localIp)
  // в самом частом случае давала ЛОЖЬ: у домашнего пользователя start.bat кладёт в
  // HOST_IPS публичный адрес (ipify спрашивается первым), приватным localIp не был
  // почти никогда, natLikely молчал — и человеку за роутером панель советовала
  // "выключи антивирус" вместо единственно нужного проброса порта. Теперь смотрим на
  // реальный LAN-адрес: он приватный, а снаружи нас видно под другим — значит между
  // нами и интернетом кто-то есть.
  const natLikely = Boolean(lanIp) && isPrivateIp(lanIp) && lanIp !== targetIp;
  const { vpn: vpnLikely, hosting: hostingLikely, mobile: mobileLikely, isp, reverse } = seen;

  const facts = {
    targetIp, localIp, localIps, lanIp, lanIps, freshPublicIp, ipChanged,
    gatewayIp, gatewayGuessed, gatewayUrl,
    natLikely, vpnLikely, hostingLikely, mobileLikely, isp, reverse,
    port, proto, local,
  };

  try {
    const probe = await probePortExternally(targetIp, port, proto);
    // probePortExternally отдаёт { reachable, verdict, ... } — verdict уже сведён
    // к одному слову (open/refused/timeout/unreachable/mixed), его и кладём в лог.
    logger.log('panel', 'info',
      `проверка порта ${port}/${proto} на ${targetIp}: ${probe.verdict}` +
      `${natLikely ? ', похоже на NAT' : ''}${vpnLikely ? ', похоже на VPN' : ''}`);
    res.json(rememberProbe({ ...facts, ...probe }));
  } catch (e) {
    logger.log('panel', 'warn', `проверка порта ${port}/${proto} на ${targetIp} не удалась: ${e.message}`);
    // probe-silent — молчит проверочный сайт, а не порт: страница скажет об этом прямо.
    res.status(502).json(rememberProbe({ ...facts, error: e.message, code: 'probe-silent' }));
  }
});

// Ошибки в браузере панели — единственный класс поломок, которого сейчас не видно
// нигде: «у меня просто белая страница» не оставляет следа ни в docker logs, ни в
// логе панели. Маршрут за общей авторизацией (app.use(auth) выше).
let clientErrorsThisMinute = 0;
setInterval(() => { clientErrorsThisMinute = 0; }, 60 * 1000).unref();

app.post('/api/logs/client', (req, res) => {
  // Зацикленная ошибка в браузере (ошибка в обработчике ошибок) залила бы файл
  // за секунды — ограничиваем и по частоте, и по длине.
  if (clientErrorsThisMinute >= 20) return res.json({ ok: true, dropped: true });
  clientErrorsThisMinute += 1;
  const body = req.body || {};
  const message = String(body.message || '').slice(0, 2000).replace(/\s+/g, ' ');
  const where = String(body.url || '').slice(0, 200);
  const stack = String(body.stack || '').slice(0, 2000).replace(/\s+/g, ' ');
  if (message) logger.log('ui', 'error', `${message}${where ? ` @ ${where}` : ''}${stack ? ` | ${stack}` : ''}`);
  res.json({ ok: true });
});

// Выгрузка всего, что нужно постороннему человеку, чтобы понять, почему у
// пользователя не работает. Один .txt, а не zip: не нужна новая зависимость,
// а текстовый файл проще переслать в мессенджер и открыть чем угодно.
// Имена именно контейнеров, а не сервисов compose: у панели container_name
// stream-panel, и по 'panel' docker её не находит.
const BUNDLE_SERVICES = ['srs', 'srtla-rec', 'stream-panel', TELEMETRY_CONTAINER, 'overlay', CAPTIONS_CONTAINER];

// Пароль панели и токен статистики в выгрузку попасть не должны — файл пересылают
// посторонним. Показываем только сам факт, что значение задано.
const shown = (value) => (value ? '(задан)' : '(пусто)');

// Без follow докер отдаёт лог одним буфером, а не потоком, и demuxStream к нему
// не применить. Кадры при этом те же: 8 байт заголовка (номер потока + длина),
// затем данные. Без разбора заголовков в текст лезут управляющие символы.
function demuxDockerBuffer(buf) {
  const out = [];
  let i = 0;
  while (i + 8 <= buf.length) {
    const len = buf.readUInt32BE(i + 4);
    if (len <= 0 || i + 8 + len > buf.length) break;
    out.push(buf.slice(i + 8, i + 8 + len).toString('utf8'));
    i += 8 + len;
  }
  // Контейнер, запущенный с TTY, отдаёт поток вообще без заголовков — тогда как есть.
  return out.length ? out.join('') : buf.toString('utf8');
}

async function bundleHeader() {
  const lines = [];
  lines.push('=== Bondcast — выгрузка логов ===');
  lines.push(`Собрано: ${new Date(Date.now() + (Number(process.env.TZ_OFFSET_MIN) || 0) * 60000).toISOString().replace('T', ' ').slice(0, 19)} (местное время хоста)`);
  try {
    lines.push(`Версия установки: ${fs.readFileSync('/build-context/VERSION', 'utf8').trim()}`);
  } catch (e) {
    lines.push('Версия установки: неизвестна (файл VERSION не смонтирован)');
  }
  try {
    const v = await docker.version();
    // Platform.Name — «Docker Desktop 4.x»: у Docker Desktop порт пробрасывает его
    // собственная программа на Windows, и её поведение зависит от этой версии.
    const platform = v.Platform && v.Platform.Name ? `, ${v.Platform.Name}` : '';
    lines.push(`Docker: ${v.Version} (API ${v.ApiVersion}, ${v.Os}/${v.Arch}${platform})`);
  } catch (e) {
    lines.push(`Docker: недоступен — ${e.message}`);
  }
  lines.push(`HOST_IPS: ${process.env.HOST_IPS || '(пусто)'}`);
  lines.push(`LAN_IPS: ${process.env.LAN_IPS || '(пусто)'}`);
  lines.push(`GATEWAY_IPS: ${process.env.GATEWAY_IPS || '(пусто)'}`);
  lines.push(`BIND_IP: ${BIND_IP}${BEHIND_VPN ? ' (на компьютере включён VPN)' : ''}`);
  lines.push(`PANEL_USER: ${shown(process.env.PANEL_USER)}  PANEL_PASS: ${shown(process.env.PANEL_PASS)}  NOALBS_STATS_TOKEN: ${shown(process.env.NOALBS_STATS_TOKEN)}`);
  lines.push('');
  lines.push('--- Контейнеры ---');
  for (const name of BUNDLE_SERVICES) {
    try {
      const info = await docker.getContainer(name).inspect();
      lines.push(`${name}: ${info.State.Status}, запущен ${info.State.StartedAt}, перезапусков ${info.RestartCount}`);
    } catch (e) {
      lines.push(`${name}: не найден`);
    }
  }
  lines.push('');
  lines.push('--- Приём SRT за последние минуты ---');
  const publishers = srtHealth.snapshot();
  if (!publishers.length) lines.push('издателей не было');
  for (const p of publishers) {
    const verdict = p.state === 'limited'
      ? `потолок ≈${p.ceilingMbps.toFixed(2)} Мбит/с, совет кодеру до ${p.suggestKbps} кбит/с`
      : p.state === 'dropping' ? 'пакеты опаздывают' : 'в порядке';
    lines.push(`[${p.cid}] ${verdict}; интервалов ${p.intervals}, принято ${p.recv}, потеряно ${p.loss}, повторов ${p.retrans}, выброшено ${p.drop}`);
  }
  lines.push(`Замер сети: ${lastNetcheckResult ? describeNetcheck(lastNetcheckResult) : 'не запускался'}`);
  try {
    // Счётчики UDP внутри SRS с момента его запуска: RcvbufErrors > 0 — пакеты
    // дошли до контейнера и не влезли в буфер приёма.
    const udp = (await execText('srs', ['cat', '/proc/net/snmp'])).split('\n').filter((row) => row.startsWith('Udp:'));
    lines.push(...udp.map((row) => `SRS ${row.trim()}`));
  } catch (e) {
    lines.push(`SRS Udp: недоступно — ${e.message}`);
  }
  return lines.join('\n');
}

app.get('/api/logs/bundle', async (req, res) => {
  // Сводку про накопленные повторы выталкиваем прямо сейчас, иначе последние
  // события эфира не попадут в файл, который человек скачивает именно из-за них.
  logger.flush();

  const parts = [];
  try {
    parts.push(await bundleHeader());
  } catch (e) {
    parts.push(`=== Bondcast — выгрузка логов ===\nШапку собрать не удалось: ${e.message}`);
  }

  for (const file of logger.readFiles()) {
    parts.push(`\n\n=== ${file.name} ===\n${file.content}`);
  }

  // Хвосты напрямую из docker — страховка: панель могла стартовать позже сервисов
  // или коллектор мог отвалиться, и тогда в нашем файле нужных строк просто нет.
  for (const name of BUNDLE_SERVICES) {
    try {
      const raw = await docker.getContainer(name).logs({ stdout: true, stderr: true, tail: 500, timestamps: false });
      parts.push(`\n\n=== docker logs ${name} (последние 500 строк) ===\n${demuxDockerBuffer(raw)}`);
    } catch (e) {
      parts.push(`\n\n=== docker logs ${name} ===\nнедоступно: ${e.message}`);
    }
  }

  const stamp = new Date(Date.now() + (Number(process.env.TZ_OFFSET_MIN) || 0) * 60000)
    .toISOString().slice(0, 16).replace('T', '-').replace(':', '');
  res.set('Content-Type', 'text/plain; charset=utf-8');
  // Имя файла латиницей: русские буквы в Content-Disposition требуют RFC 5987,
  // и часть мессенджеров всё равно ломает такое имя при пересылке.
  res.set('Content-Disposition', `attachment; filename="bondcast-logs-${stamp}.txt"`);
  res.send(parts.join(''));
  logger.log('panel', 'info', 'логи выгружены в файл');
});

// Живой лог для вкладки «Диагностика». Читаем из кольцевого буфера, а не из
// файла: файл ротируется и может быть недоступен, а буфер есть всегда.
app.get('/api/logs/stream', (req, res) => {
  res.set({
    'Content-Type': 'text/event-stream',
    'Cache-Control': 'no-cache',
    Connection: 'keep-alive',
  });
  res.flushHeaders();

  for (const line of logger.tail(500)) res.write(`data: ${line}\n\n`);

  const onLine = (line) => res.write(`data: ${line}\n\n`);
  logger.subscribe(onLine);

  // Тот же приём, что у /api/containers/:name/logs ниже — прокси и браузеры
  // рвут молчащее SSE-соединение.
  const keepAlive = setInterval(() => res.write(':keep-alive\n\n'), 15000);

  req.on('close', () => {
    clearInterval(keepAlive);
    logger.unsubscribe(onLine);
  });
});

app.get('/api/status', async (req, res) => {
  const results = await Promise.all(
    ALLOWED.map(async (name) => {
      try {
        const info = await docker.getContainer(name).inspect();
        return {
          name,
          found: true,
          running: info.State.Running,
          state: info.State.Status,
          startedAt: info.State.Running ? info.State.StartedAt : null,
        };
      } catch (e) {
        return { name, found: false, running: false, state: 'not_found', startedAt: null };
      }
    })
  );
  res.json(results);
});

// Привязка к адресу сетевой карты (BIND_IP) отваливается, когда компьютер получил другой адрес.
const startError = (e) => (BEHIND_VPN && /bind|requested address|not available/i.test(e.message)
  ? `адрес компьютера изменился (был ${BIND_IP}) — запусти ярлык «Запустить трансляцию» заново`
  : e.message);

async function startContainer(name) {
  await docker.getContainer(name).start();
  logger.log('panel', 'info', `запуск контейнера ${name}: ок`);
  keeper.noteHuman(name, false);
  if (name === 'srs') await resyncSrtlaRec();
}

app.post('/api/containers/:name/start', checkAllowed, async (req, res) => {
  try {
    await startContainer(req.params.name);
    res.json({ ok: true });
  } catch (e) {
    logger.log('panel', 'error', `запуск контейнера ${req.params.name}: ${e.message}`);
    res.status(500).json({ error: startError(e) });
  }
});

async function recreateContainer(name) {
  await ensureNetwork();
  const container = await docker.createContainer(SPECS[name]);
  await container.start();
  logger.log('panel', 'info', `пересоздание контейнера ${name}: ок`);
  keeper.noteHuman(name, false);
  if (name === 'srs') await resyncSrtlaRec();
}

app.post('/api/containers/:name/recreate', checkAllowed, async (req, res) => {
  const name = req.params.name;
  if (!PROJECT_ROOT) {
    logger.log('panel', 'error', 'пересоздание невозможно: PROJECT_ROOT не задан');
    return res.status(500).json({ error: 'PROJECT_ROOT не задан — запусти ярлык «Запустить трансляцию», а не docker вручную' });
  }
  try {
    try {
      await docker.getContainer(name).inspect();
      return res.status(409).json({ error: `контейнер "${name}" уже существует, используй start` });
    } catch (e) {
      if (e.statusCode !== 404) throw e;
    }

    await recreateContainer(name);
    res.json({ ok: true });
  } catch (e) {
    logger.log('panel', 'error', `пересоздание контейнера ${name}: ${e.message}`);
    res.status(500).json({ error: startError(e) });
  }
});

app.post('/api/containers/:name/stop', checkAllowed, async (req, res) => {
  try {
    await docker.getContainer(req.params.name).stop();
    keeper.noteHuman(req.params.name, true); // человек решил сам — поднимать за него нельзя
    logger.log('panel', 'info', `остановка контейнера ${req.params.name}: ок`);
    res.json({ ok: true });
  } catch (e) {
    logger.log('panel', 'error', `остановка контейнера ${req.params.name}: ${e.message}`);
    res.status(500).json({ error: e.message });
  }
});

app.get('/api/containers/:name/logs', checkLoggable, async (req, res) => {
  res.set({
    'Content-Type': 'text/event-stream',
    'Cache-Control': 'no-cache',
    Connection: 'keep-alive',
  });
  res.flushHeaders();

  const container = docker.getContainer(req.params.name);
  let logStream;
  try {
    logStream = await container.logs({ follow: true, stdout: true, stderr: true, tail: 200 });
  } catch (e) {
    res.write(`event: error\ndata: ${e.message}\n\n`);
    return res.end();
  }

  const send = (chunk) => {
    chunk
      .toString('utf8')
      .split(/\r?\n/)
      .filter(Boolean)
      .forEach((line) => res.write(`data: ${line}\n\n`));
  };

  const stdout = new PassThrough();
  const stderr = new PassThrough();
  docker.modem.demuxStream(logStream, stdout, stderr);
  stdout.on('data', send);
  stderr.on('data', send);

  const keepAlive = setInterval(() => res.write(':keep-alive\n\n'), 15000);

  // srs/srtla-rec живут долго (restart: unless-stopped) и это раньше не бросалось в
  // глаза, но у asr-worker/asr-enroll контейнер реально останавливается и удаляется —
  // без этого SSE-соединение просто зависало бы открытым (только keep-alive) навсегда.
  logStream.on('end', () => {
    clearInterval(keepAlive);
    res.end();
  });

  req.on('close', () => {
    clearInterval(keepAlive);
    logStream.destroy();
  });
});

// --- Стримы (SRS) ---------------------------------------------------------
// Имя стрима генерируется на телефоне заново на каждой сессии стрима — панель
// не может его знать заранее, поэтому спрашивает сам SRS, что сейчас реально
// публикуется. Панель в той же bondcast-net сети, что и srs — резолвит по
// имени контейнера, порт 1985 (SRS HTTP API) наружу пробрасывать не нужно.
// Служебный поток улучшения картинки (<стрим>_enh) — не отдельный эфир: ни в
// списках панели, ни для «Заглушки при обрыве» его не существует. Видит его только
// enhanceTick (через includeEnhanced).
async function getActiveSrsStreams({ includeEnhanced = false } = {}) {
  const all = await fetchSrsStreams();
  return includeEnhanced ? all : all.filter((s) => !isEnhancedName(s.name));
}

async function fetchSrsStreams() {
  const srsRes = await fetch('http://srs:1985/api/v1/streams/');
  const data = await srsRes.json();
  return (data.streams || [])
    .filter((s) => s.publish && s.publish.active)
    .map((s) => ({
      name: s.name,
      // Идентификатор издателя: под ним же SRS пишет в лог статистику приёма SRT.
      cid: (s.publish && s.publish.cid) || null,
      video: s.video || null,
      audio: s.audio || null,
      kbpsRecv30s: (s.kbps && s.kbps.recv_30s) ?? null,
      // send_30s — то, что SRS суммарно раздаёт ВСЕМ смотрящим этот поток разом
      // (не только превью в панели) — recv/send_bytes аналогично, с начала стрима.
      // Сырые как есть из SRS, без пересчёта в МБ/Мбит — этим занимается фронт
      // (formatKbps/formatBytes в app.js), чтобы не дублировать округление в двух местах.
      kbpsSend30s: (s.kbps && s.kbps.send_30s) ?? null,
      recvBytes: s.recv_bytes ?? null,
      sendBytes: s.send_bytes ?? null,
    }));
}

app.get('/api/streams', async (req, res) => {
  try {
    const streams = await getActiveSrsStreams();
    res.json({
      streams: streams.map((s) => ({
        ...s,
        liveSinceMs: streamFirstSeenAt.get(s.name) || null,
        // null — приём в порядке либо поток пришёл не по SRT (у RTMP такой статистики нет).
        srtHealth: s.cid ? srtHealth.verdictFor(s.cid) : null,
      })),
      // Состояние замера сети едет тем же опросом: страница показывает его под эфирами.
      netcheck: netcheckView(),
    });
  } catch (e) {
    res.status(502).json({ error: `не удалось спросить SRS: ${e.message}` });
  }
});

// Команда внутри контейнера, вывод текстом. Нужна замеру сети: счётчики приёма
// лежат в /proc контейнера SRS, снаружи их не прочитать.
async function execText(name, cmd, timeoutMs = 4000) {
  const exec = await docker.getContainer(name).exec({ Cmd: cmd, AttachStdout: true, AttachStderr: true });
  const stream = await exec.start({});
  return new Promise((resolve, reject) => {
    const out = new PassThrough();
    const chunks = [];
    out.on('data', (chunk) => chunks.push(chunk));
    docker.modem.demuxStream(stream, out, new PassThrough());
    const timer = setTimeout(() => {
      stream.destroy();
      reject(new Error('контейнер не ответил'));
    }, timeoutMs);
    stream.on('end', () => {
      clearTimeout(timer);
      resolve(Buffer.concat(chunks).toString('utf8'));
    });
    stream.on('error', (e) => {
      clearTimeout(timer);
      reject(e);
    });
  });
}

// null — счётчики снять не удалось; замер тогда честно скажет об этом сам.
async function sampleSrsContainer() {
  try {
    return parseContainerSample(await execText('srs', ['cat', '/proc/net/dev', '/proc/net/snmp']), Date.now());
  } catch (e) {
    logger.log('panel', 'warn', `замер сети: счётчики SRS не снялись — ${e.message}`);
    return null;
  }
}

// Итог замера одной строкой — в лог панели, чтобы он попал и в выгрузку.
function describeNetcheck(r) {
  if (r.verdict === 'error') return `не удался — ${r.reason}`;
  const numbers = `в карту «${r.adapter}» ${r.hostMbps.toFixed(2)} Мбит/с, до SRS ${r.containerMbps.toFixed(2)} Мбит/с` +
    `, потеряно ${r.lostMbps == null ? '?' : r.lostMbps.toFixed(2)} Мбит/с` +
    `, UDP ${r.hostUdpPps == null ? '?' : Math.round(r.hostUdpPps)} → ${Math.round(r.containerUdpPps)} пакетов/с` +
    `, отброшено Windows ${r.hostDiscarded}, буфером SRS ${r.containerBufferDrops}, за ${r.seconds} с`;
  const verdicts = {
    'before-pc': 'потери до этого компьютера',
    'inside-pc': 'потери на этом компьютере',
    'server-busy': 'SRS не успевает читать пакеты',
    bypass: 'поток идёт к SRS изнутри компьютера, мимо сетевой карты',
    'enhance-on': 'мешает включённое улучшение картинки',
    unclear: 'недостача есть, но чья — не разобрать',
    'too-small': 'потерь слишком мало для замера',
    'no-loss': 'за время замера потерь не было',
    'no-stream': 'за время замера эфира не было',
  };
  return `${verdicts[r.verdict] || r.verdict} (${numbers})`;
}

app.post('/api/netcheck/start', (req, res) => {
  expireNetcheck();
  // Замер уже идёт — второй запуск сбил бы его окно.
  if (netcheck.status === 'measuring' || netcheck.status === 'finishing') {
    return res.status(409).json({ error: 'замер уже идёт' });
  }
  netcheck = { status: 'waiting', startedAt: Date.now() };
  res.json({ ok: true });
});

app.get('/api/netcheck', (req, res) => {
  res.json(netcheckView());
});

app.get('/api/update/status', (req, res) => {
  const currentVersion = readCurrentVersion();
  const latestVersion = latestVersionCache.version;
  res.json({
    currentVersion,
    latestVersion,
    note: latestVersionCache.note,
    updateAvailable: Boolean(latestVersion) && isVersionNewer(latestVersion, currentVersion),
    checkedAt: latestVersionCache.checkedAt,
  });
});

// bootId меняется с каждым запуском панели. Страница запоминает его в начале
// обновления и перезагружается, как только увидит другой: значит, панель уже
// пересобрана и поднялась новая (см. pollUpdateProgress в app.js). По номеру версии
// так не понять — VERSION установщик меняет сразу, ещё при старой панели.
const BOOT_ID = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;

app.get('/api/update/progress', (req, res) => {
  res.json({ ...updateProgress, bootId: BOOT_ID });
});

// --- OBS: время жизни стримов + «Умный переключатель сцен» ------------------
// SRS не отдаёт метку начала публикации в своём API — считаем сами: monitorTick()
// ниже опрашивает раз в 2с и запоминает момент первого появления имени в списке
// активных, стирает при исчезновении. Сайдбар "Стримы на сервере" читает это
// через liveSinceMs выше; тот же тик кормит и переключатель сцен ниже.
const streamFirstSeenAt = new Map();
let lastStreams = [];
const air = createAir(); // то же, но с обрывами и концом эфира — для карточки «Сейчас»

// Панель сидит в Docker-сети, OBS — нативно на хосте (не в контейнере). Раньше
// подключались через HOST_IPS[0]:4455 — тот же адрес, что показываем для
// подключения телефона — но это обычно публичный WAN IP (start.bat спрашивает
// его первым через api.ipify.org). Соединение из контейнера на собственный
// публичный IP требует NAT hairpin/loopback на роутере — на практике роутер
// его не поддерживает и молча рубит соединение (ECONNREFUSED), даже когда OBS
// реально слушает локально и порт 4455 подтверждённо проброшен снаружи.
//
// host.docker.internal — спецхост Docker Desktop для связи контейнер → хост,
// не зависит от роутера/порт-форвардинга/HOST_IPS. 127.0.0.1 — фолбэк на случай
// локального запуска `node server.js` прямо на Windows без контейнера (см.
// CLAUDE.md, цикл разработки панели). OBS_HOSTS/OBS_PORT — для проверок рядом с
// настоящим OBS. Пароль и состояние связи — obs-link.js.
const obs = new OBSWebSocket();
const obsLink = createObsLink({
  obs,
  logger,
  dataDir: process.env.DATA_DIR || '/data',
  hosts: (process.env.OBS_HOSTS || 'host.docker.internal,127.0.0.1').split(','),
  port: Number(process.env.OBS_PORT) || 4455,
});
const ensureObsConnected = () => obsLink.ensure();
mountObsLink(app, obsLink);

const obsCall = createObsCall({ obs, link: obsLink }); // предел ожидания — в obs-call.js
const obsRemote = createObsRemote({ obsCall, link: obsLink, logger });

const sceneSwitcher = createSceneSwitcher({ obsCall, logger });

// «Картинка для зрителей» (obs-picture.js): проверка OBS и правки по кнопке. Запас прежних
// настроек — в /data, папка профилей OBS — в /obs-profiles (docker-compose.yml).
const obsPicture = createObsPicture({
  obsCall,
  logger,
  statePath: path.join(process.env.DATA_DIR || '/data', 'obs-picture.json'),
  encoderFile: createEncoderFile({ dir: process.env.OBS_PROFILES_DIR || '/obs-profiles' }),
  getStreams: () => getActiveSrsStreams({ includeEnhanced: true }),
  getFallbackScene: () => sceneSwitcher.state.fallbackScene,
  measureFps: (name) => measureFps(`http://srs:8080/live/${name}.flv`),
  measureUplink,
});
mountObsPicture(app, obsPicture);

// Общий поллинг раз в 2с: обновляет streamFirstSeenAt (аптайм для сайдбара) и,
// если включён переключатель сцен, следит за пропаданием/появлением именно того
// стрима, который выбран в его настройках — переключает через delaySec после
// пропажи (короткая просадка сама отменяет ещё не сработавший таймер) и
// возвращает прежнюю сцену, как только сигнал придёт снова.
async function monitorTick() {
  let allStreams;
  try {
    allStreams = await getActiveSrsStreams({ includeEnhanced: true });
  } catch (e) {
    return; // сеть/SRS моргнули — не считаем это "стрим пропал", просто пропускаем тик
  }
  const streams = allStreams.filter((s) => !isEnhancedName(s.name));
  telemetry.noteStreams(streams);
  air.note(streams);
  lastStreams = streams;
  stageShot.tick(); // не await — кадр снимается сам по себе
  enhanceTick(allStreams); // не await — OBS может отвечать долго, тик не держим

  // monitorTick крутится раз в 2 секунды — логируем только переходы, а не каждый тик.
  const liveNames = new Set(streams.map((s) => s.name));
  for (const name of liveNames) {
    if (!streamFirstSeenAt.has(name)) {
      streamFirstSeenAt.set(name, Date.now());
      logger.log('panel', 'info', `в эфире появился поток "${name}"`);
    }
  }
  for (const name of [...streamFirstSeenAt.keys()]) {
    if (!liveNames.has(name)) {
      const sec = Math.round((Date.now() - streamFirstSeenAt.get(name)) / 1000);
      streamFirstSeenAt.delete(name);
      logger.log('panel', 'warn', `поток "${name}" пропал, был в эфире ${sec} с`);
    }
  }

  await sceneSwitcher.tick(streams);
}

setInterval(monitorTick, 2000);

// --- Карточка «Сейчас» (now.js) ----------------------------------------------
async function inspectPart(name) {
  try {
    const { State } = await docker.getContainer(name).inspect();
    return { found: true, running: State.Running, state: State.Status, startedAt: State.StartedAt, error: State.Error || '' };
  } catch (e) {
    return e.statusCode === 404 ? { found: false, running: false, state: 'not_found', error: '' } : { dockerError: e.message };
  }
}

const keeper = createKeeper({
  names: ALLOWED,
  inspect: inspectPart,
  start: startContainer,
  memory,
  isUpdating: () => !['idle', 'done', 'error'].includes(updateProgress.status),
  log: (level, message) => logger.log('panel', level, message),
});

const nowCard = createNow({
  air,
  keeper,
  outside,
  memory,
  obsCall,
  logger,
  feed: createPhoneFeed({
    overview: telemetry.overview,
    follow: telemetry.follow,
    hash: streamHash,
    onOutside: () => outside.noteProof().catch(() => {}),
  }),
  startServer: (name, found) => {
    if (found) return startContainer(name);
    if (!PROJECT_ROOT) throw new Error('Запусти ярлык «Запустить трансляцию»');
    return recreateContainer(name);
  },
  receiver: () => receiver.state(),
  camera: (name) => obsCamera.view(name), // создаётся ниже
  link: () => obsLink.view(),
  probes: () => ({ udp: probeOf('5000/udp'), tcp: probeOf('5000/tcp') }),
  srtHealth: (name) => {
    const stream = lastStreams.find((s) => s.name === name);
    return stream && stream.cid ? srtHealth.verdictFor(stream.cid) : null;
  },
  placeholder: () => (sceneSwitcher.state.state === 'switched' ? sceneSwitcher.state.watchStreamName : false),
  addresses: (seen) => {
    // Справка о внешнем адресе ещё идёт — верим тому, что узнал ярлык при запуске.
    if ([seen && seen.address, ...ipList(process.env.HOST_IPS)].some((ip) => ip && !isPrivateIp(ip))) return 'both';
    return ipList(process.env.LAN_IPS).length || ipList(process.env.HOST_IPS).length ? 'lan' : 'none';
  },
});
// Кадр эфира, на котором в окне награды выбирают место мема (stage-shot.js). Раньше карточки: от её запросов узнаёт имена.
const stageShot = createStageShot({
  file: path.join(process.env.DATA_DIR || '/data', 'stage-frame.jpg'), air, memory, logger, capture: createCapture({ ffmpeg: process.env.FFMPEG }),
});
stageShot.open();
mountStageShot(app, stageShot);
nowCard.mount(app);
setInterval(() => nowCard.tick().catch((e) => logger.log('panel', 'debug', `карточка «Сейчас»: ${e.message}`)), KEEPER_TICK_MS);

app.get('/api/obs/scenes', async (req, res) => {
  try {
    const { scenes } = await obsCall('GetSceneList');
    // OBS отдаёт сцены снизу вверх относительно списка в самом OBS — разворачиваем,
    // чтобы порядок в выпадающем списке совпадал с тем, что стример видит в OBS.
    res.json({ scenes: scenes.map((s) => s.sceneName).reverse() });
  } catch (e) {
    res.status(502).json({ error: e.message });
  }
});

app.get('/api/obs/scene-switcher', (req, res) => {
  res.json(sceneSwitcher.state);
});

app.post('/api/obs/scene-switcher', async (req, res) => {
  const body = req.body || {};
  const enabled = Boolean(body.enabled);
  // Настройки приходят и при выключенном тумблере (заглушку выбирают заранее) —
  // тогда кривое имя стрима просто не запоминаем, а не отвечаем ошибкой.
  const rawWatch = body.watchStreamName != null ? String(body.watchStreamName).trim() : '';
  const watchStreamName = enabled || STREAM_NAME_RE.test(rawWatch) ? rawWatch || null : null;
  const fallbackScene = body.fallbackScene != null ? String(body.fallbackScene).trim() || null : null;
  const rawDelay = Number(body.delaySec);
  const delaySec = Number.isFinite(rawDelay) ? Math.min(60, Math.max(0, rawDelay)) : sceneSwitcher.state.delaySec;
  const rawMinBitrate = Number(body.minBitrateKbps);
  const minBitrateKbps = Number.isFinite(rawMinBitrate) ? Math.min(50000, Math.max(0, Math.round(rawMinBitrate))) : sceneSwitcher.state.minBitrateKbps;

  if (enabled && (!watchStreamName || !STREAM_NAME_RE.test(watchStreamName))) {
    return res.status(400).json({ error: 'не выбран стрим для отслеживания' });
  }
  if (enabled && !fallbackScene) {
    return res.status(400).json({ error: 'не выбрана резервная сцена' });
  }

  // fallbackScene может быть значением, запомненным с прошлого раза, когда OBS ещё
  // был доступен (fallbackScene переживает выключение, см. applySettings в scene-switcher.js) —
  // без этой проверки включить "watching" можно вслепую, а обрыв WS вскрылся бы
  // только в момент реальной пропажи сигнала, когда переключать сцену уже поздно.
  if (enabled) {
    try {
      await ensureObsConnected();
    } catch (e) {
      return res.status(502).json({
        error: 'OBS не отвечает — включи в нём WebSocket-сервер',
        // Клиент (app.js) по этому коду показывает не просто текст ошибки, а
        // полную инструкцию (OBS_WEBSOCKET_HOWTO) прямо на месте, вместо
        // "смотри подсказку в другом сценарии".
        code: 'obs_unreachable',
      });
    }
  }

  res.json(await sceneSwitcher.applySettings({ enabled, watchStreamName, fallbackScene, delaySec, minBitrateKbps }));
});

// --- WS-статистика для NOALBS ----------------------------------------------
// NOALBS не умеет в SRS напрямую (нет такого типа stream server), зато у него
// есть generic-тип "WebSocket" для релеев — просто отдаём ему битрейт активного
// стрима в ожидаемом формате поверх уже существующего опроса SRS API.
// RTT SRS не отдаёт (нет такого поля в его HTTP API), поэтому шлём только bitrate —
// в NOALBS-конфиге switcher должен переключать сцены по битрейту, не по RTT.
const wss = new WebSocketServer({ noServer: true, path: '/ws-stats' });

wss.on('connection', (ws, req) => {
  const feed = new URL(req.url, 'http://localhost').searchParams.get('feed') || 'feed1';

  const interval = setInterval(async () => {
    try {
      const [stream] = await getActiveSrsStreams();
      ws.send(
        JSON.stringify({
          type: 'stats',
          timestamp: Date.now(),
          streamId: stream ? stream.name : null,
          feed,
          bitrate: stream ? stream.kbpsRecv30s ?? 0 : 0,
          packetLoss: 0,
          rtt: 0,
          connected: Boolean(stream),
        }),
      );
    } catch {
      // тихо пропускаем тик — NOALBS сам уйдёт в offline по staleTimeoutMs
    }
  }, 1000);

  ws.on('close', () => clearInterval(interval));
});

// --- Субтитры (asr-obs) ----------------------------------------------------
// Образ тяжёлый (CUDA + torch + модели, ~10ГБ) — не собирается на обычном
// старте (см. start.bat), а лениво, по кнопке в панели. Прогресс сборки живёт
// в памяти процесса (buildLog/buildEmitter) — переживает не больше одной
// сборки за раз, но это ок: сборка образа - штучная операция, не потоковые логи.
let buildStatus = 'idle'; // idle | building | done | error
let buildError = null;
let buildLog = [];
const buildEmitter = new EventEmitter();
const MAX_BUILD_LOG_LINES = 1000;

// Живой энроллмент голоса (см. /api/captions/enroll) — прогресс/итог живёт в
// памяти процесса так же, как buildStatus у сборки образа: это штучная
// операция на 15-20 секунд, не постоянный поток, переживать перезапуск панели ей
// незачем — единственный переживающий рестарт факт (сами голоса) лежит на
// диске (voices/voices.json + *.npy), читается заново при каждом /status.
let enrollStatus = 'idle'; // idle | running | done | error
let enrollError = null;
// Какой голос сейчас пишется (или только что дописался) — существующий id
// при перезаписи, null при первой записи нового (фронту нужно понимать, чей
// прогресс-бар/инпут имени показывать; настоящий id нового голоса он узнаёт
// из ответа POST /api/captions/enroll, здесь — на случай, если страницу
// обновили посреди записи и voiceId из ответа уже потерян).
let enrollVoiceId = null;

// Готовность asr-worker после (пере)подключения — контейнер "Running" сразу, но
// внутри ещё загружается модель GigaAM (~420МБ, минута+ без кэша — см. gigaam-cache
// volume выше) и только потом реально начинает слушать WS/распознавать. Раньше это
// было видно только через docker logs; теперь панель сама следит за логом контейнера
// и переключает индикатор, когда пайплайн реально стартовал.
let captionsReady = false;

async function watchCaptionsReadiness(container) {
  try {
    const logStream = await container.logs({ follow: true, stdout: true, stderr: true });
    const stdout = new PassThrough();
    const stderr = new PassThrough();
    docker.modem.demuxStream(logStream, stdout, stderr);
    const onData = (chunk) => {
      // "websockets.server ... listening" — pipeline() в main.py поднимает WS-сервер
      // одним из первых шагов ПОСЛЕ того, как все тяжёлые модели уже сконструированы
      // (GigaAmAsr.__init__ грузит/качает GigaAM синхронно) — надёжный маркер готовности.
      if (/websockets\.server[\s\S]*listening/.test(chunk.toString('utf8'))) {
        captionsReady = true;
        logStream.destroy();
      }
    };
    stdout.on('data', onData);
    stderr.on('data', onData);
  } catch (e) {
    // контейнер мог уже исчезнуть (быстрый disconnect сразу после connect) — не критично
  }
}

function pushBuildLine(line) {
  buildLog.push(line);
  if (buildLog.length > MAX_BUILD_LOG_LINES) buildLog.shift();
  buildEmitter.emit('line', line);
}

async function imageExists() {
  try {
    await docker.getImage(CAPTIONS_IMAGE).inspect();
    return true;
  } catch (e) {
    return false;
  }
}

function captionsSpec(streamName, asrModel) {
  // Голоса (список + пороги) больше не передаются через Env — asr-worker сам
  // следит за voices.json внутри смонтированной директории и подхватывает
  // правки живьём, без пересоздания контейнера.
  return {
    name: CAPTIONS_CONTAINER,
    Image: CAPTIONS_IMAGE,
    Env: [
      `ASR_OBS_SOURCE_URL=srt://srs:10080?streamid=live/${streamName}`,
      'ASR_OBS_CONFIG=/srv/config.yaml',
      `ASR_OBS_ASR_MODEL=${asrModel}`,
    ],
    ExposedPorts: { '8765/tcp': {} },
    HostConfig: {
      // В отличие от srs/srtla-rec: субтитры привязаны к конкретному стриму
      // текущей сессии — само-воскрешение после ребута Docker Desktop со
      // старым ASR_OBS_SOURCE_URL только запутает, не помогает.
      RestartPolicy: { Name: 'no' },
      PortBindings: { '8765/tcp': [{ HostPort: '8765' }] },
      Binds: [
        `${hostPath('asr-obs\\config.yaml')}:/srv/config.yaml:ro`,
        `${hostPath('asr-obs\\voices')}:/srv/voices:ro`,
        'hf-cache:/root/.cache/huggingface',
        // GigaAM кэширует свой чекпоинт сам (не через huggingface_hub) — без этого
        // тома ~420МБ модели качались заново на каждое подключение (см. progress
        // "N%|...MiB/s" в логах, о котором сообщил пользователь).
        'gigaam-cache:/root/.cache/gigaam',
      ],
      // dockerode говорит с Engine API напрямую, минуя docker-compose —
      // compose-синтаксис deploy.resources.reservations.devices тут не работает,
      // нужен «сырой» Engine API эквивалент того, во что compose его транслирует.
      DeviceRequests: [{ Driver: 'nvidia', Count: 1, Capabilities: [['gpu']] }],
      NetworkMode: NETWORK,
    },
  };
}

function enrollSpec(streamName, durationSec, voiceId) {
  return {
    name: ENROLL_CONTAINER,
    Image: CAPTIONS_IMAGE,
    Entrypoint: ['python3', '-m', 'app.live_enroll'],
    Cmd: [
      '--source-url', `srt://srs:10080?streamid=live/${streamName}`,
      '--duration', String(durationSec),
      '--out', `/srv/voices/${voiceId}.npy`,
    ],
    Env: ['ASR_OBS_CONFIG=/srv/config.yaml'],
    HostConfig: {
      RestartPolicy: { Name: 'no' },
      Binds: [
        `${hostPath('asr-obs\\config.yaml')}:/srv/config.yaml:ro`,
        // Не :ro — сюда пишем результат энроллмента (весь каталог голосов,
        // не отдельный файл — новому voiceId ещё нет соответствующего .npy
        // на диске, и это нормально, live_enroll.py создаёт его сам).
        `${hostPath('asr-obs\\voices')}:/srv/voices`,
        'hf-cache:/root/.cache/huggingface',
      ],
      DeviceRequests: [{ Driver: 'nvidia', Count: 1, Capabilities: [['gpu']] }],
      NetworkMode: NETWORK,
    },
  };
}

app.post('/api/captions/build', async (req, res) => {
  if (buildStatus === 'building') {
    return res.status(409).json({ error: 'сборка уже идёт' });
  }
  if (!PROJECT_ROOT) {
    return res.status(500).json({ error: 'PROJECT_ROOT не задан — запусти ярлык «Запустить трансляцию», а не docker вручную' });
  }

  buildStatus = 'building';
  buildError = null;
  buildLog = [];
  logger.log('panel', 'info', 'началась сборка образа субтитров');

  try {
    const stream = await docker.buildImage(
      { context: '/build-context/asr-obs', src: ['Dockerfile', 'requirements.txt', 'app', 'config.example.yaml'] },
      { t: CAPTIONS_IMAGE },
    );
    docker.modem.followProgress(
      stream,
      (err) => {
        buildStatus = err ? 'error' : 'done';
        buildError = err ? err.message : null;
        pushBuildLine(err ? `[ошибка сборки] ${err.message}` : '[сборка завершена]');
        buildEmitter.emit('done', { ok: !err });
      },
      (event) => {
        pushBuildLine(event.stream || event.status || JSON.stringify(event));
      },
    );
    res.json({ ok: true, status: buildStatus });
  } catch (e) {
    buildStatus = 'error';
    buildError = e.message;
    res.status(500).json({ error: e.message });
  }
});

app.get('/api/captions/build/logs', (req, res) => {
  res.set({ 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', Connection: 'keep-alive' });
  res.flushHeaders();

  // Догоняем уже накопленный лог (клиент мог подключиться после старта сборки),
  // дальше — только новые строки.
  buildLog.forEach((line) => res.write(`data: ${line}\n\n`));

  const onLine = (line) => res.write(`data: ${line}\n\n`);
  const onDone = ({ ok }) => res.write(`event: done\ndata: ${ok}\n\n`);
  buildEmitter.on('line', onLine);
  buildEmitter.on('done', onDone);

  const keepAlive = setInterval(() => res.write(':keep-alive\n\n'), 15000);
  req.on('close', () => {
    clearInterval(keepAlive);
    buildEmitter.off('line', onLine);
    buildEmitter.off('done', onDone);
  });
});

app.get('/api/captions/status', async (req, res) => {
  const hasImage = await imageExists();
  const localIps = (process.env.HOST_IPS || '').split(',').map((s) => s.trim()).filter(Boolean);
  const overlayHost = localIps[0] || 'localhost';
  // Имя/цвет каждого голоса больше не в URL — их резолвит живьём сам
  // asr-worker (см. speaker.py) и шлёт по WS, оверлей просто рендерит.
  // Ссылка меняется только от оформления (см. buildOverlayUrl во фронте).
  const overlayUrl = `http://${overlayHost}:${CAPTIONS_OVERLAY_PORT}/index.html`;
  const voices = readVoices().map((v) => ({ ...v, hasEmbedding: hasVoiceEmbedding(v.id) }));
  const common = {
    overlayUrl,
    imageExists: hasImage,
    buildStatus,
    buildError,
    voices,
    enrollStatus,
    enrollError,
    enrollVoiceId,
  };

  try {
    const info = await docker.getContainer(CAPTIONS_CONTAINER).inspect();
    // watchCaptionsReadiness() следит только за контейнером, который панель САМА
    // только что создала — если панель перезапустили, пока asr-worker уже вовсю
    // работал, слушателя больше нет и captionsReady так и остался бы false навсегда.
    // Подстраховка: раз уж не ready, смотрим хвост лога напрямую (дёшево и
    // самовосстанавливается — как только маркер найден, дальше не спрашиваем).
    if (!captionsReady && info.State.Running) {
      try {
        // Большой tail не случайно: маркер печатается один раз сразу после
        // загрузки модели, а дальше на каждую распознанную реплику пишется
        // новая строка — за долгую сессию их может накопиться тысячи, и
        // скромный tail просто не дотянется обратно до старта.
        const tail = await docker.getContainer(CAPTIONS_CONTAINER).logs({ stdout: true, stderr: true, tail: 5000 });
        if (/websockets\.server[\s\S]*listening/.test(tail.toString('utf8'))) captionsReady = true;
      } catch (e) {
        // не критично — просто останется false до следующего опроса
      }
    }
    const env = info.Config.Env || [];
    const findEnv = (key) => {
      const line = env.find((e) => e.startsWith(`${key}=`));
      return line ? line.slice(key.length + 1) : null;
    };
    const envSourceUrl = findEnv('ASR_OBS_SOURCE_URL');
    const m = envSourceUrl && envSourceUrl.match(/streamid=live\/([^&]+)/);
    // Модель/порог, с которыми РЕАЛЬНО запущен текущий контейнер — фронту нужно
    // сравнить с тем, что сейчас выбрано в UI, чтобы понять, есть ли что применять.
    res.json({
      ...common,
      connected: info.State.Running,
      streamName: m ? m[1] : null,
      ready: captionsReady,
      asrModel: findEnv('ASR_OBS_ASR_MODEL'),
    });
  } catch (e) {
    res.json({ ...common, connected: false, streamName: null, ready: false, asrModel: null });
  }
});

app.post('/api/captions/connect', async (req, res) => {
  const name = String((req.body && req.body.name) || '').trim();
  if (!STREAM_NAME_RE.test(name)) {
    return res.status(400).json({ error: 'некорректное имя стрима' });
  }
  const asrModel = ASR_MODELS.includes(req.body && req.body.asrModel) ? req.body.asrModel : ASR_MODELS[0];
  if (!PROJECT_ROOT) {
    return res.status(500).json({ error: 'PROJECT_ROOT не задан — запусти ярлык «Запустить трансляцию», а не docker вручную' });
  }
  if (!(await imageExists())) {
    return res.status(409).json({ error: 'сначала скачай распознавание — кнопка «Скачать»' });
  }

  try {
    try {
      await docker.getContainer(CAPTIONS_CONTAINER).remove({ force: true });
    } catch (e) {
      if (e.statusCode !== 404) throw e;
    }

    await ensureNetwork();
    captionsReady = false;
    const container = await docker.createContainer(captionsSpec(name, asrModel));
    await container.start();
    watchCaptionsReadiness(container); // не await — следит в фоне, ответ не блокирует
    logger.log('panel', 'info', `субтитры подключены к потоку "${name}", модель ${asrModel}`);
    res.json({ ok: true, streamName: name });
  } catch (e) {
    logger.log('panel', 'error', `субтитры не подключились к "${name}": ${e.message}`);
    res.status(500).json({ error: e.message });
  }
});

app.post('/api/captions/disconnect', async (req, res) => {
  try {
    await docker.getContainer(CAPTIONS_CONTAINER).remove({ force: true });
    captionsReady = false;
    logger.log('panel', 'info', 'субтитры отключены');
    res.json({ ok: true });
  } catch (e) {
    if (e.statusCode === 404) return res.json({ ok: true });
    logger.log('panel', 'error', `субтитры не отключились: ${e.message}`);
    res.status(500).json({ error: e.message });
  }
});

// Живая запись голоса: короткий одноразовый контейнер слушает указанный живой
// стрим ENROLL_DURATION_SEC секунд, режет речь через VAD и усредняет ECAPA-
// эмбеддинги (app/live_enroll.py — то же самое, что офлайновый app/enroll.py по
// wav-файлам, только источник — сам живой SRT-поток). Без voiceId — запись
// НОВОГО голоса (имя вводится ПОСЛЕ успешной записи, не до — см. app.js); с
// voiceId существующего голоса — перезапись его эталона тем же id/именем/порогом.
app.post('/api/captions/enroll', async (req, res) => {
  const streamName = String((req.body && req.body.streamName) || '').trim();
  const requestedVoiceId = req.body && req.body.voiceId != null ? String(req.body.voiceId).trim() : null;
  if (!STREAM_NAME_RE.test(streamName)) {
    return res.status(400).json({ error: 'некорректное имя стрима' });
  }
  logger.log('panel', 'info', `запись эталона голоса, ${ENROLL_DURATION_SEC} с`);
  const voices = readVoices();
  let voiceId;
  let isNewVoice;
  if (requestedVoiceId) {
    if (!voices.some((v) => v.id === requestedVoiceId)) {
      return res.status(404).json({ error: 'голос не найден' });
    }
    voiceId = requestedVoiceId;
    isNewVoice = false;
  } else {
    voiceId = crypto.randomUUID();
    isNewVoice = true;
  }
  if (!PROJECT_ROOT) {
    return res.status(500).json({ error: 'PROJECT_ROOT не задан — запусти ярлык «Запустить трансляцию», а не docker вручную' });
  }
  if (!(await imageExists())) {
    return res.status(409).json({ error: 'сначала скачай распознавание — кнопка «Скачать»' });
  }
  if (enrollStatus === 'running') {
    return res.status(409).json({ error: 'запись уже идёт' });
  }

  enrollStatus = 'running';
  enrollError = null;
  enrollVoiceId = voiceId;

  try {
    try {
      await docker.getContainer(ENROLL_CONTAINER).remove({ force: true });
    } catch (e) {
      if (e.statusCode !== 404) throw e;
    }

    await ensureNetwork();
    const container = await docker.createContainer(enrollSpec(streamName, ENROLL_DURATION_SEC, voiceId));
    await container.start();
    res.json({ ok: true, durationSec: ENROLL_DURATION_SEC, voiceId });

    // Не блокируем ответ ожиданием записи (15+ секунд) — статус и логи клиент
    // дальше сам опрашивает/стримит (/api/captions/status, .../logs).
    container
      .wait()
      .then(({ StatusCode }) => {
        if (StatusCode === 0) {
          // Запись в манифест — ТОЛЬКО теперь, после успешного .npy на диске
          // (при перезаписи существующего голоса эмбеддинг уже перезаписан по
          // тому же пути, манифест/имя/порог не трогаем).
          if (isNewVoice) {
            const current = readVoices();
            current.push({ id: voiceId, name: `Голос ${current.length + 1}`, threshold: 0.25 });
            writeVoicesAtomic(current);
          }
          enrollStatus = 'done';
        } else {
          enrollStatus = 'error';
          enrollError = `запись завершилась с кодом ${StatusCode} — смотри лог`;
        }
      })
      .catch((e) => {
        enrollStatus = 'error';
        enrollError = e.message;
      })
      .finally(() => {
        container.remove({ force: true }).catch(() => {});
      });
  } catch (e) {
    enrollStatus = 'error';
    enrollError = e.message;
    res.status(500).json({ error: e.message });
  }
});

// Правка имени/порога голоса — лёгкая операция без Docker (только правка
// voices.json), живой mtime-реслав на стороне asr-worker подхватывает её без
// пересоздания контейнера. Белый список полей — не Object.assign(voice,
// req.body): произвольные поля из тела запроса не должны попадать в манифест,
// который Python потом доверчиво читает с диска.
app.patch('/api/captions/voices/:id', (req, res) => {
  const voices = readVoices();
  const voice = voices.find((v) => v.id === req.params.id);
  if (!voice) {
    return res.status(404).json({ error: 'голос не найден' });
  }
  const body = req.body || {};
  if (body.name !== undefined) {
    const name = String(body.name).trim();
    if (!VOICE_NAME_RE.test(name)) {
      return res.status(400).json({ error: 'имя голоса — до 40 символов, без переводов строк, не пустое' });
    }
    voice.name = name;
  }
  if (body.threshold !== undefined) {
    const rawThreshold = Number(body.threshold);
    if (!Number.isFinite(rawThreshold)) {
      return res.status(400).json({ error: 'некорректный порог' });
    }
    voice.threshold = Math.min(1, Math.max(0, rawThreshold));
  }
  writeVoicesAtomic(voices);
  res.json({ ok: true, voice });
});

app.delete('/api/captions/voices/:id', (req, res) => {
  const voices = readVoices();
  const idx = voices.findIndex((v) => v.id === req.params.id);
  if (idx === -1) {
    return res.status(404).json({ error: 'голос не найден' });
  }
  const [removed] = voices.splice(idx, 1);
  writeVoicesAtomic(voices);
  try {
    fs.unlinkSync(voiceEmbeddingPath(removed.id));
  } catch (e) {
    // эталона могло не быть (напр. запись не успела завершиться) — не критично
  }
  res.json({ ok: true });
});

// Правка оформления — та же атомарная запись, тот же принцип "меняем живьём,
// без пересоздания чего-либо": overlay/index.html сам перечитывает файл
// (см. readOverlayStyle/GET выше, публичный), панель просто пишет.
app.patch('/api/captions/overlay-style', (req, res) => {
  const body = req.body || {};
  const next = readOverlayStyle();

  if (body.size !== undefined) {
    const size = Number(body.size);
    if (!Number.isFinite(size)) return res.status(400).json({ error: 'некорректный размер шрифта' });
    next.size = Math.min(72, Math.max(16, Math.round(size)));
  }
  if (body.lines !== undefined) {
    const lines = Number(body.lines);
    if (!Number.isFinite(lines)) return res.status(400).json({ error: 'некорректное число строк' });
    next.lines = Math.min(8, Math.max(1, Math.round(lines)));
  }
  if (body.guestColor !== undefined) {
    if (!OVERLAY_COLOR_RE.test(body.guestColor)) return res.status(400).json({ error: 'некорректный цвет' });
    next.guestColor = body.guestColor;
  }
  if (body.bgColor !== undefined) {
    if (!OVERLAY_COLOR_RE.test(body.bgColor)) return res.status(400).json({ error: 'некорректный цвет' });
    next.bgColor = body.bgColor;
  }
  if (body.bgOpacity !== undefined) {
    const opacity = Number(body.bgOpacity);
    if (!Number.isFinite(opacity)) return res.status(400).json({ error: 'некорректная прозрачность фона' });
    next.bgOpacity = Math.min(100, Math.max(0, Math.round(opacity)));
  }
  if (body.showSpeaker !== undefined) {
    next.showSpeaker = Boolean(body.showSpeaker);
  }

  writeOverlayStyleAtomic(next);
  res.json({ ok: true, style: next });
});

// --- Улучшение картинки (enhance-worker, NVIDIA VSR) ----------------------
// Контейнер забирает live/<стрим> из SRS, улучшает каждый кадр на видеокарте и
// публикует live/<стрим>_enh (см. enhance/app/main.py). Чтобы зрители увидели
// результат, панель сама переключает медиаисточники OBS со ссылки на исходный
// поток на улучшенный — и обратно, если воркер упал или улучшение выключили.
// Без OBS WebSocket переключения нет: тогда в разделе показываем ссылку руками.

let enhanceBuildStatus = 'idle'; // idle | building | done | error
let enhanceBuildError = null;
let enhanceBuildLog = [];
const enhanceBuildEmitter = new EventEmitter();

// Что панель сейчас сделала с OBS. Память — только подсказка: первый же тик после
// перезапуска панели (и потом раз в 10 с) находит медиаисточники, которые смотрят
// <стрим>_enh, по их ссылкам в OBS, а выключение возвращает все такие источники.
const enhanceObs = createEnhanceObs({ obsCall, logger });

// «Добавить камеру в OBS» (obs-camera.js). Очередь — через «Картинку» и «Улучшение»: все трое
// правят одни и те же источники.
const envList = (name) => (process.env[name] || '').split(',').map((s) => s.trim()).filter(Boolean);
const obsCamera = createObsCamera({
  obsCall,
  link: obsLink,
  logger,
  statePath: path.join(process.env.DATA_DIR || '/data', 'obs-camera.json'),
  getStreams: () => getActiveSrsStreams(),
  getFallbackScene: () => sceneSwitcher.state.fallbackScene,
  playBase: process.env.OBS_PLAY_BASE || undefined, // для проверок без настоящего SRS
  ownHosts: [...envList('LAN_IPS'), ...envList('HOST_IPS')],
  exclusive: (fn) => obsPicture.exclusive(() => enhanceObs.withLock(fn)),
  dropTraces: obsPicture.dropTraces,
});
mountObsCamera(app, obsCamera);

// Потоки в SRS сейчас; undefined — SRS не ответил (тогда мост строим как обычно).
async function srsLiveNames() {
  try {
    return new Set((await getActiveSrsStreams({ includeEnhanced: true })).map((s) => s.name));
  } catch (e) {
    return undefined;
  }
}

function pushEnhanceBuildLine(line) {
  enhanceBuildLog.push(line);
  if (enhanceBuildLog.length > MAX_BUILD_LOG_LINES) enhanceBuildLog.shift();
  enhanceBuildEmitter.emit('line', line);
}

// Отпечаток исходников воркера (build-context.js). Без него после обновления Bondcast панель слала
// бы старому образу настройки, которых он не знает, и они молча не работали бы. Не совпал (или
// метки нет — образ собран до этой проверки) — просим обновить.
const ENHANCE_CONTEXT = '/build-context/enhance';
const ENHANCE_CONTEXT_FILES = ['Dockerfile', 'requirements.txt', 'app'];
const ENHANCE_FINGERPRINT_LABEL = 'bondcast.enhance.fingerprint';

const enhanceFingerprint = () => fingerprint(ENHANCE_CONTEXT, ENHANCE_CONTEXT_FILES);

// 'missing' — образа нет, 'outdated' — собран из других исходников, 'ready' — годен.
async function enhanceImageState() {
  let info;
  try {
    info = await docker.getImage(ENHANCE_IMAGE).inspect();
  } catch (e) {
    return 'missing';
  }
  const want = enhanceFingerprint();
  const have = (info.Config && info.Config.Labels && info.Config.Labels[ENHANCE_FINGERPRINT_LABEL]) || null;
  return want && have !== want ? 'outdated' : 'ready';
}

function enhanceSpec(streamName, opts) {
  return {
    name: ENHANCE_CONTAINER,
    Image: ENHANCE_IMAGE,
    Env: enhanceEnv(streamName, opts),
    HostConfig: {
      // Привязан к стриму текущей сессии — как и субтитры, сам не воскресаем.
      RestartPolicy: { Name: 'no' },
      DeviceRequests: [{ Driver: 'nvidia', Count: 1, Capabilities: [['gpu']] }],
      NetworkMode: NETWORK,
    },
  };
}

async function readEnhanceContainer() {
  try {
    const info = await docker.getContainer(ENHANCE_CONTAINER).inspect();
    const env = info.Config.Env || [];
    const findEnv = (key) => {
      const line = env.find((e) => e.startsWith(`${key}=`));
      return line ? line.slice(key.length + 1) : null;
    };
    return {
      exists: true,
      running: info.State.Running,
      streamName: findEnv('ENHANCE_SOURCE'),
      // Контейнер от прежней панели (same, 1080) — то же, что auto.
      ...enhanceOptions({ target: findEnv('ENHANCE_TARGET'), smooth: findEnv('ENHANCE_SMOOTH') === '1' }),
      exitCode: info.State.Running ? null : info.State.ExitCode,
    };
  } catch (e) {
    return {
      exists: false, running: false, streamName: null, exitCode: null, target: null, smooth: null,
    };
  }
}

// Хвост лога воркера → состояние (STATE/STATS, см. enhance/app/main.py) и цифры.
// Отдельный канал ради пары строк не нужен: хвост лога — дёшево.
async function readEnhanceWorker(tail = 200) {
  try {
    const raw = await docker.getContainer(ENHANCE_CONTAINER).logs({ stdout: true, stderr: true, tail });
    return parseWorkerLog(raw.toString('utf8'));
  } catch (e) {
    return parseWorkerLog('');
  }
}

// Раз в 2 секунды из общего monitorTick. Держит OBS в согласии с тем, что реально
// идёт: улучшенный поток есть — смотрим его; пропал при живом исходном — назад.
async function enhanceTick(allStreams) {
  // Контейнер и лог читаем уже под замком OBS: если в это время улучшение выключали
  // или перезапускали, тик решает по новому, а не по тому, что было до.
  await enhanceObs.tick(async () => {
    const container = await readEnhanceContainer();
    const source = container.running ? container.streamName : null;
    // Строки STATE пишутся сразу при смене, STATS — раз в 5 с: 60 строк хватает с запасом.
    const worker = source ? await readEnhanceWorker(60) : { state: null };
    return { source, workerState: worker.state, live: new Set(allStreams.map((s) => s.name)) };
  });
}

// Пересоздать воркер: сначала OBS назад на исходный поток (ссылка на старый
// улучшенный сейчас перестанет работать), потом новый контейнер. name/opts — null,
// чтобы только погасить. Возвращает предупреждение, если OBS не ответил.
async function restartEnhanceWorker(name, opts, reason) {
  return enhanceObs.withLock(async ({ releaseAll }) => {
    let warning = null;
    try {
      await releaseAll(reason, await srsLiveNames());
    } catch (e) {
      enhanceObs.rememberFailure(e);
      warning = `OBS не ответил — верни ссылку в медиаисточнике руками: ${e.message}`;
    }
    try {
      await docker.getContainer(ENHANCE_CONTAINER).remove({ force: true });
    } catch (e) {
      if (e.statusCode !== 404) throw e;
    }
    if (name) {
      await ensureNetwork();
      enhanceObs.state.retryAt = 0;
      enhanceObs.state.error = null;
      const container = await docker.createContainer(enhanceSpec(name, opts));
      await container.start();
    } else if (!warning) {
      enhanceObs.state.obs = 'idle';
    }
    return warning;
  });
}

// После сборки нового образа работающий воркер ещё на старом коде — меняем его
// сам, с теми же стримом и настройками эксперта: человеку нажимать больше нечего.
async function restartEnhanceWorkerOnNewImage() {
  const c = await readEnhanceContainer();
  if (!c.running || !c.streamName) return;
  try {
    await restartEnhanceWorker(c.streamName, { target: c.target, smooth: c.smooth }, 'улучшение обновилось');
    logger.log('panel', 'info', `улучшение картинки перезапущено на новом образе для "${c.streamName}"`);
  } catch (e) {
    logger.log('panel', 'error', `улучшение не перезапустилось на новом образе: ${e.message}`);
  }
}

app.post('/api/enhance/build', async (req, res) => {
  if (enhanceBuildStatus === 'building') {
    return res.status(409).json({ error: 'сборка уже идёт' });
  }
  enhanceBuildStatus = 'building';
  enhanceBuildError = null;
  enhanceBuildLog = [];
  logger.log('panel', 'info', 'началась сборка образа улучшения картинки');
  try {
    const stream = await docker.buildImage(
      { context: '/build-context/enhance', src: ['Dockerfile', 'requirements.txt', 'app'] },
      { t: ENHANCE_IMAGE, labels: { [ENHANCE_FINGERPRINT_LABEL]: enhanceFingerprint() || '' } },
    );
    docker.modem.followProgress(
      stream,
      (err) => {
        enhanceBuildStatus = err ? 'error' : 'done';
        enhanceBuildError = err ? err.message : null;
        pushEnhanceBuildLine(err ? `[ошибка сборки] ${err.message}` : '[сборка завершена]');
        logger.log('panel', err ? 'error' : 'info', err ? `образ улучшения не собрался: ${err.message}` : 'образ улучшения собран');
        enhanceBuildEmitter.emit('done', { ok: !err });
        if (!err) restartEnhanceWorkerOnNewImage();
      },
      (event) => pushEnhanceBuildLine(event.stream || event.status || JSON.stringify(event)),
    );
    res.json({ ok: true, status: enhanceBuildStatus });
  } catch (e) {
    enhanceBuildStatus = 'error';
    enhanceBuildError = e.message;
    res.status(500).json({ error: e.message });
  }
});

app.get('/api/enhance/build/logs', (req, res) => {
  res.set({ 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', Connection: 'keep-alive' });
  res.flushHeaders();
  enhanceBuildLog.forEach((line) => res.write(`data: ${line}\n\n`));
  const onLine = (line) => res.write(`data: ${line}\n\n`);
  const onDone = ({ ok }) => res.write(`event: done\ndata: ${ok}\n\n`);
  enhanceBuildEmitter.on('line', onLine);
  enhanceBuildEmitter.on('done', onDone);
  const keepAlive = setInterval(() => res.write(':keep-alive\n\n'), 15000);
  req.on('close', () => {
    clearInterval(keepAlive);
    enhanceBuildEmitter.off('line', onLine);
    enhanceBuildEmitter.off('done', onDone);
  });
});

app.get('/api/enhance/status', async (req, res) => {
  const [imageState, container] = await Promise.all([enhanceImageState(), readEnhanceContainer()]);
  let outputLive = false;
  if (container.running && container.streamName) {
    try {
      const all = await getActiveSrsStreams({ includeEnhanced: true });
      outputLive = all.some((s) => s.name === enhancedName(container.streamName));
    } catch (e) {
      // SRS моргнул — просто покажем «готовлюсь» до следующего опроса
    }
  }
  const worker = container.exists ? await readEnhanceWorker() : parseWorkerLog('');
  const { stats, lastError } = worker;
  let error = null;
  if (container.running) error = lastError;
  else if (container.exists && container.exitCode) error = lastError || `воркер остановился с кодом ${container.exitCode}`;
  res.json({
    imageExists: imageState !== 'missing',
    imageOutdated: imageState === 'outdated',
    buildStatus: enhanceBuildStatus,
    buildError: enhanceBuildError,
    connected: container.running,
    streamName: container.running ? container.streamName : null,
    target: container.target,
    smooth: container.smooth,
    // Что воркер делает сейчас: pass — улучшать нечего (1080p и выше), enhance —
    // увеличивает, slow — видеокарта не успевает. null — ещё не начал.
    state: container.running ? workerSummary(worker.state) : null,
    inWidth: container.running ? worker.inWidth || null : null,
    inHeight: container.running ? worker.inHeight || null : null,
    outWidth: container.running ? worker.outWidth || null : null,
    outHeight: container.running ? worker.outHeight || null : null,
    outputName: container.running && container.streamName ? enhancedName(container.streamName) : null,
    outputLive,
    stats: container.running ? stats : null,
    error,
    obs: {
      state: enhanceObs.state.obs,
      inputs: enhanceObs.state.inputs,
      error: enhanceObs.state.error,
    },
  });
});

app.post('/api/enhance/connect', async (req, res) => {
  const name = String((req.body && req.body.name) || '').trim();
  if (!STREAM_NAME_RE.test(name) || isEnhancedName(name)) {
    return res.status(400).json({ error: 'некорректное имя стрима' });
  }
  const opts = enhanceOptions(req.body);
  const imageState = await enhanceImageState();
  if (imageState !== 'ready') {
    return res.status(409).json({
      error: imageState === 'missing' ? 'сначала скачай улучшение — кнопка «Скачать»' : 'сначала обнови улучшение — кнопка «Обновить»',
    });
  }
  try {
    // Другой стрим или новые настройки — сначала OBS на исходник, потом новый воркер.
    await restartEnhanceWorker(name, opts, 'улучшение перезапускается');
    logger.log('panel', 'info', `улучшение картинки включено для "${name}": цель ${opts.target}${opts.smooth ? ', плавность' : ''}`);
    res.json({ ok: true, streamName: name, ...opts });
  } catch (e) {
    logger.log('panel', 'error', `улучшение не включилось для "${name}": ${e.message}`);
    res.status(500).json({ error: e.message });
  }
});

app.post('/api/enhance/disconnect', async (req, res) => {
  // Порядок важен: сначала OBS назад на исходный поток (все источники, что смотрят
  // _enh, даже если панель о них не помнит), потом гасим воркер — иначе зрители
  // увидят обрыв между этими двумя шагами.
  let warning = null;
  try {
    warning = await restartEnhanceWorker(null, null, 'улучшение выключено');
  } catch (e) {
    logger.log('panel', 'error', `улучшение не выключилось: ${e.message}`);
    return res.status(500).json({ error: e.message });
  }
  logger.log('panel', 'info', 'улучшение картинки выключено');
  res.json({ ok: true, warning });
});

// Обработчик ошибок express должен стоять после всех маршрутов, иначе он их не увидит.
// Ловит то, что не поймали сами обработчики — необработанные исключения в async-роутах
// express 4 сюда не попадают, поэтому это именно сеть безопасности, а не единственный
// источник записей об ошибках.
app.use((err, req, res, next) => {
  logger.log('panel', 'error', `${req.method} ${req.path}: ${err.message}`);
  if (res.headersSent) return next(err);
  res.status(500).json({ error: err.message });
});

const port = process.env.PORT || 8081;
const server = http.createServer(app);

function upgrade(req, socket, head) {
  const refused = refuseStats(req, { door, isOutside, token: process.env.NOALBS_STATS_TOKEN });
  if (refused) {
    socket.end(`HTTP/1.1 ${refused} ${http.STATUS_CODES[refused]}\r\nConnection: close\r\n\r\n`);
    return;
  }
  wss.handleUpgrade(req, socket, head, (ws) => wss.emit('connection', ws, req));
}
server.on('upgrade', upgrade);
outsideServer.on('upgrade', upgrade);

server.listen(port, () => {
  console.log(`stream-panel listening on :${port}`);
  logger.log('panel', 'info', `панель запущена на :${port}, лог: ${logger.filePath}`);
  door.start();
  voice.start();
});
