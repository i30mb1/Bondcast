// Готовит файл человека для телефона (docs/memes.md): звук — в WAV, картинку, гифку и видео — в пачку кадров.
// Файл чужой, поэтому ffmpeg получает вид, который узнали мы сами, видит только обычные файлы и работает без прав панели.
const fs = require('fs/promises');
const os = require('os');
const path = require('path');
const { spawn } = require('child_process');

const RECIPE = 1; // поменяли подготовку — поднять: панель переделает всё, что уже лежит
const MAX_SEC = 15;
const SLACK_SEC = 0.05;
const FADE_SEC = 0.4;
const RATE = 48000;
const FPS = 20;
const LUFS = -14;
const PEAK_DB = -1.5;
const SHORT_SEC = 0.4; // короче громкость по EBU R128 не считается
const SILENCE_DB = -70;
const MAX_BOOST_DB = 40;
const MAX_SIDE = 640;
const MAX_AREA = 640 * 360; // она же 480 × 480
const MAX_PIXELS = 50e6;
const MAX_PACK = 20 * 1024 * 1024;
const STILL_MS = 5000;
const QUALITIES = [78, 55, 30];
const STEP_MS = 90 * 1000;
const MAX_TEXT = 4 * 1024 * 1024;
const NO_PROGRAM = 127; // так nice говорит, что запускать нечего

const DEMUXERS = {
  mp3: 'mp3', wav: 'wav', ogg: 'ogg', m4a: 'mov', mp4: 'mov', mov: 'mov', webm: 'matroska', gif: 'gif', png: 'png_pipe', jpg: 'jpeg_pipe', webp: 'webp_pipe',
};
const SOUNDS = new Set(['mp3', 'wav', 'ogg', 'm4a']);
const STILLS = new Set(['png', 'jpg', 'webp']);

// said — слова для человека; again — виноват не файл, после перезапуска попробовать ещё раз.
const fail = (said, extra) => Object.assign(new Error(said), { said, ...extra });

const missing = (detail) => fail('На сервере нет ffmpeg — обновите сервер', { again: true, detail });

// null — вид не подходит. Смотрим только на содержимое: имени и типу из браузера не верим.
function fileKind(head) {
  const at = (from, text) => head.length >= from + text.length && head.toString('latin1', from, from + text.length) === text;
  if (at(0, 'ID3') || (head.length > 3 && head[0] === 0xff && (head[1] & 0xe6) === 0xe2 && (head[2] & 0xf0) !== 0xf0)) return 'mp3';
  if (at(0, 'RIFF') && at(8, 'WAVE')) return 'wav';
  if (at(0, 'RIFF') && at(8, 'WEBP')) return at(12, 'VP8X') && head.length > 20 && head[20] & 2 ? null : 'webp';
  if (at(0, 'OggS')) return 'ogg';
  if (at(0, '\x89PNG\r\n\x1a\n')) return 'png';
  if (head.length > 2 && head[0] === 0xff && head[1] === 0xd8 && head[2] === 0xff) return 'jpg';
  if (at(0, 'GIF87a') || at(0, 'GIF89a')) return 'gif';
  if (at(0, '\x1a\x45\xdf\xa3')) return head.subarray(0, 64).includes('webm') ? 'webm' : null;
  if (at(4, 'ftyp')) {
    const brand = head.toString('latin1', 8, 12);
    if (/^(M4A|M4B|M4P)/.test(brand)) return 'm4a';
    if (brand === 'qt  ') return 'mov';
    return /^(avif|avis|heic|heix|heim|heis|hevc|hevx|mif1|msf1|crx )/.test(brand) ? null : 'mp4';
  }
  return ['moov', 'mdat', 'wide'].some((atom) => at(4, atom)) ? 'mov' : null; // старый QuickTime
}

// Раскладка — docs/memes.md, «Пачка кадров». steps: [{ end, frame }], frames: [Buffer].
function packFrames({ width, height, steps, frames }) {
  const head = Buffer.alloc(18 + 8 * (steps.length + frames.length));
  head.write('BCFP', 0, 'latin1');
  head.writeUInt8(1, 4);
  head.writeUInt16BE(width, 6);
  head.writeUInt16BE(height, 8);
  head.writeUInt32BE(steps.length, 10);
  head.writeUInt32BE(frames.length, 14);
  let at = 18;
  const put = (a, b) => { head.writeUInt32BE(a, at); head.writeUInt32BE(b, at + 4); at += 8; };
  for (const s of steps) put(s.end, s.frame);
  let offset = head.length;
  for (const f of frames) { put(offset, f.length); offset += f.length; }
  return Buffer.concat([head, ...frames]);
}

// Размер кадра — из самого WebP: так он точно совпадёт с тем, что распакует телефон.
function webpSize(b) {
  const chunk = b.toString('latin1', 12, 16);
  if (chunk === 'VP8X') return [b.readUIntLE(24, 3) + 1, b.readUIntLE(27, 3) + 1];
  if (chunk === 'VP8L') { const v = b.readUInt32LE(21); return [(v & 0x3fff) + 1, ((v >>> 14) & 0x3fff) + 1]; }
  return [b.readUInt16LE(26) & 0x3fff, b.readUInt16LE(28) & 0x3fff];
}

// Одинаковые кадры храним один раз, соседние одинаковые — один шаг.
function squeeze(images, starts, end) {
  const frames = [];
  const known = new Map();
  const steps = [];
  images.forEach((image, i) => {
    const key = image.toString('latin1');
    if (!known.has(key)) known.set(key, frames.push(image) - 1);
    const frame = known.get(key);
    const till = i + 1 < starts.length ? starts[i + 1] : end;
    const last = steps[steps.length - 1];
    if (last && last.frame === frame) last.end = till;
    else steps.push({ end: till, frame });
  });
  return { frames, steps };
}

// Панель в контейнере работает от root — ffmpeg отдаём пользователю node. На Windows прав менять не нужно и нельзя.
const isRoot = Boolean(process.getuid) && process.getuid() === 0;
const user = isRoot ? { uid: 1000, gid: 1000 } : {};

// Для ffmpeg с чужим содержимым: без прав и паролей панели.
function spawnApart(bin, args, options) {
  // Пароли панели лежат в её окружении, ffmpeg они ни к чему.
  const env = Object.fromEntries(['PATH', 'Path', 'SystemRoot', 'TEMP', 'TMP'].filter((k) => process.env[k]).map((k) => [k, process.env[k]]));
  // Эфир важнее: пусть ffmpeg берёт процессор последним. Чужому процессу root в контейнере приоритет сменить не может
  // (Docker не даёт CAP_SYS_NICE), поэтому там ffmpeg запускает nice: он понижает свой и сам становится ffmpeg.
  const [run, ...first] = isRoot ? ['nice', '-n', '19', bin] : [bin];
  const child = spawn(run, [...first, ...args], { ...options, env, ...user, windowsHide: true });
  if (isRoot) return child;
  try { os.setPriority(child.pid, os.constants.priority.PRIORITY_LOW); } catch (e) { /* уже закончил или нельзя */ }
  return child;
}

function createConverter({ ffmpeg = 'ffmpeg', ffprobe = 'ffprobe', run = null, limitMs = STEP_MS } = {}) {
  const exec = run || ((bin, args, cwd) => new Promise((resolve, reject) => {
    const child = spawnApart(bin, args, { cwd, stdio: ['ignore', 'pipe', 'pipe'] });
    const out = { stdout: '', stderr: '' };
    let late = false;
    const timer = setTimeout(() => { late = true; child.kill('SIGKILL'); }, limitMs);
    for (const name of ['stdout', 'stderr']) {
      child[name].setEncoding('utf8');
      child[name].on('data', (s) => { if (out[name].length < MAX_TEXT) out[name] += s; });
    }
    child.on('error', (e) => {
      clearTimeout(timer);
      reject(e.code === 'ENOENT' ? missing(e.message) : fail('Не получилось запустить ffmpeg', { again: true, detail: e.message }));
    });
    child.on('close', (code) => {
      clearTimeout(timer);
      if (late) reject(fail('Файл слишком тяжёлый — подготовка заняла больше полутора минут', { again: true }));
      else if (code === NO_PROGRAM) reject(missing(out.stderr.trim()));
      else if (code !== 0) reject(fail('Файл не читается — похоже, он повреждён', { detail: out.stderr.trim().split('\n').slice(-3).join(' | ').slice(0, 600) }));
      else resolve(out);
    });
  }));

  const quiet = ['-hide_banner', '-nostdin', '-nostats', '-y', '-threads', '2'];
  const safeInput = (kind) => ['-protocol_whitelist', 'file', '-max_pixels', String(MAX_PIXELS), '-f', DEMUXERS[kind]];

  async function probe(file, kind, cwd) {
    const { stdout } = await exec(ffprobe, ['-hide_banner', '-loglevel', 'error', ...safeInput(kind),
      '-read_intervals', `%+${MAX_SEC + 1}`, '-of', 'json',
      '-show_entries', 'format=start_time:stream=index,codec_type,codec_name,width,height:stream_disposition=attached_pic:packet=stream_index,pts_time,duration_time',
      '-i', file], cwd);
    const info = JSON.parse(stdout);
    const streams = info.streams || [];
    const video = SOUNDS.has(kind) ? undefined : streams.find((s) => s.codec_type === 'video' && !(s.disposition && s.disposition.attached_pic));
    const from = Number(info.format && info.format.start_time) || 0;
    const packets = video ? (info.packets || []).filter((p) => p.stream_index === video.index && p.pts_time !== undefined)
      .map((p) => ({ at: Number(p.pts_time) - from, sec: Number(p.duration_time) || 0 })).sort((a, b) => a.at - b.at) : [];
    return { video, packets, sound: streams.find((s) => s.codec_type === 'audio') };
  }

  // Громкость и пик в дБ. Тишина — минус бесконечность.
  async function loudness(raw, cwd) {
    const { stderr } = await exec(ffmpeg, [...quiet, '-f', 'f32le', '-ar', String(RATE), '-ac', '1', '-i', raw, '-af', 'ebur128=peak=sample:framelog=quiet', '-f', 'null', '-'], cwd);
    const total = stderr.slice(stderr.lastIndexOf('Summary:'));
    const read = (re) => { const m = re.exec(total); return m && Number.isFinite(Number(m[1])) ? Number(m[1]) : -Infinity; };
    return { lufs: read(/\bI:\s*(-?[\d.]+) LUFS/), peak: read(/Peak:\s*(-?[\d.]+) dBFS/) };
  }

  // null — дорожка есть, но в ней тишина. wholeMs — до какой длины дополнить тишиной (видео длиннее своего звука).
  async function makeSound(file, kind, cwd, wholeMs = 0) {
    const raw = path.join(cwd, 'sound.f32');
    await exec(ffmpeg, [...quiet, ...safeInput(kind), '-t', String(MAX_SEC + 1), '-i', file, '-map', '0:a:0', '-vn', '-sn', '-dn',
      '-af', 'aresample=async=1:first_pts=0', '-ac', '1', '-ar', String(RATE), '-f', 'f32le', raw], cwd);
    const sec = (await fs.stat(raw)).size / 4 / RATE;
    if (sec === 0) return null;
    const { lufs, peak } = await loudness(raw, cwd);
    if (peak < SILENCE_DB) return null;
    const cut = sec > MAX_SEC + SLACK_SEC;
    const byPeak = sec < SHORT_SEC || lufs <= SILENCE_DB;
    const gain = Math.min(byPeak ? PEAK_DB - peak : LUFS - lufs, MAX_BOOST_DB);
    const wav = path.join(cwd, 'sound.wav');
    await exec(ffmpeg, [...quiet, '-f', 'f32le', '-ar', String(RATE), '-ac', '1', '-i', raw, '-af', [
      `atrim=end=${MAX_SEC}`,
      cut ? `afade=t=out:st=${MAX_SEC - FADE_SEC}:d=${FADE_SEC}` : null,
      `volume=${gain.toFixed(2)}dB:precision=float`,
      `alimiter=limit=${(10 ** (PEAK_DB / 20)).toFixed(4)}:attack=5:release=50:level=0:latency=1`,
      wholeMs ? `apad=whole_len=${Math.round((wholeMs / 1000) * RATE)}` : null,
    ].filter(Boolean).join(','), '-c:a', 'pcm_s16le', '-map_metadata', '-1', '-fflags', '+bitexact', '-flags:a', '+bitexact', '-f', 'wav', wav], cwd);
    const data = await fs.readFile(wav);
    return { data, ms: Math.round((data.length - 44) / 2 / RATE * 1000), cut };
  }

  async function makeFrames(file, kind, cwd, { video, packets }) {
    const still = STILLS.has(kind);
    if (video.width * video.height > MAX_PIXELS) throw fail('Картинка слишком большая — уменьшите её хотя бы до 4K');
    const last = packets[packets.length - 1];
    const sourceSec = last ? last.at + last.sec : 0;
    // Редкие кадры (гифка, 15 к/с) показываем в их собственное время, частые прореживаем.
    const isSlow = !still && packets.length > 0 && packets.every((p, i) => i === 0 || p.at - packets[i - 1].at >= 1 / FPS - 0.002);
    const ratio = `min(1,min(${MAX_SIDE}/max(iw*sar,ih),sqrt(${MAX_AREA}/(iw*sar*ih))))`;
    const scale = `scale=w='max(1,round(iw*sar*${ratio}))':h='max(1,round(ih*${ratio}))':flags=lanczos,setsar=1`;
    // Прозрачные точки обычно чёрные: без premultiply после уменьшения вокруг картинки осталась бы тёмная кайма.
    const alpha = !['jpg', 'mp4', 'm4a'].includes(kind);
    const filters = [
      still || isSlow ? null : `fps=${FPS}`,
      alpha ? `format=gbrap,premultiply=inplace=1,${scale},unpremultiply=inplace=1` : scale,
      'format=bgra',
      'showinfo=checksum=0',
    ].filter(Boolean).join(',');
    const decoder = { vp8: ['-c:v', 'libvpx'], vp9: ['-c:v', 'libvpx-vp9'] }[video.codec_name] || [];
    for (const quality of QUALITIES) {
      const dir = path.join(cwd, `q${quality}`);
      await fs.mkdir(dir);
      if (isRoot) await fs.chown(dir, user.uid, user.gid);
      const { stderr } = await exec(ffmpeg, [...quiet, ...safeInput(kind), ...(kind === 'webm' ? decoder : []), ...(still ? [] : ['-t', String(MAX_SEC)]), '-i', file,
        '-map', `0:${video.index}`, '-an', '-sn', '-dn', '-vf', filters, '-fps_mode', 'passthrough', '-frames:v', String(still ? 1 : MAX_SEC * FPS + 1),
        '-c:v', 'libwebp', '-quality', String(quality), '-compression_level', '4', '-map_metadata', '-1', '-f', 'image2', path.join(dir, '%05d.webp')], cwd);
      const names = (await fs.readdir(dir)).sort();
      const starts = [...stderr.matchAll(/ n: *\d+ pts: *\S+ pts_time:(-?[\d.e+-]+)/g)].slice(0, names.length).map((m) => Math.max(0, Math.round(Number(m[1]) * 1000)));
      if (!names.length) throw fail('В файле нет картинки');
      if (starts.length !== names.length) throw fail('Файл не читается — похоже, он повреждён', { detail: `кадров ${names.length}, времён ${starts.length}` });
      const images = await Promise.all(names.map((n) => fs.readFile(path.join(dir, n))));
      await fs.rm(dir, { recursive: true, force: true });
      const cut = !still && sourceSec > MAX_SEC + SLACK_SEC;
      const end = still ? STILL_MS : Math.max(starts[starts.length - 1] + 20, Math.min(MAX_SEC * 1000, Math.round(sourceSec * 1000)));
      const [width, height] = webpSize(images[0]);
      const { frames, steps } = squeeze(images, starts, end);
      if (frames.reduce((sum, f) => sum + f.length, 18 + 8 * (steps.length + frames.length)) <= MAX_PACK) return { width, height, frames, steps, ms: end, cut };
    }
    throw fail('Видео слишком сложное: даже сжатое не помещается в телефон — сделайте его короче');
  }

  // { sound: { data, ms } | null, frames: { data, ms } | null, cut }
  async function convert(source, kind) {
    let file = path.resolve(source); // ffmpeg запускаем в другой папке
    const cwd = await fs.mkdtemp(path.join(os.tmpdir(), 'bondcast-meme-'));
    try {
      if (isRoot) {
        await fs.chown(cwd, user.uid, user.gid);
        // Папка с данными на Linux бывает закрыта для всех, кроме хозяина: ffmpeg из неё не прочитал бы.
        const copy = path.join(cwd, 'source');
        await fs.copyFile(file, copy);
        await fs.chown(copy, user.uid, user.gid);
        file = copy;
      }
      const info = await probe(file, kind, cwd);
      if (!info.video && !info.sound) throw fail('В файле нет ни звука, ни картинки');
      const frames = info.video ? await makeFrames(file, kind, cwd, info) : null;
      const sound = info.sound && !STILLS.has(kind) && kind !== 'gif' ? await makeSound(file, kind, cwd, frames ? frames.ms : 0) : null;
      if (!frames && !sound) throw fail('В файле тишина');
      if (frames && sound && sound.ms > frames.ms) {
        // Дорожки видео редко равны до миллисекунды: без этого в самом конце мелькнул бы первый кадр.
        frames.ms = sound.ms;
        frames.steps[frames.steps.length - 1].end = sound.ms;
      }
      return {
        sound: sound && { data: sound.data, ms: sound.ms },
        frames: frames && { data: packFrames(frames), ms: frames.ms },
        cut: Boolean((frames && frames.cut) || (sound && sound.cut)),
      };
    } finally {
      await fs.rm(cwd, { recursive: true, force: true }).catch(() => {});
    }
  }

  return convert;
}

module.exports = { createConverter, spawnApart, fileKind, packFrames, squeeze, webpSize, RECIPE, SOUNDS };
