// Куда в сцене положить камеру: ниже надписей и чата, но выше фона, который её закрыл бы.
// Прозрачна ли картинка, по виду источника не понять (рамка — тоже картинка), поэтому смотрим
// на маленький снимок источника: сплошной во весь экран — фон, с дырой — оформление поверх.
const zlib = require('zlib');
const { AUDIO_KINDS, STILL_KINDS, WIDGET_URL, coverRect } = require('./obs-picture-rules');

const FULL_SHARE = 0.8;  // занял столько холста — считаем, что закрыл его весь
const SOLID_SHARE = 0.8; // столько непрозрачных точек — сплошная картинка
const SOLID_ALPHA = 128;

// Доля непрозрачных точек в PNG. null — формат не тот, что шлёт OBS.
function solidShare(png) {
  if (png.length < 33 || png.readUInt32BE(0) !== 0x89504e47) return null;
  const width = png.readUInt32BE(16);
  const height = png.readUInt32BE(20);
  const [depth, color, , , interlace] = png.subarray(24, 29);
  if (depth !== 8 || interlace) return null;
  if (color === 2) return 1; // без прозрачности вовсе
  if (color !== 6) return null;
  const parts = [];
  for (let at = 8; at + 8 <= png.length;) {
    const size = png.readUInt32BE(at);
    if (png.toString('latin1', at + 4, at + 8) === 'IDAT') parts.push(png.subarray(at + 8, at + 8 + size));
    at += size + 12;
  }
  const raw = zlib.inflateSync(Buffer.concat(parts));
  const stride = width * 4;
  let prev = Buffer.alloc(stride);
  let solid = 0;
  for (let y = 0; y < height; y += 1) {
    const filter = raw[y * (stride + 1)];
    const line = Buffer.from(raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1)));
    for (let x = 0; x < stride; x += 1) {
      const a = x >= 4 ? line[x - 4] : 0;
      const b = prev[x];
      const c = x >= 4 ? prev[x - 4] : 0;
      let add = 0;
      if (filter === 1) add = a;
      else if (filter === 2) add = b;
      else if (filter === 3) add = (a + b) >> 1;
      else if (filter === 4) {
        const p = a + b - c;
        const [pa, pb, pc] = [Math.abs(p - a), Math.abs(p - b), Math.abs(p - c)];
        add = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
      }
      line[x] = (line[x] + add) & 255;
    }
    for (let x = 3; x < stride; x += 4) if (line[x] >= SOLID_ALPHA) solid += 1;
    prev = line;
  }
  return solid / (width * height);
}

function fullScreen(t, canvas) {
  const r = coverRect(t, { box: true });
  if (!r) return false;
  const w = Math.min(r.x + r.width, canvas.width) - Math.max(r.x, 0);
  const h = Math.min(r.y + r.height, canvas.height) - Math.max(r.y, 0);
  return w > 0 && h > 0 && (w * h) / (canvas.width * canvas.height) >= FULL_SHARE;
}

// Что за элемент сцены:
//   over — поверх камеры не мешает (надпись, чат, рамка, маленькая картинка, спрятанное);
//   back — неподвижный фон или ролик с диска во весь экран: камера ложится прямо на него;
//   main — живая картинка во весь экран (игра, другая камера): что главнее, решать человеку.
async function roleOf(item, { canvas, settingsOf, screenshotOf }) {
  const kind = item.inputKind || '';
  if (!item.sceneItemEnabled || AUDIO_KINDS.test(kind) || /^text_/.test(kind)) return 'over';
  if (item.sceneItemBlendMode && item.sceneItemBlendMode !== 'OBS_BLEND_NORMAL') return 'over'; // блики и огни
  if (!fullScreen(item.sceneItemTransform, canvas)) return 'over';
  const settings = kind ? await settingsOf(item.sourceName) : {};
  if (/^browser_source/.test(kind) && WIDGET_URL.test(settings.url || '')) return 'over';
  const calm = STILL_KINDS.test(kind) || /^vlc_source/.test(kind) || (kind === 'ffmpeg_source' && settings.is_local_file !== false);
  let share = null;
  try {
    share = solidShare(await screenshotOf(item.sourceName));
  } catch (e) {
    if (e.noAnswer) throw e;
    // Картинки у источника сейчас нет — судим по виду: камера, лёгшая под низ, пропала бы.
  }
  // Пустой живой источник (игра не запущена, вторая камера не в эфире) ещё покажет себя.
  const empty = !calm && kind && !/^browser_source/.test(kind) && !(item.sceneItemTransform.sourceWidth > 0);
  if (share !== null && !empty && share < SOLID_SHARE) return 'over';
  return calm ? 'back' : 'main';
}

// Место камеры в списке OBS (0 — самый низ). main — что она закроет, buried — видимые картинки
// под фоном: их уже не было видно.
async function choosePlace(items, tools) {
  const sorted = [...items].sort((a, b) => a.sceneItemIndex - b.sceneItemIndex);
  let index = 0;
  const back = [];
  const main = [];
  for (const item of sorted) {
    const role = await roleOf(item, tools);
    if (role === 'over') continue;
    index = item.sceneItemIndex + 1;
    (role === 'back' ? back : main).push(item.sourceName);
  }
  return { index, back, main };
}

module.exports = { solidShare, fullScreen, roleOf, choosePlace };
