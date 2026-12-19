// Что в OBS портит картинку зрителю — только правила, без сети и без OBS: на входе
// снимок настроек (его собирает obs-picture.js), на выходе замечания и правки к ним.
// Числа — из замеров 19.12.2026 (docs/auto-quality-plan.md): 2500 кбит/с — 77 баллов
// VMAF, 6000 — 89–93, 1440p на 6000 хуже, чем 1080p.

// Телефон Bondcast снимает 24 к/с, если не попросили другого.
const PHONE_FPS = 24;
// Источник по умолчанию ждёт после обрыва 10 с; больше двух — уже заметно дольше, чем надо.
const RECONNECT_SEC = 1;
const RECONNECT_OK_SEC = 2;
const KEYINT_SEC = 2;
// OBS с нулём в «Интервале ключевых кадров» ставит их раз в 250 кадров.
const AUTO_KEYINT_FRAMES = 250;
// Скорость отдачи не мерили — больше этого сами не ставим.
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
const CAPTURE_KINDS = /^(game_capture|monitor_capture|window_capture|display_capture|screen_capture|macos-screen|xshm_input|xcomposite_input|pipewire-(desktop|window|screen|game))/;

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

function wantedKbps(height, fps) {
  if (height >= 1000) return 6000;
  if (height >= 800) return 5000;
  if (height >= 700) return fps >= 48 ? 4500 : 3500;
  return 2500;
}

// Сколько ставить: не больше, чем нужно картинке, и не больше, чем тянет интернет.
function pickKbps({ height, fps, uplinkMbps, audioKbps, lan }) {
  const want = wantedKbps(height, fps);
  if (lan) return { kbps: want, careful: false };
  if (!uplinkMbps) return { kbps: Math.min(want, CAREFUL_KBPS), careful: want > CAREFUL_KBPS };
  const room = Math.floor((uplinkMbps * 1000 * UPLINK_SHARE - audioKbps) / 100) * 100;
  return { kbps: Math.max(500, Math.min(want, room)), careful: false };
}

function encoderDefaultKbps(id, version) {
  if (/^obs_nvenc/.test(id)) return 10000;
  if (olderThan(version, [32, 0])) return 2500;
  return /qsv/.test(id) ? 5000 : 6000;
}

const fmtFps = (v) => String(Math.round(v * 100) / 100).replace('.', ',');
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
  // Известный сервис сам ставит ключевой кадр раз в 2 с; свой сервер — нет.
  const serviceKeyint = common && (!adv || p['AdvOut.ApplyServiceSettings'] !== 'false');
  let keyint = serviceKeyint ? KEYINT_SEC : 0;
  if (!serviceKeyint && !adv) {
    const own = p['SimpleOutput.UseAdvanced'] === 'true' && /x264/.test(encoder)
      ? /(?:^|[\s:])keyint=(\d+)/.exec(p['SimpleOutput.x264Settings'] || '') : null;
    keyint = own ? Number(own[1]) / fps : 0;
  } else if (file) {
    const set = Number(file.keyint_sec) || 0;
    keyint = serviceKeyint ? (set && set < KEYINT_SEC ? set : KEYINT_SEC) : set;
  }
  return {
    adv,
    // В расширенном режиме числа лежат в файле OBS. Не видим его — не гадаем.
    blind: adv && !file,
    encoder,
    x264: /x264/.test(encoder || ''),
    kbps: adv ? (file ? Number(file.bitrate) || encoderDefaultKbps(encoder, s.version) : null) : Number(p['SimpleOutput.VBitrate']),
    rate: adv ? (file ? String(file.rate_control || 'CBR').toUpperCase() : null) : 'CBR',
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

// «Отдачи хватает» и «частоты совпадают»: 60 к/с на 30 и 24 на 48 ложатся ровно.
function fpsFits(obsFps, sourceFps) {
  const even = (a, b) => { const r = a / b; return Math.round(r) >= 1 && Math.abs(r - Math.round(r)) < 0.002 * Math.round(r); };
  return even(obsFps, sourceFps) || even(sourceFps, obsFps);
}

const near = (a, b, share) => Math.abs(a - b) <= Math.max(2, Math.abs(b) * share);

// Как камера лежит в сцене. null — трогать нечего или нельзя (повёрнута, отражена, размеры неизвестны).
//   full — камера во весь экран (или должна быть), но сейчас меньше холста;
//   pin  — стоит верно, но размер не закреплён и прыгнет, когда телефон сменит качество.
function placeFix(t, canvas) {
  if (!t || t.boundsType !== 'OBS_BOUNDS_NONE') return null;
  if (Math.abs(t.rotation) > 0.01 || t.scaleX <= 0 || t.scaleY <= 0) return null;
  const corner = Math.abs(t.positionX) < 2 && Math.abs(t.positionY) < 2 && t.alignment === 5;
  const untouched = Math.abs(t.scaleX - 1) < 0.01 && Math.abs(t.scaleY - 1) < 0.01;
  const cropped = t.cropLeft || t.cropRight || t.cropTop || t.cropBottom;
  const toCanvas = {
    positionX: 0, positionY: 0, alignment: 5,
    boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsAlignment: 0, boundsWidth: canvas.width, boundsHeight: canvas.height,
  };
  if (!t.sourceWidth || !t.sourceHeight) return corner && untouched && !cropped ? { kind: 'full', values: toCanvas } : null;
  const w = t.scaleX * (t.sourceWidth - t.cropLeft - t.cropRight);
  const h = t.scaleY * (t.sourceHeight - t.cropTop - t.cropBottom);
  if (w < 1 || h < 1) return null;
  if (corner && near(w, canvas.width, 0.02) && near(h, canvas.height, 0.02)) return { kind: 'pin', values: toCanvas };
  const sameShape = Math.abs(t.sourceWidth / t.sourceHeight - canvas.width / canvas.height) < 0.05;
  if (corner && untouched && !cropped && sameShape && w < canvas.width) return { kind: 'full', values: toCanvas };
  return {
    kind: 'pin',
    values: {
      boundsType: Math.abs(t.scaleX / t.scaleY - 1) > 0.02 ? 'OBS_BOUNDS_STRETCH' : 'OBS_BOUNDS_SCALE_INNER',
      boundsAlignment: 0, boundsWidth: w, boundsHeight: h,
    },
  };
}

// Куда нажать руками — когда панель чисел не видит или поменять их не может.
function encoderHowto({ kbps, nvenc, mode }) {
  return [
    'В OBS: Настройки → Вывод',
    mode === 'Simple' ? 'Режим вывода: Расширенный, вкладка «Трансляция»' : 'Вкладка «Трансляция»',
    nvenc ? 'Кодировщик видео: NVIDIA NVENC H.264' : null,
    `Управление битрейтом: CBR, битрейт: ${kbps}`,
    `Интервал ключевых кадров: ${KEYINT_SEC}`,
  ].filter(Boolean);
}

// Замечание: id — по нему приходит «Исправить»; title — что не так; why — чем плохо зрителю;
// then — что станет; ops — правки (нет — инструкция howto); live: true — можно прямо в эфире.
function assess(s) {
  const items = [];
  const notes = [];
  const out = readOutput(s);
  const eb = s.service.enhanced;
  const twitch = s.service.name === 'Twitch';
  const uplink = s.uplink && s.uplink.mbps;

  // --- Частота: от неё зависит ключевой кадр в простом режиме, поэтому первой ---
  const watched = s.sources.filter((x) => x.stream);
  const sourceFps = (watched.find((x) => x.fps) || {}).fps || PHONE_FPS;
  let fps = out.fps;
  if (watched.length && !fpsFits(out.fps, sourceFps)) {
    if (s.capture.length) {
      notes.push({
        id: 'fps',
        text: `OBS на ${fmtFps(out.fps)} к/с, камера на ${sourceFps}. В сценах есть захват экрана или игры — не меняю: игре важнее плавность, а повтор кадров камеры почти не виден.`,
      });
    } else {
      fps = sourceFps;
      items.push({
        id: 'fps',
        title: `OBS на ${fmtFps(out.fps)} к/с, а камера на ${sourceFps}`,
        why: 'Кадры повторяются неровно — на ходу картинка дёргается.',
        then: `OBS будет на ${sourceFps} к/с.`,
        ops: [{ type: 'fps', num: sourceFps, den: 1 }],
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
        ? 'Без Enhanced Broadcasting Twitch даёт 6000 кбит/с — для 1440p мало, выходит хуже, чем 1080p.'
        : `${out.kbps} кбит/с для 1440p мало — выходит хуже, чем 1080p.`,
      then: 'Зритель получит чёткие 1080p. Сцены не изменятся.',
      ops: out.rescaled
        ? [param('AdvOut', 'RescaleRes', `${even(out.width)}x${even(out.height)}`)]
        : [{ type: 'size', width: even(out.width), height: even(out.height) }],
    });
  }

  // --- Битрейт, кодер, ключевой кадр. С Enhanced Broadcasting всё это выбирает Twitch ---
  if (eb) {
    notes.push({ id: 'eb', text: 'Enhanced Broadcasting включён: кодер, битрейт и размер выбирает Twitch.' });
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
      const total = out.kbps + out.audioKbps;
      const tooMuch = uplink && !s.service.lan && total > uplink * 1000 * UPLINK_LIMIT && pick.kbps < out.kbps;
      if (tooMuch) {
        items.push({
          id: 'bitrate',
          title: `Битрейт ${out.kbps} — больше, чем тянет интернет`,
          why: `Отдача ${fmtFps(uplink)} Мбит/с. Эфир будет замирать и рваться.`,
          then: `Станет ${pick.kbps}, с запасом.`,
          ops: [setKbps(pick.kbps)],
        });
      } else if (out.kbps < pick.kbps * 0.85) {
        items.push({
          id: 'bitrate',
          title: `Битрейт ${out.kbps} — мало`,
          why: 'На ходу и в толпе картинка рассыпается в квадраты.',
          then: pick.careful
            ? `Станет ${pick.kbps}, с запасом. Измерь интернет ниже — может, потянет и больше.`
            : `Станет ${pick.kbps}.`,
          ops: [setKbps(pick.kbps)],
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
            then: 'Сжимать будет видеокарта, кодер NVENC.',
            ops: [
              file({ rate_control: 'CBR', bitrate: out.kbps, keyint_sec: KEYINT_SEC }, true),
              { ...param('AdvOut', 'Encoder', nvencId), rebuild: true },
            ],
          });
        } else if (!out.common) {
          // Простой режим со своим сервером: ключевой кадр задать можно только процессорному
          // кодеру. Видеокарта тут ценой кадра раз в 10 с — поэтому руками в расширенном.
          items.push({ ...item, howto: encoderHowto({ kbps: pick.kbps, nvenc: true, mode: 'Simple' }) });
        } else {
          items.push({
            ...item,
            then: 'Сжимать будет видеокарта, кодер NVENC.',
            ops: [{ ...param('SimpleOutput', 'StreamEncoder', nvencId), rebuild: true, verify: true }],
          });
        }
      }

      if (out.rate !== 'CBR') {
        items.push({
          id: 'cbr',
          title: `Битрейт скачет (${out.rate})`,
          why: 'На всплесках эфир подвисает: площадки и интернет ждут ровный поток.',
          then: 'Битрейт станет ровным, CBR.',
          ops: [file({ rate_control: 'CBR' })],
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
              // Без нового кодера «Вернуть» не сработает: keyint в старом остался бы до перезапуска OBS.
              { ...param('SimpleOutput', 'UseAdvanced', true), rebuild: true },
              param('SimpleOutput', 'x264Settings', `${rest ? `${rest} ` : ''}keyint=${Math.round(fps * KEYINT_SEC)}`),
            ],
          });
        } else items.push({ ...item, then: undefined, howto: encoderHowto({ kbps: Math.max(out.kbps, pick.kbps), nvenc: /nvenc/.test(out.encoder), mode: 'Simple' }) });
      }
    }

    if (out.audioKbps < AUDIO_MIN_KBPS) {
      items.push({
        id: 'audio',
        title: `Звук ${out.audioKbps} кбит/с — глухо`,
        why: 'Голос и музыка звучат как через телефонную трубку.',
        then: `Станет ${AUDIO_KBPS}.`,
        ops: [{ ...param(...out.audioKey, AUDIO_KBPS) }],
      });
    } else if (twitch && out.audioKbps > AUDIO_KBPS) {
      items.push({
        id: 'audio',
        title: `Звук ${out.audioKbps} кбит/с — больше, чем просит Twitch`,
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
      set.reconnect_delay_sec = RECONNECT_SEC;
    }
    if (src.settings.restart_on_activate) {
      wrong.push('перезапускается при каждом показе сцены');
      set.restart_on_activate = false;
    }
    if (src.settings.close_when_inactive) {
      wrong.push('отключается на скрытой сцене');
      set.close_when_inactive = false;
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
        ops: [{ type: 'input', input: src.name, settings: set }],
      });
    }

    const places = src.places.map((p) => ({ ...p, fix: placeFix(p.transform, { width: s.video.baseWidth, height: s.video.baseHeight }) })).filter((p) => p.fix);
    const op = (p) => ({ type: 'transform', scene: p.scene, itemId: p.itemId, input: src.name, values: p.fix.values });
    const full = places.filter((p) => p.fix.kind === 'full');
    const pin = places.filter((p) => p.fix.kind === 'pin');
    if (full.length) {
      items.push({
        id: `full:${src.name}`,
        title: `Камера «${src.name}» меньше экрана`,
        why: 'Стоит в углу, вокруг неё чёрное поле.',
        then: 'Растянется на весь экран при любом качестве с телефона.',
        live: true,
        ops: full.map(op),
      });
    }
    if (pin.length) {
      items.push({
        id: `pin:${src.name}`,
        title: `Размер камеры «${src.name}» не закреплён`,
        why: 'Телефон сменит качество — камера на экране сожмётся или вылезет за край.',
        then: 'Останется там же и того же размера.',
        live: true,
        ops: pin.map(op),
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

module.exports = { assess, placeFix, parseStreamUrl, pickKbps, isLanHost, fpsFits, readOutput, CAPTURE_KINDS };
