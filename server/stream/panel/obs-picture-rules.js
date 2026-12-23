// Что в OBS портит картинку зрителю — только правила, без сети и без OBS: на входе
// снимок настроек (его собирает obs-picture.js), на выходе замечания и правки к ним.
// Числа — из замеров 19.12.2026 (docs/auto-quality-plan.md): 2500 кбит/с — 77 баллов
// VMAF, 6000 — 89–93, 1440p на 6000 хуже, чем 1080p.

// Источник по умолчанию ждёт после обрыва 10 с; больше двух — уже заметно дольше, чем надо.
const RECONNECT_SEC = 1;
const RECONNECT_OK_SEC = 2;
// Как источнику камеры вести себя после обрыва и на скрытой сцене (правило «Источник камеры» ниже);
// с ними же камеру добавляет obs-camera.js.
const CAMERA_SETTINGS = { reconnect_delay_sec: RECONNECT_SEC, restart_on_activate: false, close_when_inactive: false };
const KEYINT_SEC = 2;
// OBS с нулём в «Интервале ключевых кадров» ставит их раз в 250 кадров.
const AUTO_KEYINT_FRAMES = 250;
// Скорость отдачи не мерили: битрейт сами не поднимаем, но ниже этого советуем измерить.
const CAREFUL_KBPS = 4500;
// Домашняя отдача редко держит весь свой потолок: видео и звуку вместе — 70 %.
const UPLINK_SHARE = 0.7;
// Бить тревогу — только когда эфир занимает почти весь канал, иначе правка и проверка спорили бы.
const UPLINK_LIMIT = 0.85;
// 1440p имеет смысл от такого битрейта, ниже честные 1080p лучше.
const KBPS_1440 = 9000;
const AUDIO_KBPS = 160;
const AUDIO_MIN_KBPS = 128;
// С этой версии OBS собран с FFmpeg 8 — старше HEVC по ссылке .flv не открывает (звук без картинки).
const HEVC_FLV_SINCE = [32, 2];
// Своя заставка, когда заглушку в «Заглушке при обрыве» не выбрали или в ней есть звук.
// Фон чёрный, как пустой холст: если камера потом станет меньше (телефон стоймя, другое
// качество), выглядывающий край заставки не отличить от прежних полей. Надпись короткая — уже
// камеры стоймя — и без «связь пропала»: её же видно на миг при смене ссылки «Улучшения».
const PLACEHOLDER_SCENE = 'Bondcast - нет связи';
const PLACEHOLDER_TEXT = 'Скоро вернусь';

// Виды источников OBS. Перечислены те, что точно не помешают; незнакомый считаем живым
// видео — лучше лишний раз промолчать, чем испортить чужую картинку.
const AUDIO_KINDS = /^(wasapi_|pulse_|alsa_|jack_|coreaudio_|sck_audio_capture|pipewire[-_]audio|sndio_|oss_|asio_)/;
const STILL_KINDS = /^(image_source|slideshow|color_source|text_)/;
// Подписи и донаты поверх картинки: плавность им не важна. Наш оверлей субтитров — порт 8082.
const WIDGET_URL = /^https?:\/\/(?:[^/?#]+:8082|(?:[^/?#@]+\.)?(?:streamelements\.com|streamlabs\.com|donationalerts\.com|donatepay\.ru))(?:[/?#]|$)/i;

const olderThan = (version, [major, minor]) => {
  const [a, b] = String(version || '').split('.').map(Number);
  return Number.isFinite(a) && (a < major || (a === major && (b || 0) < minor));
};

// Ссылка на эфир нашего сервера: …/live/<имя>.flv, .m3u8 или SRT со streamid=…live/<имя>.
function parseStreamUrl(url) {
  const m = /(?:^|[=/])live\/([a-zA-Z0-9_-]{1,64})(\.flv|\.m3u8|(?=[,&?#]|$))/.exec(String(url || ''));
  return m ? { stream: m[1], flv: m[2] === '.flv' } : null;
}

// Свой адрес в домашней сети: интернет на отдачу тут ни при чём.
function isLanHost(host) {
  return /^(localhost$|host\.docker\.internal$|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(String(host || ''));
}

const hostOf = (url) => (/^[a-z]+:\/\/\[?([^/:?\]]+)/i.exec(String(url || '')) || [])[1] || '';

function wantedKbps(height, fps) {
  if (height >= 1000) return 6000;
  if (height >= 800) return 5000;
  if (height >= 700) return fps >= 48 ? 4500 : 3500;
  return 2500;
}

// kbps — сколько ставить: не больше, чем нужно картинке, и не больше, чем тянет интернет.
// Отдачу не мерили — null: поднятый наугад битрейт на слабом интернете рвёт эфир целиком.
// enough — ниже этого пора что-то делать.
function pickKbps({ height, fps, uplinkMbps, audioKbps, lan }) {
  const want = wantedKbps(height, fps);
  if (lan) return { kbps: want, enough: want };
  if (!uplinkMbps) return { kbps: null, enough: Math.min(want, CAREFUL_KBPS) };
  const room = Math.floor((uplinkMbps * 1000 * UPLINK_SHARE - audioKbps) / 100) * 100;
  const kbps = Math.max(500, Math.min(want, room));
  return { kbps, enough: kbps };
}

function encoderDefaultKbps(id, version) {
  if (/^obs_nvenc/.test(id)) return 10000;
  if (olderThan(version, [32, 0])) return 2500;
  return /qsv/.test(id) ? 5000 : 6000;
}

const fmtFps = (v) => String(Math.round(v * 100) / 100).replace('.', ',');
// «24 кадра в секунду»: «к/с» новичку ничего не говорит.
function framesText(v) {
  const n = Math.round(v * 100) / 100;
  const d = n % 10;
  const h = n % 100;
  const word = !Number.isInteger(n) || (d >= 2 && d <= 4 && (h < 12 || h > 14)) ? 'кадра' : d === 1 && h !== 11 ? 'кадр' : 'кадров';
  return `${fmtFps(v)} ${word} в секунду`;
}
const param = (cat, name, value) => ({ type: 'param', cat, name, value: String(value) });

// Что OBS отдаёт сейчас: режимы вывода хранят одно и то же в разных местах.
function readOutput(s) {
  const p = s.params;
  const adv = s.mode === 'Advanced';
  const common = s.service.type === 'rtmp_common';
  const file = adv && s.encoderFile ? s.encoderFile.data || {} : null;
  const encoder = adv ? p['AdvOut.Encoder'] : p['SimpleOutput.StreamEncoder'];
  const fps = s.video.fpsNumerator / s.video.fpsDenominator;
  let width = s.video.outputWidth;
  let height = s.video.outputHeight;
  const rescaled = adv && Number(p['AdvOut.RescaleFilter']) > 0 && /^(\d+)x(\d+)$/.exec(p['AdvOut.RescaleRes'] || '');
  if (rescaled) [width, height] = [Number(rescaled[1]), Number(rescaled[2])];
  const track = adv ? Number(p['AdvOut.TrackIndex']) || 1 : 0;
  // Известному сервису OBS при старте эфира сам ставит CBR и ключевой кадр раз в 2 с,
  // что бы ни лежало в файле кодера; своему серверу — нет.
  const serviceRules = common && (!adv || p['AdvOut.ApplyServiceSettings'] !== 'false');
  let keyint = serviceRules ? KEYINT_SEC : 0;
  if (!serviceRules && !adv) {
    const own = p['SimpleOutput.UseAdvanced'] === 'true' && /x264/.test(encoder)
      ? /(?:^|[\s:])keyint=(\d+)/.exec(p['SimpleOutput.x264Settings'] || '') : null;
    keyint = own ? Number(own[1]) / fps : 0;
  } else if (file) {
    const set = Number(file.keyint_sec) || 0;
    keyint = serviceRules ? (set && set < KEYINT_SEC ? set : KEYINT_SEC) : set;
  }
  return {
    adv,
    // В расширенном режиме числа лежат в файле OBS. Не видим его — не гадаем.
    blind: adv && !file,
    encoder,
    x264: /x264/.test(encoder || ''),
    kbps: adv ? (file ? Number(file.bitrate) || encoderDefaultKbps(encoder, s.version) : null) : Number(p['SimpleOutput.VBitrate']),
    rate: adv ? (file ? (serviceRules ? 'CBR' : String(file.rate_control || 'CBR').toUpperCase()) : null) : 'CBR',
    keyint,
    audioKey: adv ? ['AdvOut', `Track${track}Bitrate`] : ['SimpleOutput', 'ABitrate'],
    audioKbps: Number(adv ? p[`AdvOut.Track${track}Bitrate`] : p['SimpleOutput.ABitrate']) || AUDIO_KBPS,
    width,
    height,
    side: Math.min(width, height),
    rescaled: Boolean(rescaled),
    fps,
    common,
  };
}

// «Частоты совпадают»: 60 к/с на 30 и 24 на 48 ложатся ровно.
function fpsFits(obsFps, sourceFps) {
  const even = (a, b) => { const r = a / b; return Math.round(r) >= 1 && Math.abs(r - Math.round(r)) < 0.002 * Math.round(r); };
  return even(obsFps, sourceFps) || even(sourceFps, obsFps);
}

const near = (a, b, share) => Math.abs(a - b) <= Math.max(2, Math.abs(b) * share);

// Как камера лежит в сцене. null — трогать нечего или нельзя (повёрнута, отражена, размеры неизвестны).
//   full — камера во весь экран (или должна быть), но сейчас меньше холста;
//   pin  — стоит верно, но размер не закреплён и прыгнет, когда телефон сменит качество.
//   ask  — лежит в углу, как её кладёт сам OBS, но рядом есть другая картинка: так задумано или
//          забыли растянуть, отсюда не видно. Закрепить тоже нельзя — осталась бы маленькой навсегда.
// alone — кроме камеры в сцене нет другой картинки. Иначе не растягиваем: маленькая камера
// в углу может лежать поверх игры, и на весь холст она бы эту игру закрыла.
function placeFix(t, canvas, alone) {
  if (!t || t.boundsType !== 'OBS_BOUNDS_NONE') return null;
  if (Math.abs(t.rotation) > 0.01 || t.scaleX <= 0 || t.scaleY <= 0) return null;
  const corner = Math.abs(t.positionX) < 2 && Math.abs(t.positionY) < 2 && t.alignment === 5;
  const untouched = Math.abs(t.scaleX - 1) < 0.01 && Math.abs(t.scaleY - 1) < 0.01;
  const cropped = t.cropLeft || t.cropRight || t.cropTop || t.cropBottom;
  const toCanvas = {
    positionX: 0, positionY: 0, alignment: 5,
    boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsAlignment: 0, boundsWidth: canvas.width, boundsHeight: canvas.height,
  };
  // Камера ещё не в эфире: какой она величины, неизвестно, а гадать нельзя.
  if (!t.sourceWidth || !t.sourceHeight) return null;
  const w = t.scaleX * (t.sourceWidth - t.cropLeft - t.cropRight);
  const h = t.scaleY * (t.sourceHeight - t.cropTop - t.cropBottom);
  if (w < 1 || h < 1) return null;
  if (alone && corner && near(w, canvas.width, 0.02) && near(h, canvas.height, 0.02)) return { kind: 'pin', values: toCanvas };
  const sameShape = Math.abs(t.sourceWidth / t.sourceHeight - canvas.width / canvas.height) < 0.05;
  if (corner && untouched && !cropped && sameShape && w < canvas.width) return alone ? { kind: 'full', values: toCanvas } : { kind: 'ask' };
  return {
    kind: 'pin',
    values: {
      boundsType: Math.abs(t.scaleX / t.scaleY - 1) > 0.02 ? 'OBS_BOUNDS_STRETCH' : 'OBS_BOUNDS_SCALE_INNER',
      boundsAlignment: 0, boundsWidth: w, boundsHeight: h,
    },
  };
}

// Где на экране картинка элемента сцены. null — не знаем (повёрнут, отражён, размер ещё
// неизвестен): гадать нельзя. Камера уже экрана (телефон стоймя) — только её картинка, без полей;
// box — вся рамка вместе с полями.
function coverRect(t, { box: whole = false } = {}) {
  if (!t || Math.abs(t.rotation || 0) > 0.01 || !(t.scaleX > 0) || !(t.scaleY > 0)) return null;
  const sw = (t.sourceWidth || 0) - (t.cropLeft || 0) - (t.cropRight || 0);
  const sh = (t.sourceHeight || 0) - (t.cropTop || 0) - (t.cropBottom || 0);
  let width;
  let height;
  if (!t.boundsType || t.boundsType === 'OBS_BOUNDS_NONE') {
    if (sw < 1 || sh < 1) return null;
    width = sw * t.scaleX;
    height = sh * t.scaleY;
  } else {
    width = t.boundsWidth;
    height = t.boundsHeight;
    if (!(width >= 1) || !(height >= 1)) return null;
  }
  // Точка положения — угол или середина, смотря по выравниванию (OBS: 1 лево, 2 право, 4 верх, 8 низ).
  const a = t.alignment ?? 5;
  const x = a & 1 ? t.positionX : a & 2 ? t.positionX - width : t.positionX - width / 2;
  const y = a & 4 ? t.positionY : a & 8 ? t.positionY - height : t.positionY - height / 2;
  const box = { x, y, width, height };
  if (whole || t.boundsType !== 'OBS_BOUNDS_SCALE_INNER' || t.boundsAlignment || sw < 1 || sh < 1) return box;
  const k = Math.min(width / sw, height / sh);
  return { x: x + (width - sw * k) / 2, y: y + (height - sh * k) / 2, width: sw * k, height: sh * k };
}
const contains = (outer, inner) => inner.x >= outer.x - 1 && inner.y >= outer.y - 1
  && inner.x + inner.width <= outer.x + outer.width + 1 && inner.y + inner.height <= outer.y + outer.height + 1;

// Телефон в эфире, а картинки в OBS ещё нет: какой камера величины, пока не сказать.
function cameraOpening(src) {
  const closed = src.settings.close_when_inactive && !src.active;
  return src.live && !closed && src.places.some((p) => p.transform && p.transform.boundsType === 'OBS_BOUNDS_NONE' && !p.transform.sourceWidth);
}

// Куда нажать руками — когда панель чисел не видит или поменять их не может.
function encoderHowto({ kbps, nvenc, mode }) {
  return [
    'В OBS: Настройки → Вывод',
    mode === 'Simple' ? 'Режим вывода: Расширенный, вкладка «Трансляция»' : 'Вкладка «Трансляция»',
    nvenc ? 'Кодировщик видео: NVIDIA NVENC H.264 — это видеокарта' : null,
    kbps ? `Управление битрейтом: CBR, битрейт: ${kbps}` : 'Управление битрейтом: CBR. Сколько поставить — скажу, когда измеришь интернет',
    `Интервал ключевых кадров: ${KEYINT_SEC}`,
  ].filter(Boolean);
}

// Замечание: id — по нему приходит «Исправить»; title — что не так; why — чем плохо зрителю;
// then — что станет; ops — правки (нет — инструкция howto); у правки rebuild — нужен новый кодер,
// rebuildBack — он понадобится, только чтобы вернуть; live: true — можно прямо в эфире;
// measureFirst: true — сначала измерить интернет, без этого число было бы наугад.
function assess(s) {
  const items = [];
  const notes = [];
  const out = readOutput(s);
  const eb = s.service.enhanced;
  const twitch = s.service.name === 'Twitch';
  const uplink = s.uplink && s.uplink.mbps;

  // --- Частота: от неё зависит ключевой кадр в простом режиме, поэтому первой ---
  // Только по измеренному потоку: в приложении есть и 24, и 60, угадывать нельзя.
  const watched = s.sources.filter((x) => x.stream);
  const cameraFps = (watched.find((x) => x.fps) || {}).fps || null;
  let fps = out.fps;
  if (watched.length && !cameraFps) {
    notes.push({ id: 'fps-wait', text: 'Сколько кадров в секунду шлёт камера, проверю, когда телефон выйдет в эфир.' });
  } else if (cameraFps && !fpsFits(out.fps, cameraFps)) {
    // Другое живое видео, даже скрытое сейчас: общая частота OBS касается и его.
    const others = [...s.otherVideo, ...watched.filter((x) => x.fps !== cameraFps).map((x) => x.name)];
    if (others.length) {
      const names = others.slice(0, 3).map((n) => `«${n}»`).join(', ') + (others.length > 3 ? ' и другое' : '');
      notes.push({
        id: 'fps',
        text: `OBS показывает ${framesText(out.fps)}, камера — ${cameraFps}. Не меняю: в OBS есть ещё видео (${names}), от этого его движение стало бы хуже.`,
      });
    } else {
      fps = cameraFps;
      items.push({
        id: 'fps',
        title: `OBS показывает ${framesText(out.fps)}, а камера — ${cameraFps}`,
        why: 'Кадры повторяются неровно — на ходу картинка дёргается.',
        then: `В OBS станет ${framesText(cameraFps)}, как у камеры.`,
        ops: [{ type: 'fps', num: cameraFps, den: 1 }],
      });
    }
  }

  // --- Размер ---
  let side = out.side;
  const big = out.side > 1200;
  if (!eb && big && (twitch || (out.kbps != null && out.kbps < KBPS_1440))) {
    const scale = 1080 / out.side;
    const even = (v) => Math.round((v * scale) / 2) * 2;
    side = 1080;
    items.push({
      id: 'size',
      title: `Эфир уходит в ${out.side}p`,
      why: twitch
        ? 'Без Enhanced Broadcasting Twitch берёт битрейт до 6000 — для 1440p мало, выходит хуже, чем 1080p.'
        : `Битрейта ${out.kbps} для 1440p мало — выходит хуже, чем 1080p.`,
      then: 'Зритель получит чёткие 1080p. Сцены не изменятся.',
      ops: out.rescaled
        ? [param('AdvOut', 'RescaleRes', `${even(out.width)}x${even(out.height)}`)]
        : [{ type: 'size', width: even(out.width), height: even(out.height) }],
    });
  }

  // --- Битрейт, кодер, ключевой кадр. С Enhanced Broadcasting всё это выбирает Twitch ---
  if (eb) {
    notes.push({ id: 'eb', text: 'Enhanced Broadcasting включён: битрейт, размер и чем сжимать видео выбирает Twitch.' });
  } else {
    const pick = pickKbps({ height: side, fps, uplinkMbps: uplink, audioKbps: out.audioKbps, lan: s.service.lan });
    const nvencId = out.adv ? (olderThan(s.version, [31, 0]) ? 'jim_nvenc' : 'obs_nvenc_h264_tex') : 'nvenc';
    const file = (patch, fresh) => ({ type: 'encoderFile', patch, fresh: Boolean(fresh) });
    const setKbps = (kbps) => (out.adv ? file({ bitrate: kbps }) : param('SimpleOutput', 'VBitrate', kbps));

    if (out.blind) {
      items.push({
        id: 'encoder-blind',
        title: 'Не вижу битрейт и кодер',
        why: 'OBS в расширенном режиме не отдаёт эти числа — сверь их сам, от них зависит вся картинка.',
        howto: encoderHowto({ kbps: pick.kbps, nvenc: out.x264 && s.nvenc }),
      });
    } else {
      // CQP, CRF и подобные держат качество, а не поток: число битрейта в файле тогда ничего
      // не значит, и переход на CBR без замера — тот же битрейт наугад.
      const rateless = !/[CVA]BR/.test(out.rate);
      const steadyKbps = rateless ? pick.kbps : out.kbps;
      const measureFirst = { measureFirst: true, then: 'Какой битрейт поставить, зависит от интернета — сначала измерь его.' };
      const total = out.kbps + out.audioKbps;
      const tooMuch = !rateless && uplink && !s.service.lan && total > uplink * 1000 * UPLINK_LIMIT && pick.kbps < out.kbps;
      if (tooMuch) {
        items.push({
          id: 'bitrate',
          title: `Битрейт ${out.kbps} — больше, чем тянет интернет`,
          why: `Интернет отдаёт ${fmtFps(uplink)} Мбит/с. Эфир будет замирать и рваться.`,
          then: `Станет ${pick.kbps}, с запасом.`,
          ops: [setKbps(pick.kbps)],
        });
      } else if (!rateless && out.kbps < pick.enough * 0.85) {
        items.push({
          id: 'bitrate',
          title: `Битрейт ${out.kbps} — мало`,
          why: 'Битрейт — сколько данных в секунду уходит на картинку. Мало — на ходу и в толпе она рассыпается в квадраты.',
          ...(pick.kbps === null ? measureFirst : { then: `Станет ${pick.kbps}.`, ops: [setKbps(pick.kbps)] }),
        });
      }

      const needKeyint = !(out.keyint > 0 && out.keyint <= KEYINT_SEC + 0.1);
      if (out.x264 && s.nvenc) {
        const item = {
          id: 'encoder',
          title: 'Видео сжимает процессор',
          why: 'Видеокарта NVIDIA сожмёт чище и не отнимет силы у игры и OBS.',
        };
        if (out.adv) {
          // Настройки x264 кодеру NVENC не подходят (другие «предустановки») — файл с чистого
          // листа, битрейт прежний. Старый файл целиком лежит в запасе для «Вернуть».
          items.push({
            ...item,
            ...(steadyKbps === null ? measureFirst : {
              then: 'Сжимать будет видеокарта. В настройках OBS она зовётся NVENC.',
              ops: [
                file({ rate_control: 'CBR', bitrate: steadyKbps, keyint_sec: KEYINT_SEC }, true),
                { ...param('AdvOut', 'Encoder', nvencId), rebuild: true },
              ],
            }),
          });
        } else if (!out.common) {
          // Простой режим со своим сервером: ключевой кадр задать можно только процессорному
          // кодеру. Видеокарта тут ценой кадра раз в 10 с — поэтому руками в расширенном.
          items.push({ ...item, howto: encoderHowto({ kbps: pick.kbps || out.kbps, nvenc: true, mode: 'Simple' }) });
        } else {
          items.push({
            ...item,
            then: 'Сжимать будет видеокарта. В настройках OBS она зовётся NVENC.',
            ops: [{ ...param('SimpleOutput', 'StreamEncoder', nvencId), rebuild: true, verify: true }],
          });
        }
      }

      if (out.rate !== 'CBR') {
        items.push({
          id: 'cbr',
          title: `Битрейт скачет (${out.rate})`,
          why: 'На всплесках эфир подвисает: площадки и интернет ждут ровный поток.',
          ...(steadyKbps === null ? measureFirst : {
            then: `Битрейт станет ровным, ${steadyKbps}.`,
            ops: [file(rateless ? { rate_control: 'CBR', bitrate: steadyKbps } : { rate_control: 'CBR' })],
          }),
        });
      }

      if (needKeyint) {
        const sec = out.keyint || AUTO_KEYINT_FRAMES / out.fps;
        const item = {
          id: 'keyint',
          title: `Ключевой кадр раз в ${fmtFps(Math.round(sec))} с`,
          why: 'После любого сбоя зритель видит кашу, пока не придёт ключевой кадр.',
          then: `Будет раз в ${KEYINT_SEC} с.`,
        };
        if (out.adv) items.push({ ...item, ops: [file({ keyint_sec: KEYINT_SEC })] });
        else if (out.x264) {
          const old = s.params['SimpleOutput.UseAdvanced'] === 'true' ? (s.params['SimpleOutput.x264Settings'] || '') : '';
          const rest = old.replace(/(^|[\s:])keyint=\d+/g, '$1').replace(/\s+/g, ' ').trim();
          items.push({
            ...item,
            ops: [
              // Добавленный keyint OBS подхватит сам при старте эфира, а убранный останется в
              // старом кодере: новый кодер (и смена профиля) нужен только для «Вернуть».
              { ...param('SimpleOutput', 'UseAdvanced', true), rebuildBack: true },
              param('SimpleOutput', 'x264Settings', `${rest ? `${rest} ` : ''}keyint=${Math.round(fps * KEYINT_SEC)}`),
            ],
          });
        } else items.push({ ...item, then: undefined, howto: encoderHowto({ kbps: Math.max(out.kbps, pick.kbps || 0), nvenc: /nvenc/.test(out.encoder), mode: 'Simple' }) });
      }
    }

    if (out.audioKbps < AUDIO_MIN_KBPS) {
      items.push({
        id: 'audio',
        title: `Звук сжат до ${out.audioKbps} — глухо`,
        why: 'Голос и музыка звучат как через телефонную трубку.',
        then: `Станет ${AUDIO_KBPS}.`,
        ops: [{ ...param(...out.audioKey, AUDIO_KBPS) }],
      });
    } else if (twitch && out.audioKbps > AUDIO_KBPS) {
      items.push({
        id: 'audio',
        title: `Битрейт звука ${out.audioKbps} — больше, чем просит Twitch`,
        why: 'Разницы не слышно, а место отнято у картинки.',
        then: `Станет ${AUDIO_KBPS}.`,
        ops: [{ ...param(...out.audioKey, AUDIO_KBPS) }],
      });
    }
  }

  // --- Источник камеры ---
  for (const src of watched) {
    const wrong = [];
    const set = {};
    if (src.settings.reconnect_delay_sec > RECONNECT_OK_SEC) {
      wrong.push(`после обрыва ждёт ${src.settings.reconnect_delay_sec} с`);
      set.reconnect_delay_sec = CAMERA_SETTINGS.reconnect_delay_sec;
    }
    if (src.settings.restart_on_activate) {
      wrong.push('перезапускается при каждом показе сцены');
      set.restart_on_activate = CAMERA_SETTINGS.restart_on_activate;
    }
    if (src.settings.close_when_inactive) {
      wrong.push('отключается на скрытой сцене');
      set.close_when_inactive = CAMERA_SETTINGS.close_when_inactive;
    }
    if (wrong.length) {
      items.push({
        id: `source:${src.name}`,
        title: `Камера «${src.name}» медленно возвращается`,
        why: `Зритель видит чёрный экран: источник ${wrong.join(', ')}.`,
        then: 'Вернётся на несколько секунд раньше и не мигнёт при смене сцен.',
        // Любая правка настроек сетевого источника заставляет OBS открыть ссылку заново —
        // это 1–5 с чёрного. В эфире можно, только пока камеры нет на экране.
        live: !src.active,
        ops: [{ type: 'input', input: src.name, inputUuid: src.uuid, settings: set }],
      });
    }

    const places = src.places.map((p) => ({ ...p, fix: placeFix(p.transform, { width: s.video.baseWidth, height: s.video.baseHeight }, p.alone) })).filter((p) => p.fix);
    const op = (p) => ({ type: 'transform', scene: p.scene, sceneUuid: p.sceneUuid, itemId: p.itemId, input: src.name, inputUuid: src.uuid, values: p.fix.values });
    const full = places.filter((p) => p.fix.kind === 'full');
    const pin = places.filter((p) => p.fix.kind === 'pin');
    if (places.some((p) => p.fix.kind === 'ask' && p.visible)) {
      notes.push({ id: `small:${src.name}`, text: `Камера «${src.name}» меньше экрана. Если она должна быть на весь экран, выдели её в OBS и нажми Ctrl+F. Если так и задумано, ничего не делай.` });
    }
    // Сцену, которую зрители видят прямо сейчас, на ходу не двигаем.
    const offAir = (list) => list.every((p) => !p.onAir);
    if (full.length) {
      items.push({
        id: `full:${src.name}`,
        title: `Камера «${src.name}» меньше экрана`,
        why: 'Стоит в углу, вокруг неё чёрное поле.',
        then: 'Растянется на весь экран при любом качестве с телефона.',
        live: offAir(full),
        ops: full.map(op),
      });
    }
    if (pin.length) {
      items.push({
        id: `pin:${src.name}`,
        title: `Размер камеры «${src.name}» не закреплён`,
        why: 'Телефон сменит качество — камера на экране сожмётся или вылезет за край.',
        then: 'Останется там же и того же размера.',
        live: offAir(pin),
        ops: pin.map(op),
      });
    }

    // Под камерой пусто: эфир с телефона закончился (сам или через 5 с тишины) — источник
    // очищается, и зритель видит чёрный холст. Заставка снизу видна ровно тогда, а с первым кадром её снова
    // закрывает камера: ни сцену, ни источник не трогаем, ждать нечего (замер — п. 8 плана).
    // Где камера на экране, неизвестно (не в эфире, повёрнута) — молчим: заставка легла бы мимо.
    const bare = src.places.filter((p) => p.visible && p.covered === false && coverRect(p.transform));
    if (bare.length) {
      // Свою картинку человека кладём, только когда размер камеры закреплён: иначе камера
      // сменит размер с качеством телефона, и картинка выглянет из-под неё при живом эфире.
      const holder = bare.every((p) => p.transform.boundsType !== 'OBS_BOUNDS_NONE') ? s.placeholder : null;
      items.push({
        id: `layer:${src.name}`,
        title: 'Пропала связь — у зрителя чёрный экран',
        why: 'Пока телефон переподключается, на месте камеры пусто.',
        then: holder
          ? `Под камерой ляжет твоя заглушка «${holder.name}»: видна, только пока нет камеры.`
          : `Под камерой ляжет заставка «${PLACEHOLDER_TEXT}»: видна, только пока нет камеры.`,
        // Камеру не перезапускаем и не двигаем: при живой картинке зритель ничего не заметит.
        // Прямоугольник камеры читаем прямо перед правкой: «растянуть» могли сделать в то же нажатие.
        live: true,
        ops: bare.map((p) => ({
          type: 'layer', scene: p.scene, sceneUuid: p.sceneUuid, itemId: p.itemId, input: src.name, inputUuid: src.uuid, placeholder: holder || null,
        })),
      });
    }

    const hevc = src.codec ? /hevc|h265/i.test(src.codec) : null;
    if (src.flv && olderThan(s.version, HEVC_FLV_SINCE) && hevc !== false) {
      items.push({
        id: `hevc:${src.name}`,
        title: `OBS ${s.version} не покажет HEVC с телефона`,
        why: 'Звук будет, а вместо камеры — пусто.',
        howto: ['В OBS: Справка → Проверить обновления', `Нужна версия ${HEVC_FLV_SINCE.join('.')} или новее`],
      });
    }
  }
  if (!watched.length) notes.push({ id: 'no-camera', text: 'Камеры с телефона в OBS пока нет — добавь её в «Подключить телефон».' });

  // Во время эфира интернет видно по делу: OBS сам считает кадры, которые не пролезли.
  if (s.busy.stream && s.busy.skippedShare > 0.01) {
    notes.push({ id: 'skipped', bad: true, text: `Интернет не успевает: OBS выбросил ${Math.round(s.busy.skippedShare * 100)} % кадров. После эфира измерь отдачу.` });
  }

  const anyBusy = s.busy.stream || s.busy.record || s.busy.other;
  return {
    items: items.map((i) => ({ ...i, later: Boolean(i.ops && anyBusy && !i.live) })),
    notes,
    output: out,
    canMeasure: !eb && !s.service.lan,
  };
}

module.exports = { CAMERA_SETTINGS, assess, placeFix, coverRect, contains, cameraOpening, PLACEHOLDER_SCENE, PLACEHOLDER_TEXT, parseStreamUrl, pickKbps, hostOf, isLanHost, fpsFits, framesText, readOutput, AUDIO_KINDS, STILL_KINDS, WIDGET_URL };
