// Голос для сообщений зрителей (docs/voice.md): установка, включение и состояние контейнера voice-worker. Сами сообщения
// через панель не идут. Образ тяжёлый и нужен не всем, поэтому собирается по кнопке — как у субтитров и улучшения картинки,
// но живёт контейнер не под один эфир, а всегда: выбор человека лежит в /data и переживает перезапуск и обновление.
const fs = require('fs');
const { fingerprint } = require('./build-context');

const CONTAINER = 'voice-worker';
const IMAGE = 'bondcast-voice:latest';
const LABEL = 'bondcast.voice.fingerprint';
const CONTEXT = '/build-context/voice';
const CONTEXT_FILES = ['Dockerfile', 'requirements-torch.txt', 'requirements.txt', 'models', 'data', 'app'];
const HEALTH = `http://${CONTAINER}:8790/health`;
const STEPS = ['Скачиваю PyTorch', 'Скачиваю голос', 'Скачиваю ударения', 'Ставлю остальное']; // [step 1/4] в voice/Dockerfile
const GPU = [{ Driver: 'nvidia', Count: 1, Capabilities: [['gpu']] }];
// Готовый образ — 6 ГБ, рядом Docker держит его же в сжатом виде.
const NEED_DISK = 13e9;
const NEED_VIDEO_MB = 5000;
const NEED_ARCH = 7.5; // старше эта сборка PyTorch не умеет
const NEED_DRIVER = 580; // CUDA 13
const GPU_RECHECK_MS = 60 * 1000;
const GPU_WAIT_MS = 20 * 1000;
const TAIL = 40;

const SAID = {
  noGpu: 'Не вижу видеокарту NVIDIA. Голосу нужна RTX или GTX 16 и новее',
  oldGpu: 'Эта видеокарта старовата: голосу нужна RTX или GTX 16 и новее',
  smallGpu: 'Видеокарте не хватает памяти: голосу нужно около 4 ГБ, поэтому подойдёт карта от 6 ГБ',
  oldDriver: `Обнови драйвер NVIDIA: голосу нужен ${NEED_DRIVER} или новее`,
  space: 'Не хватило места на диске. Голосу нужно около 13 ГБ: освободи место и нажми ещё раз',
  network: 'Не скачалось. Проверь интернет и нажми ещё раз — готовые части заново не качаются',
  removed: 'Голос по этому адресу больше не скачать: его убрали или заменили. Интернет ни при чём, поможет новая версия Bondcast',
  build: 'Не установилось. Подробности — в журнале панели',
  start: 'Голос не запустился. Подробности — в журнале панели',
  stopped: 'Голос остановлен. Включи его ещё раз',
  memory: 'Не хватило памяти видеокарты: голосу нужно около 4 ГБ. Закрой игру — раз в пять минут пробую снова',
};
const GPU_RE = /nvidia|device driver|gpu|adapters/i;
const SPACE_RE = /no space left on device|input\/output error|read-only file system/i;
const REMOVED_RE = /модель не скачалась: .*(ответ 40[134]|sha256 не сошлась)/;
const NETWORK_RE = /модель не скачалась|time[d ]*out|connection|resolv|\btls\b|unexpected eof|no matching distribution|\b50[234]\b/i;

const refuse = (message, more) => Object.assign(new Error(message), { status: 409, more });

function spec() {
  // То же, что у voice-worker в docker-compose.yml: менять вместе.
  return {
    name: CONTAINER,
    Image: IMAGE,
    HostConfig: {
      RestartPolicy: { Name: 'unless-stopped' },
      NetworkMode: 'bondcast-net',
      DeviceRequests: GPU,
      Init: true,
      ReadonlyRootfs: true,
      Tmpfs: { '/tmp': 'size=256m,mode=1777' },
      CapDrop: ['ALL'],
      SecurityOpt: ['no-new-privileges:true'],
      Memory: 6 * 1024 ** 3,
      PidsLimit: 1024,
      LogConfig: { Type: 'json-file', Config: { 'max-size': '10m', 'max-file': '3' } },
    },
  };
}

async function freeSpace(dir) {
  try {
    const s = await fs.promises.statfs(dir);
    return s.bavail * s.bsize;
  } catch (e) {
    return Infinity; // не знаем — не мешаем
  }
}

async function askHealth() {
  const res = await fetch(HEALTH, { signal: AbortSignal.timeout(2000) });
  return res.json();
}

/**
 * @param memory   память панели (memory.js): on — человек включил голос
 * @param gpuImage образ, который точно есть и собран на обычном Linux: в нём спрашиваем видеокарту
 */
function createVoice({ docker, memory, logger, gpuImage, ensureNetwork = async () => {}, health = askHealth, free = freeSpace, context = CONTEXT, now = Date.now }) {
  let build = null; // { step, percent, lines, error } — пока идёт установка
  let failure = null; // чем кончилось последнее действие, словами для человека
  let gpu = null; // { error, at }
  const stale = new Set(); // прежние образы, по 6 ГБ: удаляем, как только сменились
  let queue = Promise.resolve(); // контейнер меняем по одному разу: два нажатия подряд не должны встретиться

  const isOn = () => memory.get('on') === true;
  const inTurn = (run) => { const next = queue.then(run); queue = next.catch(() => {}); return next; };
  const say = (level, text) => logger.log('panel', level, text);
  const source = () => fingerprint(context, CONTEXT_FILES);

  async function look(thing) {
    try {
      return await thing.inspect();
    } catch (e) {
      if (e.statusCode === 404) return null;
      throw e;
    }
  }
  const image = () => look(docker.getImage(IMAGE));
  const container = () => look(docker.getContainer(CONTAINER));

  function isOutdated(info) {
    const want = source();
    return Boolean(want) && ((info.Config && info.Config.Labels) || {})[LABEL] !== want;
  }

  // Спросить Docker заранее негде: Docker Desktop пишет о поддержке NVIDIA и там, где карты нет. Поэтому запускаем
  // nvidia-smi — его вместе с картой кладёт в контейнер сам драйвер — в образе, который уже скачан.
  async function askGpu() {
    let probe;
    try {
      probe = await docker.createContainer({
        Image: gpuImage,
        Entrypoint: ['nvidia-smi'],
        Cmd: ['--query-gpu=memory.total,compute_cap,driver_version', '--format=csv,noheader,nounits'],
        Tty: true,
        HostConfig: { NetworkMode: 'none', DeviceRequests: GPU },
      });
      await probe.start();
      let timer;
      await Promise.race([probe.wait(), new Promise((_, fail) => { timer = setTimeout(() => fail(new Error('nvidia-smi молчит')), GPU_WAIT_MS); })]).finally(() => clearTimeout(timer));
      const seen = /(\d+), *([\d.]+), *(\d+)\./.exec((await probe.logs({ stdout: true, stderr: true })).toString('utf8'));
      if (!seen) return SAID.noGpu;
      const [mb, arch, driver] = seen.slice(1).map(Number);
      if (arch < NEED_ARCH) return SAID.oldGpu;
      if (mb < NEED_VIDEO_MB) return SAID.smallGpu;
      return driver < NEED_DRIVER ? SAID.oldDriver : null;
    } catch (e) {
      if (GPU_RE.test(e.message)) return SAID.noGpu;
      say('warn', `не узнал, есть ли видеокарта: ${e.message}`);
      return null; // причина другая — не врём, что карты нет
    } finally {
      if (probe) await probe.remove({ force: true }).catch(() => {});
    }
  }

  // Ответ «есть» верен до конца работы панели, «нет» — минуту: драйвер могли обновить.
  let asking = null;
  async function checkGpu({ again = false } = {}) {
    if (gpu && !again && (!gpu.error || now() - gpu.at < GPU_RECHECK_MS)) return gpu.error;
    asking = asking || askGpu().then((error) => { gpu = { error, at: now() }; }).finally(() => { asking = null; });
    await asking;
    return gpu.error;
  }

  // Диск самого Docker панель видит, но у Docker Desktop это файл, который растёт на диске Windows — чаще всего там же, где
  // папка пользователя (отсюда /obs-profiles). Его могли перенести, поэтому про второй только предупреждаем.
  async function lowDisk() {
    if (await free('/') < NEED_DISK) return { sure: true };
    return await free('/obs-profiles') < NEED_DISK ? { sure: false } : null;
  }

  async function remove() {
    try {
      await docker.getContainer(CONTAINER).remove({ force: true });
    } catch (e) {
      if (e.statusCode !== 404) throw e;
    }
  }

  async function dropStale() {
    const fresh = await image();
    for (const id of stale) {
      if (fresh && id === fresh.Id) stale.delete(id);
      // занят контейнером — попробуем в следующий раз
      else await docker.getImage(id).remove().then(() => stale.delete(id), (e) => { if (e.statusCode === 404) stale.delete(id); });
    }
  }

  // Контейнер на свежем образе и работает. again: человек нажал сам, поэтому живой, но сломанный контейнер пересоздаём.
  const bringUp = (again) => inTurn(async () => {
    const [fresh, old] = await Promise.all([image(), container()]);
    if (!isOn() || !fresh) return;
    if (old && old.State.Running && !old.State.Restarting && old.Image === fresh.Id && !(again && (await running()).state === 'failed')) return;
    if (old) stale.add(old.Image);
    await ensureNetwork();
    await remove();
    await (await docker.createContainer(spec())).start();
    say('info', 'голос для сообщений запущен');
  });

  async function tryBringUp({ again = false } = {}) {
    try {
      await bringUp(again);
      failure = null;
    } catch (e) {
      say('error', `голос не запустился: ${e.message}`);
      failure = GPU_RE.test(e.message) ? SAID.noGpu : SAID.start;
    }
    await dropStale().catch(() => {});
  }

  function readLine(line) {
    build.lines.push(line);
    if (build.lines.length > TAIL) build.lines.shift();
    const step = /^\[step (\d+)\/\d+\]$/.exec(line);
    const percent = /^\[(\d+)%\]$/.exec(line);
    if (step) Object.assign(build, { step: Number(step[1]), percent: null });
    if (percent) build.percent = Number(percent[1]);
  }

  async function runBuild() {
    const want = source();
    if (!want) throw new Error(`нет исходников голоса в ${context}`);
    const stream = await docker.buildImage({ context, src: CONTEXT_FILES }, { t: IMAGE, labels: { [LABEL]: want } });
    let rest = '';
    await new Promise((resolve, reject) => {
      docker.modem.followProgress(stream, (e) => (e ? reject(e) : resolve()), (event) => {
        if (event.error) build.error = event.error; // сам followProgress такую ошибку пропускает
        const lines = (rest + (event.stream || '')).split(/\r?\n/);
        rest = lines.pop();
        lines.filter(Boolean).forEach(readLine);
      });
    });
    if (build.error) throw new Error(build.error);
    const built = await image();
    if (!built || (built.Config.Labels || {})[LABEL] !== want) throw new Error('сборка оборвалась');
  }

  function explain(e) {
    const text = [...build.lines, e.message].join('\n');
    if (SPACE_RE.test(text)) return SAID.space;
    if (REMOVED_RE.test(text)) return SAID.removed;
    return NETWORK_RE.test(text) ? SAID.network : SAID.build;
  }

  async function finishBuild() {
    try {
      const old = await image();
      await runBuild();
      if (old) stale.add(old.Id);
      say('info', 'голос для сообщений установлен');
      await tryBringUp();
    } catch (e) {
      failure = explain(e);
      say('error', `голос не установился: ${e.message} | ${build.lines.slice(-12).join(' | ').slice(-1500)}`);
    } finally {
      build = null;
    }
  }

  /** Отвечает сразу, дальше — status(). anyway: человек видел предупреждение о диске и согласен. */
  async function install({ anyway = false } = {}) {
    if (build) throw refuse('Голос уже устанавливается');
    build = { step: 0, percent: null, lines: [], error: null };
    try {
      const error = await checkGpu({ again: true });
      if (error) throw refuse(error);
      const low = await image() ? null : await lowDisk();
      if (low && (low.sure || !anyway)) throw refuse(low.sure ? SAID.space : 'На диске меньше 13 ГБ, голосу может не хватить', { canAnyway: !low.sure });
    } catch (e) {
      build = null;
      throw e;
    }
    failure = null;
    memory.set('on', true);
    say('info', 'началась установка голоса для сообщений');
    finishBuild();
  }

  async function turnOn() {
    if (build) throw refuse('Голос ещё устанавливается');
    if (!await image()) throw refuse('Сначала установи голос');
    memory.set('on', true);
    await tryBringUp({ again: true });
    if (failure) throw refuse(failure);
  }

  async function turnOff() {
    memory.set('on', false);
    failure = null;
    await inTurn(remove);
    say('info', 'голос для сообщений выключен');
  }

  async function running() {
    const info = await container();
    if (!info || (!info.State.Running && !info.State.Restarting)) return { state: 'failed', error: SAID.stopped };
    const answer = info.State.Restarting ? null : await health().catch(() => null);
    if (answer && answer.ready) return { state: 'ready' };
    if (answer && answer.failed) return { state: 'failed', error: answer.failed === 'memory' ? SAID.memory : SAID.start };
    return info.State.Restarting || info.RestartCount > 3 ? { state: 'failed', error: SAID.start } : { state: 'starting' };
  }

  async function where() {
    if (build) {
      const { step, percent } = build;
      const works = isOn() && (await running()).state === 'ready'; // прежний голос работает, пока ставится новый
      return { state: 'installing', step: STEPS[step - 1] || 'Готовлюсь', percent, works };
    }
    const info = await image();
    if (!info) {
      if (failure) return { state: 'failed', error: failure };
      const error = await checkGpu();
      return error ? { state: 'no_gpu', error } : { state: 'not_installed' };
    }
    const outdated = isOutdated(info);
    if (!isOn()) return { state: 'off', outdated, installed: true };
    const seen = await running();
    const works = seen.state === 'ready';
    if (failure) return { state: 'failed', error: failure, works, outdated, installed: true };
    return { ...(outdated ? { state: 'outdated', error: seen.error } : seen), works, outdated, installed: true };
  }

  const status = async () => ({ step: null, percent: null, error: null, works: false, outdated: false, installed: false, on: isOn(), ...await where() });

  /** При запуске панели: start.bat убирает контейнер, а новый образ мог собраться, пока панель перезапускали. */
  async function start() {
    if (isOn()) await tryBringUp();
  }

  return { status, install, turnOn, turnOff, start };
}

// После общей авторизации и own-page.js: установка — это гигабайты и чужая видеокарта.
function mountVoice(app, voice) {
  const route = (run) => async (req, res) => {
    res.set('Cache-Control', 'no-store');
    try {
      res.json(await run(req.body || {}));
    } catch (e) {
      res.status(e.status || 500).json({ error: e.message, ...e.more });
    }
  };
  const act = (run) => route(async (body) => { await run(body); return voice.status(); });
  app.get('/api/voice/status', route(() => voice.status()));
  app.post('/api/voice/install', act(({ anyway }) => voice.install({ anyway: anyway === true })));
  app.post('/api/voice/on', act(() => voice.turnOn()));
  app.post('/api/voice/off', act(() => voice.turnOff()));
}

module.exports = { createVoice, mountVoice, spec, CONTAINER, IMAGE, LABEL, CONTEXT_FILES };
