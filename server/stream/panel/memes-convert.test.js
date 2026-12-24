// Подготовка мемов настоящим ffmpeg. Его нет — пропускаем: FFMPEG и FFPROBE указывают, где он лежит.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');
const { createConverter, fileKind, webpSize } = require('./memes-convert');

const ffmpeg = process.env.FFMPEG || 'ffmpeg';
const ffprobe = process.env.FFPROBE || 'ffprobe';
const has = [ffmpeg, ffprobe].every((bin) => spawnSync(bin, ['-version']).status === 0);
const skip = has ? false : 'нет ffmpeg';
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'memes-convert-'));
test.after(() => fs.rmSync(dir, { recursive: true, force: true }));
const convert = createConverter({ ffmpeg, ffprobe });

function make(name, args) {
  const file = path.join(dir, name);
  const res = spawnSync(ffmpeg, ['-hide_banner', '-loglevel', 'error', '-y', ...args, file], { encoding: 'utf8' });
  assert.equal(res.status, 0, res.stderr);
  return file;
}
const picture = (size, rate, sec, more = '') => ['-f', 'lavfi', '-i', `testsrc2=s=${size}:r=${rate}:d=${sec}${more}`];
const tone = (sec, more = '') => ['-f', 'lavfi', '-i', `sine=f=440:d=${sec}${more}`];
const run = (file) => convert(file, fileKind(fs.readFileSync(file).subarray(0, 4096)));

function unpack(data) {
  assert.equal(data.toString('latin1', 0, 4), 'BCFP');
  const [width, height, n, m] = [data.readUInt16BE(6), data.readUInt16BE(8), data.readUInt32BE(10), data.readUInt32BE(14)];
  const pair = (i) => [data.readUInt32BE(18 + 8 * i), data.readUInt32BE(22 + 8 * i)];
  const steps = Array.from({ length: n }, (_, i) => pair(i));
  const frames = Array.from({ length: m }, (_, i) => { const [at, size] = pair(n + i); return data.subarray(at, at + size); });
  let at = 18 + 8 * (n + m);
  for (let i = 0; i < m; i++) { assert.equal(pair(n + i)[0], at); at += frames[i].length; }
  assert.equal(at, data.length);
  for (const f of frames) assert.deepEqual(webpSize(f), [width, height]);
  for (const [i, [end, frame]] of steps.entries()) assert.ok(end > (i ? steps[i - 1][0] : 0) && frame < m);
  return { width, height, steps, frames, ends: steps.map((s) => s[0]) };
}

// Точка кадра: [r, g, b, a].
function pixel(webp, x, y) {
  const file = path.join(dir, 'pixel.webp');
  fs.writeFileSync(file, webp);
  return [...spawnSync(ffmpeg, ['-loglevel', 'error', '-i', file, '-vf', `format=rgba,crop=1:1:${x}:${y}`, '-f', 'rawvideo', '-']).stdout];
}

function sound(wav) {
  assert.deepEqual([wav.toString('latin1', 0, 4), wav.toString('latin1', 8, 16), wav.toString('latin1', 36, 40)], ['RIFF', 'WAVEfmt ', 'data']);
  assert.deepEqual([wav.readUInt16LE(20), wav.readUInt16LE(22), wav.readUInt32LE(24), wav.readUInt16LE(34), wav.readUInt32LE(40)], [1, 1, 48000, 16, wav.length - 44]);
  const file = path.join(dir, 'check.wav');
  fs.writeFileSync(file, wav);
  const { stderr } = spawnSync(ffmpeg, ['-hide_banner', '-nostats', '-i', file, '-af', 'ebur128=peak=sample:framelog=quiet', '-f', 'null', '-'], { encoding: 'utf8' });
  return { lufs: Number(/I:\s*(-?[\d.]+) LUFS/.exec(stderr)[1]), peak: Number(/Peak:\s*(-?[\d.]+) dBFS/.exec(stderr)[1]) };
}

test('гифка: своё время кадров, прозрачность, без увеличения', { skip }, async () => {
  const file = make('a.gif', [...picture('200x100', 100, 1, ",format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(lt(X,100),255,0)',select='eq(n,0)+eq(n,7)+eq(n,30)',split[a][b];[a]palettegen=reserve_transparent=1[p];[b][p]paletteuse"), '-fps_mode', 'vfr', '-enc_time_base', '1/100']);
  const made = await run(file);
  assert.equal(made.sound, null);
  const p = unpack(made.frames.data);
  assert.deepEqual([p.width, p.height, ...p.ends.slice(0, 2)], [200, 100, 70, 300]);
  assert.equal(pixel(p.frames[0], 50, 50)[3], 255);
  assert.equal(pixel(p.frames[0], 150, 50)[3], 0);
});

test('прозрачный webm: VP9 и VP8, 20 кадров в секунду, без тёмной каймы', { skip }, async () => {
  for (const [codec, size, side] of [['libvpx-vp9', '800x800', 480], ['libvpx', '300x300', 300]]) {
    const half = `color=c=white:s=${size}:r=30:d=1,format=yuva420p,geq=lum='if(lt(X,W/2),235,16)':cb=128:cr=128:a='if(lt(X,W/2),255,0)'`;
    const file = make(`${codec}.webm`, ['-f', 'lavfi', '-i', half, '-c:v', codec, '-auto-alt-ref', '0', '-pix_fmt', 'yuva420p', '-b:v', '1M', '-deadline', 'realtime']);
    const p = unpack((await run(file)).frames.data);
    assert.deepEqual([p.width, p.height, p.ends.at(-1)], [side, side, 1000]);
    assert.equal(pixel(p.frames[0], side - 20, 20)[3], 0);
    const [r, , , a] = pixel(p.frames[0], 20, 20);
    assert.ok(r > 240 && a === 255);
  }
});

test('mp4 со звуком: пачка и WAV одной длины', { skip }, async () => {
  const file = make('v.mp4', [...picture('1920x1080', 30, 3), ...tone(1.5), '-pix_fmt', 'yuv420p', '-c:v', 'libx264', '-c:a', 'aac']);
  const made = await run(file);
  const p = unpack(made.frames.data);
  assert.deepEqual([p.width, p.height, p.steps.length, made.cut], [640, 360, 60, false]);
  assert.deepEqual([p.ends.at(-1), made.sound.ms], [made.frames.ms, made.frames.ms]);
  assert.ok(Math.abs(made.frames.ms - 3000) <= 50);
  sound(made.sound.data);
});

test('повёрнутое видео с телефона остаётся вертикальным', { skip }, async () => {
  const flat = make('flat.mp4', [...picture('640x360', 15, 1), '-pix_fmt', 'yuv420p', '-c:v', 'libx264']);
  const p = unpack((await run(make('turned.mp4', ['-display_rotation', '90', '-i', flat, '-c', 'copy']))).frames.data);
  assert.deepEqual([p.width, p.height, p.steps.length], [360, 640, 15]);
});

test('длинное обрезаем до 15 секунд, звук гаснет плавно', { skip }, async () => {
  const made = await run(make('long.mp4', [...picture('320x180', 30, 17), ...tone(17), '-pix_fmt', 'yuv420p', '-c:v', 'libx264', '-preset', 'ultrafast', '-c:a', 'aac']));
  assert.deepEqual([made.cut, made.sound.ms, made.frames.ms], [true, 15000, 15000]);
  const tail = Array.from({ length: 100 }, (_, i) => Math.abs(made.sound.data.readInt16LE(made.sound.data.length - 200 + i * 2)));
  assert.ok(Math.max(...tail) < 200);
});

test('громкость: тихое — до −14 LUFS, короткое — по пику, пик не выше −1,5 дБ', { skip }, async () => {
  const quiet = await run(make('quiet.mp3', tone(3, ',volume=-20dB')));
  const heard = sound(quiet.sound.data);
  assert.ok(Math.abs(heard.lufs + 14) < 0.6, String(heard.lufs));
  const short = await run(make('short.wav', tone(0.2)));
  assert.equal(short.sound.ms, 200);
  assert.ok(Math.abs(sound(short.sound.data).peak + 1.5) < 0.3);
  // Редкие щелчки: до −14 их поднять нельзя, предел держит ограничитель.
  const clicks = await run(make('clicks.wav', ['-f', 'lavfi', '-i', "aevalsrc='if(lt(mod(t,1),0.01),0.9*sin(2*PI*900*t),0.01*sin(2*PI*300*t))':d=4"]));
  assert.ok(sound(clicks.sound.data).peak <= -1.4);
});

test('картинка — один кадр на пять секунд', { skip }, async () => {
  for (const [name, size, side] of [['a.png', '3000x3000', 480], ['a.jpg', '300x300', 300], ['a.webp', '300x300', 300]]) {
    const p = unpack((await run(make(name, [...picture(size, 1, 1), '-frames:v', '1']))).frames.data);
    assert.deepEqual([p.width, p.height, p.ends], [side, side, [5000]], name);
  }
});

test('звук бывает и в webm, а у обложки mp3 картинки нет', { skip }, async () => {
  const made = await run(make('only.webm', [...tone(1), '-c:a', 'libopus']));
  assert.ok(made.sound && !made.frames);
  const cover = make('cover.jpg', [...picture('100x100', 1, 1), '-frames:v', '1']);
  const song = await run(make('song.mp3', [...tone(1), '-i', cover, '-map', '0', '-map', '1', '-disposition:v', 'attached_pic']));
  assert.ok(song.sound && !song.frames);
});

test('непригодное — понятными словами, временные папки убраны', { skip }, async () => {
  const before = fs.readdirSync(os.tmpdir()).filter((n) => n.startsWith('bondcast-meme-')).length;
  const broken = path.join(dir, 'broken.mp4');
  fs.writeFileSync(broken, fs.readFileSync(make('ok.mp4', [...picture('64x64', 10, 1), '-pix_fmt', 'yuv420p'])).subarray(0, 900));
  await assert.rejects(run(broken), { said: /не читается/ });
  await assert.rejects(run(make('silent.wav', ['-f', 'lavfi', '-i', 'anullsrc', '-t', '1'])), { said: 'В файле тишина' });
  await assert.rejects(createConverter({ ffmpeg, ffprobe: path.join(dir, 'нет') })(broken, 'mp4'), { said: /нет ffmpeg/, again: true });
  await assert.rejects(createConverter({ ffmpeg, ffprobe, limitMs: 1 })(broken, 'mp4'), { said: /слишком тяжёлый/ });
  assert.equal(fs.readdirSync(os.tmpdir()).filter((n) => n.startsWith('bondcast-meme-')).length, before);
});
