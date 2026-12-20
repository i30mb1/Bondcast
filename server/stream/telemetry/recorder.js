// Запись пришедшего видео. Берём у SRS то же самое, что он отдаёт зрителю, и кладём в
// файл как есть, без перекодирования. Рядом — .json: какому времени на часах сервера
// соответствует место в файле, чтобы найти в записи любую секунду эфира.
const fs = require('fs');
const fsp = fs.promises;
const http = require('http');
const path = require('path');
const { createFlvParser, shiftTag } = require('./flv');
const { standardHevc } = require('./hevc-tag');
const { streamHash } = require('./sign');
const { writeAtomic } = require('./store');
const { isCodecConfig, unwrap } = require('./stream-time');
const { createTimeline } = require('./timeline');
const { createTrackCheck, markTracks } = require('./track-check');

const GB = 1024 ** 3;
const DEFAULTS = {
  minFree: 10 * GB,
  maxFile: 8 * GB, // дальше — новый файл: это около трёх с половиной часов при 5 Мбит/с
  tickMs: 2000,
  stallMs: 15 * 1000,
  retryMs: 5000,
  trackWaitMs: 6000, // ждём и звук, и картинку, прежде чем начать
  trackLackMs: 5000, // дорожка есть у SRS, а в записи нет — новый файл
  trackLackMaxMs: 10 * 60 * 1000,
};
// Служебный поток «Улучшения картинки» — копия того же эфира.
const ENHANCE_SUFFIX = '_enh';
const VIDEO_RE = /^[A-Za-z0-9_-]{1,80}\.flv$/;
const AUDIO = 8;
const VIDEO = 9;

// Имя потока придумывает тот, кто стримит, — в имя файла идут только безопасные знаки.
const cleanName = (name) => String(name).replace(/[^A-Za-z0-9_-]/g, '_').slice(0, 40) || 'stream';

function createRecorder({ dir, srsApi, srsHttp, freeSpace, now = Date.now, tzOffsetMin = 0, log = () => {}, options = {} }) {
  const opts = { ...DEFAULTS, ...options };
  const videoDir = path.join(dir, 'video');
  const settingsPath = path.join(dir, 'settings.json');
  fs.mkdirSync(videoDir, { recursive: true });

  let on = false;
  try {
    on = JSON.parse(fs.readFileSync(settingsPath, 'utf8')).record === true;
  } catch (e) { /* настроек ещё нет — запись выключена */ }

  const active = new Map(); // имя потока -> запись
  const retryAt = new Map();
  const trackCheck = createTrackCheck({ waitMs: opts.trackWaitMs, lackMs: opts.trackLackMs, maxLackMs: opts.trackLackMaxMs, now });
  let noSpace = false;
  let ticking = false;

  const stamp = (ms) => new Date(ms + tzOffsetMin * 60000).toISOString().slice(0, 19).replace('T', '_').replace(/:/g, '-');

  async function pickFile(name) {
    const base = `${cleanName(name)}-${stamp(now())}`;
    for (let i = 1; ; i++) {
      const file = `${base}${i > 1 ? `-${i}` : ''}.flv`;
      // Имена «мама» и «папа» после очистки одинаковы, а файл соседа на диске появится не сразу.
      if (!isActive(file) && !fs.existsSync(path.join(videoDir, file))) return file;
    }
  }

  async function start(name) {
    const hash = streamHash(name);
    const rec = { name, hash, file: await pickFile(name), bytes: 0, tracks: { video: false, audio: false }, firstTs: null, lastTs: 0, timeline: createTimeline(), savedAt: 0, ended: false, openedAt: now(), seenAt: now() };
    active.set(name, rec);
    const full = path.join(videoDir, rec.file);
    const out = fs.createWriteStream(full, { flags: 'wx' });
    let req = null;

    const info = () => {
      const marks = rec.timeline.marks();
      return {
        stream: hash,
        startedAt: marks.length ? marks[0][1] : null,
        durationMs: rec.firstTs == null ? 0 : rec.lastTs - rec.firstTs,
        marks,
        done: rec.ended,
      };
    };
    const saveInfo = () => writeAtomic(full.replace(/\.flv$/, '.json'), JSON.stringify(info())).catch(() => {});
    rec.info = info;

    rec.stop = (reason) => {
      if (rec.ended) return rec.closed;
      rec.ended = true;
      if (req) req.destroy();
      // Файл не прожил и паузы — поток сам не свой, и без неё пустышки плодились бы сотнями.
      const steady = reason === 'limit' && now() - rec.openedAt >= opts.retryMs;
      retryAt.set(name, now() + (steady ? 0 : opts.retryMs));
      rec.closed = new Promise((resolve) => {
        const finish = async () => {
          active.delete(name);
          // Ни одного кадра — поток уже кончился, пустышка в папке не нужна.
          if (rec.firstTs == null) await fsp.rm(full, { force: true }).catch(() => {});
          else {
            await markTracks(full, rec.tracks).catch(() => {});
            await saveInfo();
            log(`запись видео [${hash}] закончена: ${Math.round(rec.bytes / 1e6)} МБ, ${Math.round(info().durationMs / 1000)} с`);
          }
          resolve();
        };
        if (out.destroyed) finish();
        else out.end(finish);
      });
      // Следующий файл начинаем сразу: SRS отдаст его с последнего ключевого кадра, без дыры.
      if (reason === 'limit') rec.closed.then(tick).catch(() => {});
      return rec.closed;
    };

    const write = (data, res) => {
      rec.bytes += data.length;
      // Диск не успевает — придерживаем SRS, а не копим видео в памяти. Отстанет только
      // эта запись: у каждого зрителя SRS своя очередь.
      if (!out.write(data) && !res.isPaused()) {
        res.pause();
        out.once('drain', () => res.resume());
      }
    };

    out.on('error', (e) => {
      log(`запись видео [${hash}] остановлена: ${e.code || e.message}`);
      rec.stop('error');
    });

    req = http.get(`${srsHttp}/live/${encodeURIComponent(name)}.flv`, (res) => {
      if (res.statusCode !== 200) {
        res.resume();
        rec.stop('http');
        return;
      }
      const feed = createFlvParser({
        onHeader: (data) => write(data, res),
        onTag: ({ type, ts: raw, data }) => {
          if (rec.ended) return;
          const isMedia = (type === AUDIO || type === VIDEO) && !isCodecConfig(type, data);
          const ts = isMedia && rec.firstTs != null ? unwrap(raw, rec.lastTs) : raw;
          // Издатель переподключился, а соединение уцелело: время пошло заново — это другой файл.
          if (isMedia && rec.firstTs != null && ts < rec.lastTs - 5000) {
            rec.stop('limit');
            return;
          }
          if (isMedia && rec.firstTs == null) {
            rec.firstTs = ts;
            log(`запись видео [${hash}] началась`);
          }
          // Телефон считает время от своего включения: без сдвига файл начинался бы с 16-го часа.
          write(shiftTag(standardHevc(type, data), rec.firstTs == null ? 0 : Math.max(0, (isMedia ? ts : rec.lastTs) - rec.firstTs)), res);
          if (!isMedia) return;
          rec.tracks[type === VIDEO ? 'video' : 'audio'] = true;
          rec.lastTs = Math.max(rec.lastTs, ts);
          rec.timeline.push(ts - rec.firstTs, now());
          if (now() - rec.savedAt > 10000) {
            rec.savedAt = now();
            saveInfo();
          }
          if (rec.bytes >= opts.maxFile) rec.stop('limit');
        },
      });
      res.on('data', (chunk) => {
        rec.seenAt = now();
        if (rec.ended) return;
        try {
          feed(chunk);
        } catch (e) {
          log(`запись видео [${hash}] остановлена: ${e.message}`);
          rec.stop('error');
        }
      });
      res.on('end', () => rec.stop('end'));
      res.on('error', () => rec.stop('error'));
    });
    req.on('error', () => rec.stop('error'));
  }

  function getJson(url) {
    return new Promise((resolve, reject) => {
      const req = http.get(url, { timeout: 3000 }, (res) => {
        let text = '';
        res.setEncoding('utf8');
        res.on('data', (chunk) => { text += chunk; });
        res.on('end', () => { try { resolve(JSON.parse(text)); } catch (e) { reject(e); } });
        res.on('error', reject);
      });
      req.on('timeout', () => req.destroy(new Error('SRS не ответил')));
      req.on('error', reject);
    });
  }

  async function liveStreams() {
    const data = await getJson(`${srsApi}/api/v1/streams/`);
    return (data.streams || [])
      .filter((s) => s.publish && s.publish.active && s.app === 'live' && s.name && !s.name.endsWith(ENHANCE_SUFFIX));
  }

  const stopAll = (reason) => Promise.all([...active.values()].map((rec) => rec.stop(reason)));

  async function tick() {
    if (ticking) return;
    ticking = true;
    try {
      if (!on) {
        noSpace = false;
        return;
      }
      const free = await freeSpace();
      // Гигабайт запаса на возврат: иначе запись у самой границы включалась бы и выключалась.
      const low = free != null && free < opts.minFree + (noSpace ? GB : 0);
      if (low !== noSpace) log(low ? 'запись видео остановлена: на диске мало места' : 'место на диске появилось — запись видео снова работает');
      noSpace = low;
      if (low) {
        await stopAll('space');
        return;
      }
      for (const rec of active.values()) if (now() - rec.seenAt > opts.stallMs) rec.stop('stall');
      let streams;
      try {
        streams = await liveStreams();
      } catch (e) {
        return; // SRS перезапускается — спросим в следующий раз
      }
      const names = streams.map((s) => s.name);
      trackCheck.keepOnly(names);
      for (const stream of streams) {
        const { name } = stream;
        const ready = trackCheck.ready(stream);
        const rec = active.get(name);
        const lost = rec && !rec.ended && trackCheck.lost(rec, stream);
        if (lost) {
          log(`запись видео [${rec.hash}]: ${lost === 'video' ? 'картинка' : 'звук'} в эфире есть, а в файл не идёт — начинаю новый файл`);
          rec.stop('limit');
        }
        if (!on || rec || !ready || now() < (retryAt.get(name) || 0)) continue;
        await start(name);
      }
      for (const name of retryAt.keys()) if (!names.includes(name)) retryAt.delete(name);
    } finally {
      ticking = false;
    }
  }

  const timer = setInterval(() => tick().catch((e) => log(`запись видео: ${e.message}`)), opts.tickMs);

  async function setOn(value) {
    on = value;
    await writeAtomic(settingsPath, JSON.stringify({ record: on }));
    if (!on) await stopAll('off');
    else tick().catch(() => {});
  }

  async function list() {
    const byFile = new Map([...active.values()].map((rec) => [rec.file, rec]));
    const out = [];
    for (const file of await fsp.readdir(videoDir)) {
      if (!VIDEO_RE.test(file)) continue;
      const rec = byFile.get(file);
      let meta = rec ? rec.info() : {};
      try {
        if (!rec) meta = JSON.parse(await fsp.readFile(path.join(videoDir, file.replace(/\.flv$/, '.json')), 'utf8'));
      } catch (e) { /* видео есть, а когда снято — неизвестно */ }
      const { size } = await fsp.stat(path.join(videoDir, file)).catch(() => ({ size: 0 }));
      out.push({ file, size, stream: meta.stream || null, startedAt: meta.startedAt ?? null, durationMs: meta.durationMs || 0, marks: meta.marks || [], active: Boolean(rec) });
    }
    return out.sort((a, b) => (b.startedAt || 0) - (a.startedAt || 0));
  }

  const isActive = (file) => [...active.values()].some((rec) => rec.file === file);

  async function remove(file) {
    if (!VIDEO_RE.test(file) || isActive(file) || !fs.existsSync(path.join(videoDir, file))) return false;
    await fsp.rm(path.join(videoDir, file), { force: true });
    await fsp.rm(path.join(videoDir, file.replace(/\.flv$/, '.json')), { force: true });
    return true;
  }

  return {
    setOn,
    tick,
    list,
    remove,
    isActive,
    pathOf: (file) => (VIDEO_RE.test(file) ? path.join(videoDir, file) : null),
    state: () => ({ on, noSpace, active: active.size, minFree: opts.minFree }),
    close: async () => { clearInterval(timer); await stopAll('close'); },
  };
}

module.exports = { createRecorder, cleanName };
