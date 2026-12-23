// --- Раздел «Данные об эфире» ---------------------------------------------------
// Что было со связью во время эфира: строки с телефона и то, что в ту же секунду видел
// сервер, на одной шкале времени. Данные отдаёт контейнер telemetry через панель
// (panel/telemetry.js), формат — docs/telemetry.md. Подключается после app.js и берёт
// оттуда escapeHtml, setHtml, switchHtml, разделы и разбор закрытого порта.

// --- Данные одного эфира ----------------------------------------------------------

// Пропуск длиннее этого — не линия, а разрыв: данных за это время нет.
const TELE_GAP_MS = 5000;
// SRS придерживает видео не меньше, чем на столько (recvlatency в srs.conf): на записи
// кадр стоит позже той секунды, когда телефон его отправил.
const TELE_SERVER_LATENCY_MS = 1500;
const TELE_COUNTERS = ['lost', 'ret', 'drop'];

function teleCreateData(part) {
  const data = {
    info: part.info,
    t: [], ph: [], cols: {}, rates: { lost: [], ret: [], drop: [] }, last: {}, links: [], events: [],
    server: { t: [], kb: [] }, srt: { t: [], recv: [], loss: [], drop: [] },
  };
  teleAppend(data, part);
  return data;
}

// Дописывает порцию живого обновления. Время телефона сразу приводим к часам сервера.
function teleAppend(data, part) {
  data.info = part.info;
  const clock = part.info.clock || 0;
  const { phone, server } = part;
  const base = data.t.length;

  phone.t.forEach((raw, i) => {
    const prev = data.t.length ? data.t[data.t.length - 1] : -Infinity;
    // Часы телефона могли подвести назад — поиск по времени ждёт возрастания.
    const t = Math.max(raw + clock, prev + 1);
    data.t.push(t);
    // Счётчики копятся с начала соединения: на график идёт прирост за секунду, а после
    // переподключения счёт начинается заново.
    for (const key of TELE_COUNTERS) {
      const v = phone[key][i];
      const was = data.last[key];
      let rate = null;
      if (v != null && was != null && t - prev <= TELE_GAP_MS) rate = ((v >= was ? v - was : v) * 1000) / Math.max(t - prev, 500);
      if (v != null) data.last[key] = v;
      data.rates[key].push(rate);
    }
  });
  for (const v of phone.ph) data.ph.push(v);
  for (const key of Object.keys(phone)) {
    if (['t', 'ph', 'links', 'events', ...TELE_COUNTERS].includes(key)) continue;
    if (!data.cols[key]) data.cols[key] = new Array(base).fill(null);
    for (const v of phone[key]) data.cols[key].push(v);
  }

  for (const link of phone.links) {
    let own = data.links.find((l) => l.id === link.id);
    if (!own) {
      own = { id: link.id, n: link.n, no: link.no, up: new Array(base).fill(null), kb: new Array(base).fill(null), q: new Array(base).fill(null) };
      data.links.push(own);
    }
    for (const key of ['up', 'kb', 'q']) for (const v of link[key]) own[key].push(v);
  }
  for (const own of data.links) {
    for (const key of ['up', 'kb', 'q']) while (own[key].length < data.t.length) own[key].push(null);
    // Две сети одного вида различаем номером, одну — незачем.
    own.twin = data.links.filter((l) => l.n === own.n).length > 1;
  }

  for (const e of phone.events) data.events.push({ ...e, t: e.t + clock });
  for (const e of server.events) data.events.push(e);
  data.events.sort((a, b) => a.t - b.t);
  for (const key of ['t', 'kb']) for (const v of server[key]) data.server[key].push(v);
  for (const key of ['t', 'recv', 'loss', 'drop']) for (const v of server.srt[key]) data.srt[key].push(v);
}

function teleBounds(data) {
  const all = [data.t, data.server.t].filter((list) => list.length);
  if (!all.length) return [data.info.start, Math.max(data.info.end, data.info.start + 60000)];
  const from = Math.min(...all.map((list) => list[0]));
  const to = Math.max(...all.map((list) => list[list.length - 1]));
  return [from, Math.max(to, from + 10000)];
}

// Первый индекс с временем не раньше t.
function teleIndex(list, t) {
  let lo = 0;
  let hi = list.length;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (list[mid] < t) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

// Ближайшая точка, но не дальше maxDist: показывать значение минутной давности — врать.
function teleNearest(list, t, maxDist) {
  const i = teleIndex(list, t);
  const pick = i > 0 && (i === list.length || t - list[i - 1] < list[i] - t) ? i - 1 : i;
  return pick < list.length && Math.abs(list[pick] - t) <= maxDist ? pick : -1;
}

// --- Слова -------------------------------------------------------------------------

const TELE_LINKS = { WIFI: 'Wi-Fi', CELLULAR: 'Сотовая', ETHERNET: 'Кабель', RELAY: 'Bondlink', UNKNOWN: 'Сеть' };
const teleLinkName = (link) => {
  const name = TELE_LINKS[link.n] || link.n || 'Сеть';
  return link.twin ? `${name} ${link.no}` : name;
};
const TELE_HEAT = ['не грелся', 'тёплый', 'греется', 'горячий', 'очень горячий', 'перегрев', 'вот-вот выключится'];

// Причина из приложения («down:rtt=240/50») — словами; цифры оставляем, по ним ищут причину.
const TELE_WHY = {
  loss: 'много потерь', rtt: 'выросла задержка', sndBuf: 'телефон не успевает отправлять',
  drop: 'часть видео не успела уйти и выброшена', link: 'пропала одна из сетей',
};
function teleWhy(m) {
  // «down:link -50%» и «down:drop» — без знака равенства, «queue=» стоит вторым числом.
  const [, key, rest] = /^down:(\w+)[= ]?(.*)$/.exec(m || '') || [];
  return TELE_WHY[key] ? TELE_WHY[key] + (rest ? ` (${rest.replace(' queue=', ', очередь ')})` : '') : m;
}

// Битрейт возвращается мелкими шагами, по два в секунду: без склейки за ними не видно важного.
function teleMergeRaises(events) {
  const out = [];
  for (const e of events) {
    const last = out[out.length - 1];
    const raise = e.e === 'abr' && e.to > e.from;
    if (raise && last && last.raise && e.t - last.t < 15000) Object.assign(last, { t: e.t, to: e.to });
    else out.push(raise ? { ...e, raise, since: e.t } : e);
  }
  return out;
}

// Вид события → что случилось словами. kind — цвет точки: bad, wait или ok.
function teleEventText(e) {
  const linkOf = () => TELE_LINKS[e.n] || e.n || 'Сеть';
  const mbps = (kb) => teleNum(kb / 1000, 1);
  switch (e.e) {
    case 'phase':
      if (e.ph === 'live') return { kind: 'ok', text: 'Эфир пошёл' };
      if (e.ph === 'retry') return { kind: 'bad', text: `Обрыв, телефон подключается заново${e.attempt > 1 ? ` (попытка ${e.attempt})` : ''}`, more: e.m };
      return { kind: '', text: 'Телефон подключается', more: e.m };
    case 'abr':
      return e.to < e.from
        ? { kind: 'wait', text: `Битрейт снижен: ${mbps(e.from)} → ${mbps(e.to)} Мбит/с`, more: teleWhy(e.m) }
        : { kind: '', text: `Битрейт поднят: ${mbps(e.from)} → ${mbps(e.to)} Мбит/с`, more: e.t - e.since >= 1000 ? `за ${teleDuration(e.t - e.since)}` : '' };
    case 'link_up': return { kind: 'ok', text: `${linkOf()}: сеть появилась` };
    case 'link_down': return { kind: 'bad', text: `${linkOf()}: сеть пропала` };
    case 'link_dead': return { kind: 'bad', text: `${linkOf()}: сеть есть, но не отвечает` };
    case 'link_back': return { kind: 'ok', text: `${linkOf()}: снова отвечает` };
    case 'link_spare': return { kind: 'wait', text: `${linkOf()}: отстаёт, ушла в запас`, more: 'эфир несёт другая сеть' };
    case 'link_work': return { kind: 'ok', text: `${linkOf()}: снова несёт эфир` };
    case 'thermal': return { kind: e.th >= 3 ? 'bad' : e.th >= 2 ? 'wait' : '', text: `Телефон ${e.th === 0 ? 'остыл' : TELE_HEAT[e.th] || `нагрелся до уровня ${e.th}`}` };
    case 'limits': {
      const more = [e.min && e.max ? `битрейт ${mbps(e.min)}–${mbps(e.max)} Мбит/с` : '', e.latency ? `задержка ${e.latency} мс` : '', e.abr === false ? 'автобитрейт выключен' : ''];
      return { kind: '', text: 'Поменялись настройки', more: more.filter(Boolean).join(', ') };
    }
    case 'end': return { kind: '', text: 'Эфир закончен' };
    case 'srtla_reg': return { kind: 'ok', text: 'Сервер: подключилась сеть', port: e.p };
    case 'srtla_timeout': return { kind: 'bad', text: 'Сервер: сеть замолчала', port: e.p };
    case 'srtla_fail': return { kind: 'wait', text: 'Сервер: сеть не приняли', port: e.p };
    case 'srtla_weak': return { kind: 'wait', text: 'Сервер: сеть отвечает с перебоями', port: e.p };
    case 'srtla_ok': return { kind: 'ok', text: 'Сервер: сеть восстановилась', port: e.p };
    case 'srtla_gone': return { kind: 'bad', text: 'Сервер: не осталось ни одной сети' };
    case 'srtla_full': return { kind: 'bad', text: 'Сервер не успевает разбирать поток' };
    default: return { kind: '', text: String(e.e), more: e.m };
  }
}

function teleNum(v, digits = 0) {
  return v == null ? '—' : v.toLocaleString('ru-RU', { minimumFractionDigits: digits, maximumFractionDigits: digits });
}
const telePad = (n) => String(n).padStart(2, '0');
function teleClock(ms, seconds = true) {
  const d = new Date(ms);
  return `${telePad(d.getHours())}:${telePad(d.getMinutes())}${seconds ? `:${telePad(d.getSeconds())}` : ''}`;
}
function teleDay(ms) {
  const d = new Date(ms);
  const year = d.getFullYear() === new Date().getFullYear() ? {} : { year: 'numeric' };
  return d.toLocaleDateString('ru-RU', { day: 'numeric', month: 'short', ...year });
}
function teleDuration(ms) {
  const s = Math.max(0, Math.round(ms / 1000));
  if (s < 60) return `${s} с`;
  const m = Math.floor(s / 60);
  if (m < 10 && s % 60) return `${m} мин ${s % 60} с`;
  return m < 60 ? `${m} мин` : `${Math.floor(m / 60)} ч ${telePad(m % 60)} мин`;
}
function teleSize(bytes) {
  if (bytes >= 1024 ** 3) return `${teleNum(bytes / 1024 ** 3, bytes >= 10 * 1024 ** 3 ? 0 : 1)} ГБ`;
  if (bytes >= 1024 ** 2) return `${teleNum(bytes / 1024 ** 2, bytes >= 10 * 1024 ** 2 ? 0 : 1)} МБ`;
  return `${Math.ceil(bytes / 1024)} КБ`;
}

// --- Графики -------------------------------------------------------------------------

const teleCss = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
const TELE_PAD = { left: 44, right: 10, top: 8, bottom: 20 };
const TELE_HEIGHT = 132;

// Круглый шаг сетки: 1, 2 или 5 на степень десяти, не больше трёх линий.
function teleStep(max) {
  const raw = max / 3;
  const pow = 10 ** Math.floor(Math.log10(raw));
  return [1, 2, 5, 10].map((k) => k * pow).find((step) => step >= raw * 0.999);
}

const TELE_TIME_STEPS = [5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 14400, 28800, 86400].map((s) => s * 1000);

function teleTimeTicks(from, to, width) {
  const step = TELE_TIME_STEPS.find((s) => ((to - from) / s) * 64 <= width) || TELE_TIME_STEPS[TELE_TIME_STEPS.length - 1];
  const shift = new Date(from).getTimezoneOffset() * 60000; // деления — по местным часам
  const ticks = [];
  for (let t = Math.ceil((from - shift) / step) * step + shift; t <= to; t += step) ticks.push(t);
  return { ticks, seconds: step < 60000 };
}

function teleCanvas(canvas, height) {
  const width = canvas.clientWidth;
  const dpr = window.devicePixelRatio || 1;
  canvas.width = Math.round(width * dpr);
  canvas.height = Math.round(height * dpr);
  canvas.style.height = `${height}px`;
  const ctx = canvas.getContext('2d');
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.font = `11px ${getComputedStyle(document.body).fontFamily}`;
  return { ctx, width };
}

function teleClip(ctx, width, height) {
  ctx.save();
  ctx.beginPath();
  ctx.rect(TELE_PAD.left, 0, width - TELE_PAD.left - TELE_PAD.right, height);
  ctx.clip();
}

// На экране точек меньше, чем секунд в эфире. Каждый столбик пикселей рисуем от
// минимума до максимума: короткий провал или всплеск не теряется при любом масштабе.
function teleLine(ctx, { t: times, v: values, gap = TELE_GAP_MS }, from, to, x, y, color) {
  const start = Math.max(0, teleIndex(times, from) - 1);
  const end = Math.min(times.length, teleIndex(times, to) + 1);
  ctx.beginPath();
  let pen = false;
  let col = null;
  let prevT = null;
  const flush = () => {
    if (!col) return;
    if (pen) ctx.lineTo(col.x, y(col.first));
    else ctx.moveTo(col.x, y(col.first));
    // Одиночная точка между разрывами: линии нулевой длины не видно.
    if (!pen && col.n === 1) ctx.lineTo(col.x + 1, y(col.first));
    pen = true;
    if (col.n > 1) {
      ctx.lineTo(col.x, y(col.min));
      ctx.lineTo(col.x, y(col.max));
      ctx.lineTo(col.x, y(col.last));
    }
    col = null;
  };
  for (let i = start; i < end; i++) {
    const v = values[i];
    if (v == null || (prevT != null && times[i] - prevT > gap)) {
      flush();
      pen = false;
    }
    prevT = times[i];
    if (v == null) continue;
    const px = Math.round(x(times[i]) * 2) / 2;
    if (col && col.x === px) {
      col.min = Math.min(col.min, v);
      col.max = Math.max(col.max, v);
      col.last = v;
      col.n += 1;
    } else {
      flush();
      col = { x: px, first: v, last: v, min: v, max: v, n: 1 };
    }
  }
  flush();
  ctx.strokeStyle = color;
  ctx.lineWidth = 1.75;
  ctx.lineJoin = 'round';
  ctx.lineCap = 'round';
  ctx.stroke();
}

// Ряды каждого графика. Цвет закреплён за смыслом ряда, а не за местом в списке.
function teleCharts(data) {
  const mbit = (v) => teleNum(v / 1000, 1);
  const whole = (v) => teleNum(v);
  // Статистика SRT — сумма за 10 секунд: рисуем ступенькой на весь свой отрезок.
  const srt = (key) => {
    const t = [];
    const v = [];
    data.srt.t.forEach((at, i) => {
      const value = data.srt[key][i] == null ? null : data.srt[key][i] / 10;
      t.push(Math.max(at - 10000, t.length ? t[t.length - 1] : -Infinity), at);
      v.push(value, value);
    });
    return { t, v, gap: 15000, near: 10000 };
  };
  const own = (key) => ({ t: data.t, v: data.cols[key] || [] });
  const links = (key) => data.links.map((l, i) => ({ name: teleLinkName(l), color: `--chart-${(i % 5) + 1}`, t: data.t, v: l[key] }));
  const bufferKey = (data.cols.bufx || []).some((v) => v != null) ? 'bufx' : 'buf';
  return [
    {
      id: 'rate', title: 'Битрейт', unit: 'Мбит/с', scale: 1000, format: mbit, floor: 1000,
      series: [
        { name: 'Задан', color: '--chart-1', ...own('br') },
        { name: 'Уходит с телефона', color: '--chart-2', ...own('snd') },
        { name: 'Дошло до сервера', color: '--chart-3', t: data.server.t, v: data.server.kb },
      ],
    },
    {
      id: 'delay', title: 'Задержка и буфер', unit: 'мс', scale: 1, format: whole, floor: 100,
      hint: 'Буфер — сколько видео ждёт отправки в телефоне. Растёт — сеть не успевает.',
      series: [
        { name: 'Буфер', color: '--chart-1', ...own(bufferKey) },
        { name: 'Задержка', color: '--chart-2', ...own('rtt') },
      ],
    },
    { id: 'linkRate', title: 'Скорость сетей', unit: 'Мбит/с', scale: 1000, format: mbit, floor: 1000, series: links('kb') },
    { id: 'linkQueue', title: 'Очередь в сетях', unit: 'мс', scale: 1, format: whole, floor: 100, hint: 'Сколько пакет ждёт, прежде чем уйти в эту сеть.', series: links('q') },
    {
      id: 'loss', title: 'Потери', unit: 'пакетов/с', scale: 1, format: (v) => teleNum(v, v > 0 && v < 10 ? 1 : 0), floor: 6,
      hint: 'Потерянное телефон шлёт ещё раз. «Опоздало» — не успело даже со второй попытки: это квадраты и рывки на картинке.',
      series: [
        { name: 'Терял телефон', color: '--chart-1', t: data.t, v: data.rates.lost },
        { name: 'Не хватало серверу', color: '--chart-3', ...srt('loss') },
        { name: 'Опоздало', color: '--chart-2', ...srt('drop') },
      ],
    },
  ].map((chart) => ({ ...chart, series: chart.series.filter((s) => s.v.some((v) => v != null)) }));
}

function teleDrawTime(ctx, from, to, x, width, height) {
  const { ticks, seconds } = teleTimeTicks(from, to, width - TELE_PAD.left - TELE_PAD.right);
  ctx.textAlign = 'center';
  ctx.textBaseline = 'bottom';
  ctx.fillStyle = teleCss('--text-muted');
  for (const t of ticks) {
    const px = x(t);
    if (px >= TELE_PAD.left + 14 && px <= width - 26) ctx.fillText(teleClock(t, seconds), px, height - 2);
  }
}

function teleDrawChart(canvas, chart, from, to) {
  const { ctx, width } = teleCanvas(canvas, TELE_HEIGHT);
  const bottom = TELE_HEIGHT - TELE_PAD.bottom;
  const x = (t) => TELE_PAD.left + ((t - from) / (to - from)) * (width - TELE_PAD.left - TELE_PAD.right);
  let max = chart.floor;
  for (const s of chart.series) {
    for (let i = teleIndex(s.t, from); i < s.t.length && s.t[i] <= to; i++) if (s.v[i] > max) max = s.v[i];
  }
  const step = teleStep(max);
  const top = Math.ceil((max / step) * 0.999) * step;
  const y = (v) => bottom - (Math.max(0, v) / top) * (bottom - TELE_PAD.top);

  ctx.fillStyle = teleCss('--text-muted');
  ctx.strokeStyle = teleCss('--divider');
  ctx.lineWidth = 1;
  ctx.textAlign = 'right';
  ctx.textBaseline = 'middle';
  for (let v = 0; v <= top + step / 2; v += step) {
    const py = Math.round(y(v)) + 0.5;
    ctx.beginPath();
    ctx.moveTo(TELE_PAD.left, py);
    ctx.lineTo(width - TELE_PAD.right, py);
    ctx.stroke();
    ctx.fillText(teleNum(v / chart.scale, step < chart.scale ? 1 : 0), TELE_PAD.left - 8, py);
  }
  teleDrawTime(ctx, from, to, x, width, TELE_HEIGHT);
  teleClip(ctx, width, TELE_HEIGHT);
  // Первый в подписи — поверх остальных: заданный битрейт виден и там, где линии совпали.
  // У потерь наоборот: главное — то, что до картинки не дошло.
  for (const s of chart.id === 'loss' ? chart.series : [...chart.series].reverse()) teleLine(ctx, s, from, to, x, y, teleCss(s.color));
  ctx.restore();
}

// --- Полосы событий --------------------------------------------------------------------

const TELE_LANE = 24; // та же высота — у подписей .tele-lanes span

// Отрезки, на которых значение держится: [{ from, to, v }].
function teleSpans(times, values) {
  const spans = [];
  let cur = null;
  for (let i = 0; i < times.length; i++) {
    const gap = i > 0 && times[i] - times[i - 1] > TELE_GAP_MS;
    if (!cur || gap || values[i] !== cur.v) {
      if (cur && !gap) cur.to = times[i];
      cur = { from: times[i], to: times[i] + 1000, v: values[i] };
      spans.push(cur);
    } else {
      cur.to = times[i] + 1000;
    }
  }
  return spans;
}

function teleLanes(data) {
  const lane = (name, values, colorOf) => ({ name, spans: teleSpans(data.t, values).map((s) => ({ ...s, color: colorOf(s.v) })).filter((s) => s.color) });
  const lanes = [lane('Эфир', data.ph, (v) => ({ 0: '--warn', 1: '--green', 2: '--danger' }[v]))];
  for (const link of data.links) {
    // Пропавшую сеть телефон из списка убирает. Пока эфир идёт, это «сети нет», а не «не знаем».
    let seen = false;
    const up = link.up.map((v, i) => {
      seen = seen || v != null;
      return v == null && seen && data.ph[i] === 1 ? 0 : v;
    });
    lanes.push(lane(teleLinkName(link), up, (v) => ({ 0: '--danger', 1: '--green' }[v])));
  }
  const downs = data.events.filter((e) => e.e === 'abr' && e.to < e.from);
  if (downs.length) lanes.push({ name: 'Битрейт снижен', marks: downs.map((e) => e.t) });
  const heat = data.cols.th || [];
  if (heat.some((v) => v > 0)) lanes.push(lane('Нагрев телефона', heat, (v) => (v >= 3 ? '--danger' : v >= 1 ? '--warn' : null)));
  return lanes;
}

function teleDrawLanes(canvas, lanes, from, to) {
  const height = lanes.length * TELE_LANE + TELE_PAD.bottom;
  const { ctx, width } = teleCanvas(canvas, height);
  const x = (t) => TELE_PAD.left + ((t - from) / (to - from)) * (width - TELE_PAD.left - TELE_PAD.right);
  teleClip(ctx, width, height);
  lanes.forEach((lane, row) => {
    const top = row * TELE_LANE + 14;
    ctx.fillStyle = teleCss('--divider');
    ctx.fillRect(TELE_PAD.left, top + 2, width, 2);
    const spans = (lane.spans || []).filter((s) => s.to >= from && s.from <= to);
    // Плохое — поверх и не тоньше двух пикселей: обрыв в три секунды виден и на трёх часах.
    for (const calm of [true, false]) {
      ctx.globalAlpha = calm ? 0.5 : 1;
      for (const s of spans) {
        if ((s.color === '--green') !== calm) continue;
        ctx.fillStyle = teleCss(s.color);
        const left = x(s.from);
        ctx.fillRect(left, top, Math.max(calm ? 0.5 : 2, x(s.to) - left), 6);
      }
    }
    ctx.fillStyle = teleCss('--warn');
    for (const t of lane.marks || []) {
      if (t >= from && t <= to) ctx.fillRect(x(t) - 1, top - 1, 2, 8);
    }
  });
  ctx.restore();
  teleDrawTime(ctx, from, to, x, width, height);
}

// --- Состояние раздела --------------------------------------------------------------------

const teleBodyEl = document.getElementById('telemetryBody');
const teleVideoEl = document.getElementById('telemetryVideo');
const teleAccessEl = document.getElementById('telemetryAccess');
const teleErrorEl = document.getElementById('telemetryError');
const TELE_LIST_SHORT = 5;
const TELE_BRIEF_MS = 15 * 60 * 1000;
// Столько ждём данных от незаконченного эфира: на плохой сети телефон шлёт раз в две минуты.
const TELE_SILENT_MS = 10 * 60 * 1000;
// Опрос списка: раздел открыт — часто, закрыт — изредка, только ради пароля в QR-коде.
const TELE_POLL_MS = 4000;
const TELE_POLL_HIDDEN_MS = 60 * 1000;

let teleOverview = null; // null — ещё не спросили
let telePolledAt = 0;
let teleSelected = null;
let teleData = null;
let teleView = null; // { from, to } — приближенный кусок; null — весь эфир
let teleTail = 0; // мс от конца живого эфира; 0 — весь
let teleSource = null;
let teleLoadGen = 0;
let teleListOpen = false;
let teleVideosOpen = false;
let teleConfirm = null; // какое удаление ждёт второго щелчка
let telePassword = null;
let telePort = null; // { checking: true } или { data }
let teleError = '';

const teleOpen = () => uiState.section === 'telemetry';

async function teleFetch(url, options) {
  const res = await fetch(url, options);
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(body.error || `сервер ответил ${res.status}`);
  return body;
}

async function telePoll() {
  telePolledAt = Date.now();
  try {
    teleOverview = await teleFetch('/api/telemetry');
  } catch (e) {
    teleOverview = { online: false, sessions: [], videos: [] };
  }
  // Сервис поднялся позже, чем страница получила QR-код: пароля в нём нет — просим новый.
  if (teleOverview.online && hostsLoaded && !connectionsHaveTelemetry) refreshConnections();
  if (!teleOpen()) return;
  const { online, sessions } = teleOverview;
  if (online && teleSelected && !sessions.some((s) => s.id === teleSelected)) teleClose();
  const own = sessions.find((s) => s.id === teleSelected);
  if (!teleSelected && sessions.length) teleSelect((sessions.find((s) => s.live) || sessions[0]).id);
  // Эфир замолчал и снова ожил, либо раздел открыли заново — догоняем.
  else if (own && own.live && teleData && !teleSource) teleSelect(teleSelected, true);
  teleRender();
}

function teleUnfollow() {
  if (teleSource) teleSource.close();
  teleSource = null;
}

function teleClose() {
  teleUnfollow();
  teleSelected = null;
  teleData = null;
  teleView = null;
  teleTail = 0;
}

async function teleSelect(id, keepView = false) {
  const gen = ++teleLoadGen;
  teleUnfollow();
  teleSelected = id;
  if (!keepView) {
    teleView = null;
    teleTail = 0;
  }
  teleRender();
  try {
    const part = await teleFetch(`/api/telemetry/sessions/${encodeURIComponent(id)}`);
    if (gen !== teleLoadGen) return;
    teleData = teleCreateData(part);
    teleError = '';
    if (part.info.live && teleOpen()) teleFollow(id, part.cursor);
  } catch (e) {
    if (gen !== teleLoadGen) return;
    teleData = null;
    teleError = e.message;
  }
  teleRender();
}

function teleFollow(id, cursor) {
  const source = new EventSource(`/api/telemetry/sessions/${encodeURIComponent(id)}/live?from=${encodeURIComponent(cursor)}`);
  teleSource = source;
  source.onmessage = (e) => {
    if (teleSource !== source || !teleData) return;
    const part = JSON.parse(e.data);
    teleAppend(teleData, part);
    if (!part.info.live) teleUnfollow();
    teleRender();
  };
  // Связь с панелью пропала — браузер переподключится сам и продолжит с последнего места.
  source.onerror = () => { if (source.readyState === EventSource.CLOSED && teleSource === source) teleSource = null; };
}

// --- Разметка --------------------------------------------------------------------------------

function teleSetupHtml() {
  return `
    <ol class="tele-steps">
      <li><span><b>Отсканируй код</b> в разделе <button type="button" class="tele-link" data-tele="connect">«Подключить телефон»</button> приложением Bondcast: пароль подставится сам.</span></li>
      <li><span>Там же, в настройках приложения, включи <b>«Отправлять данные об эфире»</b> и сохрани.</span></li>
      <li><span><b>Начни эфир.</b> Данные появятся здесь через несколько секунд.</span></li>
    </ol>`;
}

function teleSessionRow(s) {
  const title = `${teleDay(s.start)}, ${teleClock(s.start, false)}`;
  const about = [teleDuration(s.end - s.start), s.name, s.model, s.app && `версия ${s.app}`].filter(Boolean).join(' · ');
  const active = s.id === teleSelected;
  const state = s.live ? 'идёт сейчас' : s.ended ? '' : Date.now() - s.end < TELE_SILENT_MS ? 'жду данные' : 'оборвался';
  return `
    <button type="button" class="tele-session${active ? ' is-active' : ''}" data-session="${escapeHtml(s.id)}" aria-pressed="${active}">
      <span class="dot${s.live ? ' ok pulse' : ''}"></span>
      <span class="tele-session-txt"><b>${escapeHtml(title)}</b><span class="row-meta">${escapeHtml(about)}</span></span>
      <span class="row-meta">${state}</span>
    </button>`;
}

function teleTilesHtml(data) {
  const total = (list) => list.reduce((sum, v) => sum + (v || 0), 0);
  const recv = total(data.srt.recv);
  const dropped = total(data.srt.drop);
  const sent = (data.cols.snd || []).filter((v, i) => v != null && data.ph[i] === 1);
  const heat = (data.cols.th || []).reduce((max, v) => Math.max(max, v || 0), 0);
  const share = recv + dropped ? (dropped / (recv + dropped)) * 100 : 0;
  const tiles = [
    ['Средний битрейт', sent.length ? `${teleNum(total(sent) / sent.length / 1000, 1)} Мбит/с` : '—'],
    ['Опоздало пакетов', recv + dropped ? `${teleNum(share, share ? 2 : 0)} %` : '—'],
    ['Обрывов', teleNum(teleSpans(data.t, data.ph).filter((s) => s.v === 2).length)],
    ['Снижений битрейта', teleNum(data.events.filter((e) => e.e === 'abr' && e.to < e.from).length)],
    ['Телефон', TELE_HEAT[heat] || '—'],
  ];
  return `<div class="tele-tiles">${tiles.map(([k, v]) => `<div class="tele-tile"><span>${escapeHtml(k)}</span><b>${escapeHtml(v)}</b></div>`).join('')}</div>`;
}

function teleAbout(info) {
  return [
    info.model && `${info.model}${info.osv ? `, ${info.os === 'ios' ? 'iOS' : 'Android'} ${info.osv}` : ''}`,
    info.app && `версия ${info.app}${info.code != null ? ` (${info.code})` : ''}${info.debug ? ', отладочная' : ''}`,
    info.w && info.h && `${info.w}×${info.h}${info.fps ? `, ${info.fps} к/с` : ''}${info.codec ? `, ${info.codec}` : ''}`,
    info.bonding === true ? 'несколько сетей сразу' : info.bonding === false ? 'одна сеть' : '',
  ].filter(Boolean).join(' · ');
}

// Каркас эфира строим один раз, дальше меняем только числа и холсты: замена всей
// разметки раз в секунду сбивала бы наведение и выделение.
function teleDetailsHtml(info) {
  const url = `/api/telemetry/sessions/${encodeURIComponent(info.id)}`;
  return `
    <div class="tele-head">
      <div class="tele-head-txt">
        <b id="teleTitle"></b>
        <div class="row-meta" id="teleAbout"></div>
      </div>
      <div class="row-actions">
        <details class="tele-menu">
          <summary class="tele-menu-btn">Скачать</summary>
          <div class="tele-menu-list">
            <a href="${url}/raw" download>Данные телефона</a>
            <a href="${url}/server" download>Данные сервера</a>
          </div>
        </details>
        <span id="teleDelete"></span>
      </div>
    </div>
    <div id="teleTiles"></div>
    <div class="tele-range">
      <div id="teleTails"></div>
      <span class="row-meta" id="teleRangeHint"></span>
    </div>
    <div class="tele-charts" id="teleCharts"></div>
    <div>
      <div class="field-label" id="teleEventsTitle"></div>
      <div class="tele-events" id="teleEvents"></div>
    </div>`;
}

function teleRender() {
  if (!teleOpen() || !teleOverview) return;
  teleRenderBody();
  teleRenderVideo();
  teleRenderAccess();
}

function teleRenderBody() {
  const { online, sessions } = teleOverview;
  if (!sessions.length) {
    // Сервис моргнул, а эфир на экране открыт — не стираем то, что человек смотрит.
    if (!online && teleData) return;
    setHtml(teleBodyEl, online
      ? `<div class="status-line">Здесь пока пусто. Как включить:</div>${teleSetupHtml()}`
      : `<div><div class="status-line"><span class="dot bad"></span>Сервис данных не запущен. Эфиру это не мешает</div>${serviceFixButton('Запустить', 'bondcast-telemetry', 'start', 5000)}</div>
        <div class="row-meta">Не помогло — ${RESTART}</div>`);
    return;
  }
  setHtml(teleBodyEl, '<div id="teleList"></div><div id="teleDetails" class="stack"></div>');

  // Выбранный эфир виден в списке всегда, даже если он глубже первых пяти.
  const short = sessions.slice(0, TELE_LIST_SHORT);
  const selected = sessions.find((s) => s.id === teleSelected);
  if (selected && !short.includes(selected)) short.push(selected);
  const rows = (teleListOpen ? sessions : short).map(teleSessionRow).join('');
  const more = sessions.length > TELE_LIST_SHORT
    ? `<button type="button" class="btn-ghost" data-tele="more">${teleListOpen ? 'Свернуть' : `Показать все (${sessions.length})`}</button>` : '';
  setHtml(document.getElementById('teleList'), `<div class="tele-sessions">${rows}</div>${more}`);

  const details = document.getElementById('teleDetails');
  if (!teleData) {
    setHtml(details, teleError ? `<div class="flow-warn">Не открылось: ${escapeHtml(teleError)}</div>` : '<div class="status-line"><span class="spinner"></span>Открываю…</div>');
    return;
  }
  if (setHtml(details, teleDetailsHtml(teleData.info))) teleBuildCharts();
  teleRenderDetails();
}

function teleRange() {
  const [from, to] = teleBounds(teleData);
  if (teleView) return [teleView.from, teleView.to];
  return [teleTail ? Math.max(from, to - teleTail) : from, to];
}

function teleRenderDetails() {
  const { info } = teleData;
  const { name } = teleOverview.sessions.find((s) => s.id === info.id) || {};
  document.getElementById('teleTitle').textContent = `${teleDay(info.start)}, ${teleClock(info.start, false)} – ${info.live ? 'сейчас' : teleClock(info.end, false)}${name ? ` · ${name}` : ''}`;
  document.getElementById('teleAbout').textContent = teleAbout(info);
  setHtml(document.getElementById('teleTiles'), teleTilesHtml(teleData));
  const asking = teleConfirm === `session:${info.id}`;
  setHtml(document.getElementById('teleDelete'), info.live ? '' : `<button type="button" class="${asking ? 'tele-danger' : 'btn-ghost'}" data-delete-session="${escapeHtml(info.id)}">${asking ? 'Точно удалить?' : 'Удалить'}</button>`);

  const tails = info.live ? [[0, 'Весь эфир'], [600000, '10 минут'], [60000, 'Минута']] : [[0, 'Весь эфир']];
  setHtml(document.getElementById('teleTails'), info.live || teleView
    ? `<div class="seg">${tails.map(([ms, label]) => `<button type="button" data-tail="${ms}" class="${!teleView && teleTail === ms ? 'active' : ''}">${label}</button>`).join('')}</div>` : '');
  const [from, to] = teleRange();
  document.getElementById('teleRangeHint').textContent = teleView
    ? `${teleClock(from)} – ${teleClock(to)}, ${teleDuration(to - from)}`
    : 'Проведи по графику, чтобы приблизить';

  // Битрейт поднимается десятки раз в час: на длинном отрезке эти строки прятали бы важное.
  const brief = to - from > TELE_BRIEF_MS;
  const events = teleMergeRaises(teleData.events).filter((e) => e.t >= from - 1000 && e.t <= to + 1000 && !(brief && e.e === 'abr' && e.to > e.from));
  document.getElementById('teleEventsTitle').textContent = events.length ? `Что происходило · ${teleNum(events.length)}` : 'Событий на этом отрезке нет';
  // Весь список в страницу не кладём: долгий эфир с плохой связью даёт тысячи событий.
  const shown = events.slice(-300).reverse();
  const rows = shown.map((e) => {
    const { kind, text, more, port } = teleEventText(e);
    const tail = [more && ` — ${more}`, port && ` · порт ${port}`].filter(Boolean).join('');
    return `<button type="button" class="tele-event" data-at="${Math.round(e.t)}"><time>${teleClock(e.t)}</time><span class="dot ${kind}"></span><span>${escapeHtml(text)}${tail ? `<span class="row-meta">${escapeHtml(tail)}</span>` : ''}</span></button>`;
  }).join('');
  setHtml(document.getElementById('teleEvents'), rows + (events.length > shown.length ? '<div class="row-meta tele-event">Это последние 300. Приблизь график, чтобы увидеть остальные</div>' : ''));
  teleQueueDraw();
}

let teleResize = null;

function teleBuildCharts() {
  const root = document.getElementById('teleCharts');
  root.innerHTML = `
    <div class="tele-chart"><canvas data-chart="lanes" role="img" aria-label="Обрывы, пропажи сетей и нагрев по времени"></canvas><div class="tele-lanes"></div></div>
    ${teleCharts(teleData).map((c) => `
      <div class="tele-chart" data-for="${c.id}">
        <div class="tele-chart-head"><b>${escapeHtml(c.title)}, ${escapeHtml(c.unit)}</b>${c.hint ? `<span class="info" tabindex="0">?<span class="bubble">${escapeHtml(c.hint)}</span></span>` : ''}<span class="tele-legend"></span></div>
        <canvas data-chart="${c.id}" role="img" aria-label="${escapeHtml(c.title)}"></canvas>
      </div>`).join('')}
    <div class="tele-cross" hidden></div><div class="tele-drag" hidden></div><div class="tele-tip" hidden></div>`;
  teleBindPointer(root);
  if (teleResize) teleResize.disconnect();
  teleResize = new ResizeObserver(teleQueueDraw);
  teleResize.observe(root);
}

let teleDrawPending = false;
let teleDrawn = null; // { charts, from, to } — по чему читать значения под курсором

function teleQueueDraw() {
  if (teleDrawPending) return;
  teleDrawPending = true;
  requestAnimationFrame(() => {
    teleDrawPending = false;
    teleDraw();
  });
}

function teleDraw() {
  const root = document.getElementById('teleCharts');
  if (!root || !teleData || !root.clientWidth) return;
  const [from, to] = teleRange();
  const charts = teleCharts(teleData);
  const lanes = teleLanes(teleData);
  teleDrawn = { charts, from, to };
  teleDrawLanes(root.querySelector('[data-chart="lanes"]'), lanes, from, to);
  setHtml(root.querySelector('.tele-lanes'), lanes.map((l) => `<span>${escapeHtml(l.name)}</span>`).join(''));
  for (const chart of charts) {
    const box = root.querySelector(`[data-for="${chart.id}"]`);
    // Нет данных — нет и пустой рамки: без бондинга сетей по отдельности не видно.
    box.hidden = !chart.series.length;
    if (!box.hidden) teleDrawChart(box.querySelector('canvas'), chart, from, to);
  }
  teleReadout();
}

// --- Наведение и выделение ----------------------------------------------------------------------

let teleHover = null; // { t, x, y }

// Значения под курсором — в подписи каждого графика, время и события — в плашке.
function teleReadout() {
  const root = document.getElementById('teleCharts');
  if (!root || !teleDrawn) return;
  for (const chart of teleDrawn.charts) {
    const box = root.querySelector(`[data-for="${chart.id}"]`);
    if (box.hidden) continue;
    setHtml(box.querySelector('.tele-legend'), chart.series.map((s) => {
      let value = '';
      if (teleHover) {
        const i = teleNearest(s.t, teleHover.t, s.near || 3000);
        value = `<b>${i === -1 || s.v[i] == null ? '—' : chart.format(s.v[i])}</b>`;
      }
      return `<span class="tele-key"><i style="background:var(${s.color})"></i>${escapeHtml(s.name)}${value}</span>`;
    }).join(''));
  }

  const cross = root.querySelector('.tele-cross');
  const tip = root.querySelector('.tele-tip');
  cross.hidden = !teleHover;
  tip.hidden = !teleHover;
  if (!teleHover) return;
  const { t, x, y } = teleHover;
  cross.style.left = `${x}px`;

  // Попасть мышкой ровно в секунду на трёх часах нельзя — берём события рядом, в паре пикселей.
  const span = Math.max(1500, (teleDrawn.to - teleDrawn.from) / 200);
  const seen = new Set();
  const lines = teleData.events
    .filter((e) => Math.abs(e.t - t) <= span)
    .map((e) => teleEventText(e))
    .filter(({ text }) => !seen.has(text) && seen.add(text))
    .slice(0, 5)
    .map(({ kind, text }) => `<span class="tele-tip-event"><span class="dot ${kind}"></span>${escapeHtml(text)}</span>`);
  const video = teleVideoAt(t);
  setHtml(tip, `<b>${teleClock(t)}</b>${video ? `<span class="row-meta">в записи видео — ${video}</span>` : ''}${lines.join('')}`);
  const right = x + 14 + tip.offsetWidth <= root.clientWidth;
  tip.style.left = `${right ? x + 14 : Math.max(0, x - tip.offsetWidth - 14)}px`;
  tip.style.top = `${Math.max(0, y - tip.offsetHeight - 12)}px`;
}

// Место в записи, где видно то, что телефон отправил в этот момент.
function teleVideoAt(t) {
  const { info } = teleData;
  const shown = t + Math.max(info.latency || 0, TELE_SERVER_LATENCY_MS);
  for (const video of teleOverview.videos) {
    if (video.stream !== info.stream) continue;
    // marks: [место, начало] — с этого места 0:00 записи приходится на «начало». Больше
    // одной пары — где-то посреди записи кадры пропали, и дальше она короче эфира.
    const i = video.marks.findLastIndex(([from, start]) => shown - start >= from);
    if (i === -1) continue;
    const end = i + 1 < video.marks.length ? video.marks[i + 1][0] : video.durationMs;
    const pos = shown - video.marks[i][1];
    if (pos > end && i + 1 === video.marks.length) continue;
    const s = Math.floor(Math.min(pos, end) / 1000);
    return `${Math.floor(s / 3600)}:${telePad(Math.floor(s / 60) % 60)}:${telePad(s % 60)}`;
  }
  return '';
}

function teleBindPointer(root) {
  const drag = root.querySelector('.tele-drag');
  let start = null;
  const locate = (e) => {
    const box = root.getBoundingClientRect();
    const inner = box.width - TELE_PAD.left - TELE_PAD.right;
    const x = Math.min(Math.max(e.clientX - box.left, TELE_PAD.left), box.width - TELE_PAD.right);
    return { x, y: e.clientY - box.top, t: teleDrawn.from + ((x - TELE_PAD.left) / inner) * (teleDrawn.to - teleDrawn.from) };
  };
  const drop = () => { start = null; drag.hidden = true; };

  root.addEventListener('pointerdown', (e) => {
    if (e.button || !teleDrawn || e.target.tagName !== 'CANVAS') return;
    start = locate(e);
    teleHover = start; // на телефоне касание — это и есть наведение
    teleReadout();
  });
  root.addEventListener('pointermove', (e) => {
    if (!teleDrawn) return;
    teleHover = locate(e);
    if (start && Math.abs(teleHover.x - start.x) > 4) {
      root.setPointerCapture(e.pointerId);
      drag.hidden = false;
      drag.style.left = `${Math.min(start.x, teleHover.x)}px`;
      drag.style.width = `${Math.abs(start.x - teleHover.x)}px`;
    }
    teleReadout();
  });
  root.addEventListener('pointerup', (e) => {
    if (start && !drag.hidden) {
      const end = locate(e);
      teleZoom(Math.min(start.t, end.t), Math.max(start.t, end.t));
    }
    drop();
  });
  // Палец повёл страницу вверх-вниз — это прокрутка, а не выделение (touch-action: pan-y).
  root.addEventListener('pointercancel', drop);
  root.addEventListener('pointerleave', (e) => {
    if (start || e.pointerType === 'touch') return;
    teleHover = null;
    teleReadout();
  });
  root.addEventListener('dblclick', () => {
    teleView = null;
    teleRender();
  });
}

function teleZoom(from, to) {
  const [min, max] = teleBounds(teleData);
  // Ближе десяти секунд смотреть не на что: данные раз в секунду.
  const half = Math.max(to - from, 10000) / 2;
  const mid = (from + to) / 2;
  teleView = { from: Math.max(min, mid - half), to: Math.min(max, mid + half) };
  teleRender();
}

// --- Запись видео, место, пароль -------------------------------------------------------------------

function teleVideoRow(v) {
  const asking = teleConfirm === `video:${v.file}`;
  const title = v.startedAt ? `${teleDay(v.startedAt)}, ${teleClock(v.startedAt, false)}` : v.file;
  const about = [teleDuration(v.durationMs), teleSize(v.size), v.name].filter(Boolean).join(' · ');
  const actions = v.active ? '<span class="row-meta">пишется</span>' : `
    <span class="row-actions">
      <a class="btn" href="/api/telemetry/videos/${encodeURIComponent(v.file)}" download>Скачать</a>
      <button type="button" class="${asking ? 'tele-danger' : 'btn-ghost'}" data-delete-video="${escapeHtml(v.file)}">${asking ? 'Точно удалить?' : 'Удалить'}</button>
    </span>`;
  return `
    <div class="tele-video">
      <span class="dot${v.active ? ' ok pulse' : ''}"></span>
      <span class="tele-session-txt"><b>${escapeHtml(title)}</b><span class="row-meta">${escapeHtml(about)}</span></span>
      ${actions}
    </div>`;
}

function teleRecordStatus(record) {
  if (!record.on) return '';
  if (record.noSpace) return `<div class="status-line"><span class="dot bad"></span>Не пишу: на диске меньше ${teleSize(record.minFree)}</div>`;
  return record.active
    ? '<div class="status-line"><span class="dot ok pulse"></span>Пишу</div>'
    : '<div class="status-line"><span class="dot wait"></span>Жду эфир</div>';
}

function teleRenderVideo() {
  const { online, record, usage, videos } = teleOverview;
  teleVideoEl.hidden = !online;
  if (!online) return;
  const rows = (teleVideosOpen ? videos : videos.slice(0, TELE_LIST_SHORT)).map(teleVideoRow).join('');
  const more = videos.length > TELE_LIST_SHORT
    ? `<div><button type="button" class="btn-ghost" data-tele="moreVideos">${teleVideosOpen ? 'Свернуть' : `Показать все (${videos.length})`}</button></div>` : '';
  const used = [`данные ${teleSize(usage.used)}`, usage.video && `видео ${teleSize(usage.video)}`, usage.free != null && `свободно ${teleSize(usage.free)}`].filter(Boolean);
  setHtml(teleVideoEl, `
    <div class="switch-row">
      <span class="tele-session-txt"><b>Записывать пришедшее видео</b><span class="row-meta">Ровно то, что дошло до сервера, — чтобы найти плохое место по графику. Около 2 ГБ в час</span></span>
      ${switchHtml({ on: record.on, label: 'Записывать пришедшее видео', attrs: 'data-tele="record"' })}
    </div>
    ${teleRecordStatus(record)}
    ${rows ? `<div class="stack-s">${rows}${more}</div>` : ''}
    <div class="row-meta">На диске: ${escapeHtml(used.join(', '))}. Всё лежит в папке telemetry-data рядом с сервером</div>`);
}

function telePortHtml() {
  if (!telePort || telePort.checking) return '';
  const { data } = telePort;
  if (data.reachable) return '<div class="status-line"><span class="dot ok"></span>Порт открыт, данные дойдут</div>';
  const dx = diagnoseClosed({ port: 5000, proto: 'tcp' }, data, latestPortResults);
  // Внешняя проверка не ответила — верим только тому, что видно на этом компьютере.
  if (data.error && dx.scope !== 'local') return '<div class="status-line"><span class="dot wait"></span>Проверка не удалась — попробуй ещё раз</div>';
  return `<div><div class="status-line"><span class="dot bad"></span>${escapeHtml(dx.hint)}</div>${dx.actions || ''}${dx.howto || ''}</div>`;
}

function teleRenderAccess() {
  teleAccessEl.hidden = !teleOverview.online;
  if (!teleOverview.online) return;
  const checking = Boolean(telePort && telePort.checking);
  const help = teleOverview.sessions.length
    ? `<details class="nested"><summary>Как включить в приложении</summary><div class="body">${teleSetupHtml()}</div></details>` : '';
  setHtml(teleAccessEl, `
    <div class="addr">
      <span class="addr-label">Пароль для приложения. Обычно приходит сам, с QR-кодом</span>
      <div class="addr-line">
        <code>${telePassword ? escapeHtml(telePassword) : '••••••••••••'}</code>
        <button type="button" data-tele="password">${telePassword ? 'Скрыть' : 'Показать'}</button>
        <button type="button" data-tele="copy">Копировать</button>
      </div>
    </div>
    <div class="row">
      <div class="row-label"><b>Порт 5000/TCP</b><span class="row-meta">Открой на роутере, если телефон не в домашней Wi-Fi. Это отдельное правило: видео идёт по 5000/UDP</span></div>
      <button type="button" data-tele="port"${checking ? ' disabled' : ''}>${checking ? 'Проверяю…' : 'Проверить'}</button>
    </div>
    ${telePortHtml()}
    ${help}`);
}

// --- Нажатия ------------------------------------------------------------------------------------------

const teleLoadPassword = async () => (await teleFetch('/api/telemetry/password')).password;

// Удаление — вторым щелчком по той же кнопке: файл не вернуть, а окошко браузера тут лишнее.
async function teleDelete(key, url) {
  if (teleConfirm !== key) {
    teleConfirm = key;
    teleRender();
    setTimeout(() => {
      if (teleConfirm !== key) return;
      teleConfirm = null;
      teleRender();
    }, 4000);
    return;
  }
  teleConfirm = null;
  await teleFetch(url, { method: 'DELETE' });
  await telePoll();
}

const TELE_ACTIONS = {
  connect: () => setSection('connect'),
  more: () => { teleListOpen = !teleListOpen; teleRender(); },
  moreVideos: () => { teleVideosOpen = !teleVideosOpen; teleRender(); },
  record: async (btn) => {
    btn.disabled = true;
    try {
      await teleFetch('/api/telemetry/record', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ on: !isSwitchOn(btn) }) });
    } finally {
      btn.disabled = false;
    }
    await telePoll();
  },
  password: async () => { telePassword = telePassword ? null : await teleLoadPassword(); teleRender(); },
  copy: async (btn) => {
    const ok = await copyText(telePassword || await teleLoadPassword());
    btn.textContent = ok ? 'Готово' : 'Выдели сам';
    setTimeout(() => { btn.textContent = 'Копировать'; }, 1200);
  },
  port: async () => {
    telePort = { checking: true };
    teleRender();
    try {
      telePort = { data: await (await fetch('/api/reachability?port=5000&proto=tcp')).json() };
    } catch (e) {
      telePort = { data: { error: e.message } };
    }
    teleRender();
  },
};

async function teleClick(btn) {
  const { tele, session, tail, at, deleteSession, deleteVideo } = btn.dataset;
  if (tele) await TELE_ACTIONS[tele](btn);
  else if (session) await teleSelect(session);
  else if (tail !== undefined) {
    teleTail = Number(tail);
    teleView = null;
    teleRender();
  } else if (at) teleZoom(Number(at) - 60000, Number(at) + 60000);
  else if (deleteSession) await teleDelete(`session:${deleteSession}`, `/api/telemetry/sessions/${encodeURIComponent(deleteSession)}`);
  else if (deleteVideo) await teleDelete(`video:${deleteVideo}`, `/api/telemetry/videos/${encodeURIComponent(deleteVideo)}`);
}

// Один обработчик на раздел: разметка внутри перерисовывается, а он остаётся.
document.querySelector('[data-section-panel="telemetry"]').addEventListener('click', async (e) => {
  const btn = e.target.closest('button');
  if (!btn || btn.dataset.action) return; // data-action — общие кнопки панели, у них свой обработчик
  try {
    teleErrorEl.hidden = true;
    await teleClick(btn);
  } catch (err) {
    teleErrorEl.textContent = `Не получилось: ${err.message}`;
    teleErrorEl.hidden = false;
  }
});

// Меню «Скачать» закрывается выбором или щелчком мимо, как обычное меню.
document.addEventListener('click', (e) => {
  const menu = document.querySelector('.tele-menu[open]');
  if (menu && !e.target.closest('.tele-menu-btn')) menu.open = false;
});

document.addEventListener('sectionchange', () => {
  if (teleOpen()) {
    telePoll();
    return;
  }
  // Раздел закрыли: живой поток больше не нужен, и пароль на экране не оставляем.
  teleUnfollow();
  telePassword = null;
});
setInterval(() => {
  if (Date.now() - telePolledAt >= (teleOpen() ? TELE_POLL_MS : TELE_POLL_HIDDEN_MS)) telePoll();
}, 1000);
telePoll();
