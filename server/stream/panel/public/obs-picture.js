// --- Раздел «Картинка для зрителей» ------------------------------------------------
// Что в OBS портит картинку, кнопка «Исправить» и «Вернуть как было». Панель только
// показывает: правила и разговор с OBS — на сервере (panel/obs-picture.js). Подключается
// после app.js и берёт оттуда escapeHtml, swapHtml, dot, icon, detailsHtml и разделы.

const PICTURE_POLL_MS = 5000;
// Раздел закрыт — смотрим изредка, только ради пометки в меню слева.
const PICTURE_POLL_HIDDEN_MS = 60 * 1000;
// Камера в OBS открывается 1–2 с: тогда и спрашиваем чаще, чтобы не держать человека в неведении.
const PICTURE_POLL_OPENING_MS = 2000;

const pictureBodyEl = document.getElementById('pictureBody');
let pictureState = null;
let pictureError = null;
let picturePending = null; // что сейчас делаем: id пункта или имя из PICTURE_ACTIONS
let pictureStep = null;    // чем занят сервер, пока кнопка «думает»
let pictureResult = null;  // итог последнего нажатия, держится до следующего
let picturePolledAt = 0;
let picturePolling = false;

function pictureOpen() {
  return uiState.section === 'picture';
}

function pluralRu(n, one, few, many) {
  const d = n % 10;
  const h = n % 100;
  if (d === 1 && h !== 11) return one;
  return d >= 2 && d <= 4 && (h < 12 || h > 14) ? few : many;
}

// «После» чего можно будет менять остальное: ждёт не только эфир, но и запись с камерой.
const PICTURE_LATER = { stream: 'После эфира', record: 'После записи', other: 'После выключения' };
const pictureLater = (busy) => PICTURE_LATER[busy] || 'Чуть позже';

const pictureNum = (v) => String(v).replace('.', ',');

function pictureButton(action, label, busyLabel, { primary = false, disabled = false } = {}) {
  const busy = picturePending === action;
  return `<button type="button" data-picture="${escapeHtml(action)}"${primary ? ' class="primary"' : ''}${disabled || picturePending ? ' disabled' : ''}>${busy ? busyLabel : label}</button>`;
}

// Кнопки «Измерить» нет там, где замер всё равно откажется: он занял бы интернет эфира.
function pictureMeasureButton(label, busy) {
  return busy === 'stream' ? `<span class="row-meta">${pictureLater(busy)}</span>` : pictureButton('measure', label, 'Измеряю…');
}

function pictureItemHtml(item, busy) {
  let right = '';
  if (item.measureFirst) right = pictureMeasureButton('Измерить интернет', busy);
  else if (item.canFix) right = item.later ? `<span class="row-meta">${pictureLater(busy)}</span>` : pictureButton(item.id, 'Исправить', 'Исправляю…');
  const howto = item.howto
    ? detailsHtml('Как исправить самому', `<ol>${item.howto.map((line) => `<li>${escapeHtml(line)}</li>`).join('')}</ol>`)
    : '';
  return `
    <div class="flow-step picture-item">
      ${dot('wait')}
      <div class="step-txt">
        <b>${escapeHtml(item.title)}</b>
        <span class="flow-step-meta">${escapeHtml(item.why)}</span>
        ${item.then ? `<span class="picture-then">${escapeHtml(item.then)}</span>` : ''}
        ${howto}
      </div>
      ${right}
    </div>`;
}

function pictureSummaryHtml(s) {
  const bits = [`${s.side}p`, s.fps];
  if (s.kbps) bits.push(`битрейт ${s.kbps}`);
  if (s.encoder) bits.push(`сжимает ${s.encoder}`);
  return escapeHtml(bits.join(' · '));
}

// Слова, без которых в OBS ту же настройку не найти.
const PICTURE_WORDS = [
  ['Битрейт', 'сколько данных в секунду уходит зрителям, в килобитах. Больше — чётче, но и интернет нужен быстрее'],
  ['Кадров в секунду', 'плавность движения. В OBS это FPS'],
  ['NVENC', 'сжатие видео на видеокарте NVIDIA вместо процессора'],
  ['Ключевой кадр', 'целый кадр, с которого у зрителя восстанавливается картинка после сбоя'],
  ['CBR', 'ровный битрейт без скачков'],
];
const PICTURE_WORDS_HTML = detailsHtml('Что значат слова', `<ul>${PICTURE_WORDS.map(([w, text]) => `<li><b>${w}</b> — ${text}.</li>`).join('')}</ul>`);

const PICTURE_BUSY = {
  stream: 'Идёт эфир: меняю только то, чего зритель не заметит. Остальное — после.',
  record: 'Идёт запись: остальное поменяю, когда остановишь.',
  other: 'В OBS включена виртуальная камера или повтор: остальное поменяю, когда выключишь.',
};

const PICTURE_LATER_RESULT = {
  stream: 'Остальное — после эфира, нажми ещё раз',
  record: 'Остальное — когда остановишь запись, нажми ещё раз',
  other: 'Остальное — когда выключишь виртуальную камеру или повтор, нажми ещё раз',
};

// Кнопка может думать несколько секунд — говорим, чего ждём.
function picturePendingHtml() {
  if (!picturePending || picturePending === 'measure') return '';
  return `<div class="status-line"><span class="spinner"></span>${escapeHtml(pictureStep || 'Меняю настройки OBS, это несколько секунд')}</div>`;
}

function pictureResultHtml() {
  if (!pictureResult) return '';
  if (pictureResult.name) {
    const { name, empty } = pictureResult;
    return `<div class="status-line">${dot('ok')}Вернул настройки профиля${empty ? `. В OBS он теперь называется «${escapeHtml(name)}», а пустой «${escapeHtml(empty)}» можно удалить` : ''}</div>`;
  }
  const { action, done, failed, later, mine, busy } = pictureResult;
  const back = action === 'restore';
  const lines = [];
  if (done) lines.push(`<div class="status-line">${dot('ok')}${!back ? 'Готово, исправил' : failed.length || later || mine ? 'Вернул, но не всё' : 'Вернул как было'}</div>`);
  for (const f of failed) lines.push(`<div class="flow-warn">${escapeHtml(f.title)}: ${escapeHtml(f.error)}</div>`);
  if (mine) lines.push(`<div class="status-line">${dot('wait')}Что ты поменял сам, не тронул — реши ниже</div>`);
  if (later) lines.push(`<div class="status-line">${dot('wait')}${PICTURE_LATER_RESULT[busy] || 'Остальное — чуть позже, нажми ещё раз'}</div>`);
  // Нажал — и тишина: непонятно, сработало ли.
  if (!lines.length) lines.push(`<div class="status-line">${dot('ok')}${back ? 'Возвращать нечего: в OBS уже всё как было' : 'Исправлять нечего: в OBS это уже в порядке'}</div>`);
  return lines.join('');
}

function pictureSavedHtml(saved) {
  if (!saved.length) return '';
  const lost = saved.filter((s) => s.lost);
  const mine = saved.filter((s) => s.mine !== null);
  const ours = saved.filter((s) => s.mine === null && !s.lost);
  const away = [...new Set(ours.map((s) => s.elsewhere).filter(Boolean))];
  const rows = (list, text) => `<ul class="picture-saved">${list.map((s) => `<li><span>${escapeHtml(s.label)}</span><b>${escapeHtml(text(s))}</b></li>`).join('')}</ul>`;
  return `
    ${ours.length ? `
    <div class="picture-block">
      <div class="row">
        <div class="row-label"><b>Что я поменял</b></div>
        ${ours.some((s) => !s.elsewhere) ? pictureButton('restore', 'Вернуть как было', 'Возвращаю…') : ''}
      </div>
      ${rows(ours, (s) => `${s.from} → ${s.to}`)}
      ${away.length ? `<div class="row-meta" style="margin-top:8px">Часть правок — ${escapeHtml(away.join(', '))}. Чтобы вернуть, открой в OBS.</div>` : ''}
    </div>` : ''}
    ${mine.length ? `
    <div class="picture-block">
      <div class="row">
        <div class="row-label"><b>Это ты потом поменял сам</b><span class="row-meta">Поэтому не трогаю</span></div>
        <div class="row-actions">
          ${pictureButton('mine', 'Оставить моё', 'Оставляю…')}
          ${pictureButton('force', 'Вернуть и это', 'Возвращаю…')}
        </div>
      </div>
      ${rows(mine, (s) => `сейчас ${s.mine}, было ${s.from}`)}
    </div>` : ''}
    ${lost.length ? `
    <div class="picture-block">
      <div class="row">
        <div class="row-label"><b>Вернуть некуда</b><span class="row-meta">${escapeHtml([...new Set(lost.map((s) => s.lost))].join('. '))}.${lost.some((s) => s.canAdopt) ? ' Если ты его переименовал, открой его в OBS и нажми «Вернуть сюда»' : ''}</span></div>
        <div class="row-actions">
          ${lost.some((s) => s.canAdopt) ? pictureButton('adopt', 'Вернуть сюда', 'Возвращаю…') : ''}
          ${pictureButton('forget', 'Забыть', 'Забываю…')}
        </div>
      </div>
      ${rows(lost, (s) => `было ${s.from}`)}
    </div>` : ''}`;
}

function pictureUplinkHtml(state) {
  if (!state.canMeasure) return '';
  const { uplink } = state;
  return `
    <div class="picture-block row">
      <div class="row-label">
        <b>${uplink ? `Интернет отдаёт ${pictureNum(uplink.mbps)} Мбит/с` : 'Скорость отдачи не измерена'}</b>
        <span class="row-meta">${uplink ? 'По ней выбираю битрейт' : '10 секунд, до 30 МБ на сервер Cloudflare. От неё зависит битрейт'}</span>
      </div>
      ${pictureMeasureButton(uplink ? 'Измерить снова' : 'Измерить', state.busy)}
    </div>`;
}

// OBS закрыли, пока он записывал профиль, и от настроек ничего не осталось.
function pictureEmptiedHtml(name) {
  return `
    <div class="row">
      <div class="row-label">
        <b>OBS потерял настройки профиля «${escapeHtml(name)}»</b>
        <span class="row-meta">Он закрылся, пока их записывал, и теперь всё в нём по умолчанию. У панели есть копия, сделанная перед последней правкой</span>
      </div>
      <div class="row-actions">
        ${pictureButton('dropCopy', 'Не нужно', 'Забываю…')}
        ${pictureButton('revive', 'Вернуть из копии', 'Возвращаю…', { primary: true })}
      </div>
    </div>
    ${picturePendingHtml()}
    ${pictureResultHtml()}`;
}

function pictureHtml() {
  if (pictureError) {
    return `
      <div class="status-line" data-need>${dot('bad')}OBS не отвечает — включи в нём WebSocket</div>
      ${OBS_WEBSOCKET_HOWTO}
      <button type="button" data-picture="retry" style="align-self:flex-start">Проверить снова</button>`;
  }
  if (!pictureState) return '<div class="status-line"><span class="spinner"></span>Смотрю настройки OBS…</div>';
  if (pictureState.emptied) return pictureEmptiedHtml(pictureState.emptied);
  const { items, notes, summary, busy, saved, opening = [] } = pictureState;
  const ready = items.filter((i) => i.canFix && !i.later);
  const head = items.length
    ? `
      <div class="row">
        <div class="row-label">
          <b>${items.length} ${pluralRu(items.length, 'проблема', 'проблемы', 'проблем')} с картинкой</b>
          <span class="row-meta">Сейчас: ${pictureSummaryHtml(summary)}</span>
        </div>
        ${ready.length > 1 ? pictureButton('all', 'Исправить всё', 'Исправляю…', { primary: true }) : ''}
      </div>`
    : opening.length ? `
      <div class="status-line"><span class="spinner"></span>Жду картинку с камеры «${escapeHtml(opening[0])}», чтобы проверить её размер</div>`
    : `
      <div class="flow-step is-compact picture-ok">
        <span class="step-check">${icon('check')}</span>
        <div class="step-txt"><b>Всё хорошо, OBS картинку не портит</b><span class="flow-step-meta">${pictureSummaryHtml(summary)}</span></div>
      </div>`;
  return `
    ${head}
    ${picturePendingHtml()}
    ${pictureResultHtml()}
    ${busy && items.some((i) => i.later) ? `<div class="status-line">${dot('wait')}${PICTURE_BUSY[busy]}</div>` : ''}
    ${items.length ? `<div class="stack-s">${items.map((i) => pictureItemHtml(i, busy)).join('')}</div>` : ''}
    ${notes.map((n) => `<div class="${n.bad ? 'flow-warn' : 'row-meta'}">${escapeHtml(n.text)}</div>`).join('')}
    ${pictureUplinkHtml(pictureState)}
    ${pictureSavedHtml(saved)}
    ${PICTURE_WORDS_HTML}`;
}

function renderPicture() {
  const count = !pictureState || pictureError ? 0 : pictureState.emptied ? 1 : pictureState.items.length;
  pictureNavWhy = count ? `${count} ${pluralRu(count, 'проблема', 'проблемы', 'проблем')}` : '';
  renderSectionNav();
  swapHtml(pictureBodyEl, pictureHtml());
}

async function pictureRequest(path, body) {
  const res = await fetch(`/api/obs/picture${path}`, body === undefined ? {} : {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
  return data;
}

async function pollPicture() {
  if (picturePolling || picturePending) return;
  picturePolling = true;
  picturePolledAt = Date.now();
  try {
    const data = await pictureRequest('');
    if (picturePending) return; // пока читали, человек нажал кнопку — её ответ свежее
    pictureState = data;
    pictureError = null;
  } catch (e) {
    if (!picturePending) pictureError = e.message;
  } finally {
    picturePolling = false;
  }
  renderPicture();
}

async function pollPictureStep() {
  const { step } = await pictureRequest('/step').catch(() => ({ step: null }));
  if (!picturePending) return;
  pictureStep = step;
  renderPicture();
}

const PICTURE_ACTIONS = {
  all: () => pictureRequest('/fix', { all: true }),
  restore: () => pictureRequest('/restore', { restore: true }),
  force: () => pictureRequest('/restore', { force: true }),
  mine: () => pictureRequest('/restore', { keepMine: true }),
  adopt: () => pictureRequest('/restore', { adopt: true }),
  forget: () => pictureRequest('/restore', { forgetLost: true }),
  revive: () => pictureRequest('/restore', { revive: true }),
  dropCopy: () => pictureRequest('/restore', { dropCopy: true }),
  measure: () => pictureRequest('/measure', { measure: true }),
};

async function runPicture(action) {
  if (picturePending) return;
  picturePending = action;
  pictureStep = null;
  pictureResult = null;
  renderPicture();
  try {
    pictureState = await (PICTURE_ACTIONS[action] || (() => pictureRequest('/fix', { ids: [action] })))();
    pictureResult = pictureState.result;
    pictureError = null;
  } catch (e) {
    pictureResult = { action, done: 0, failed: [{ title: 'Не получилось', error: e.message }], later: 0 };
  }
  picturePending = null;
  picturePolledAt = Date.now();
  renderPicture();
}

pictureBodyEl.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-picture]');
  if (!btn) return;
  if (btn.dataset.picture === 'retry') pollPicture();
  else runPicture(btn.dataset.picture);
});

document.addEventListener('sectionchange', () => {
  if (pictureOpen()) pollPicture();
  else pictureResult = null;
});
setInterval(() => {
  if (document.hidden) return;
  if (picturePending) {
    pollPictureStep();
    return;
  }
  const opening = pictureState && pictureState.opening && pictureState.opening.length;
  const every = !pictureOpen() ? PICTURE_POLL_HIDDEN_MS : opening ? PICTURE_POLL_OPENING_MS : PICTURE_POLL_MS;
  if (Date.now() - picturePolledAt >= every) pollPicture();
}, 1000);
renderPicture();
pollPicture();
