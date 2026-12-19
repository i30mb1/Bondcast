// --- Раздел «Картинка для зрителей» ------------------------------------------------
// Что в OBS портит картинку, кнопка «Исправить» и «Вернуть как было». Панель только
// показывает: правила и разговор с OBS — на сервере (panel/obs-picture.js). Подключается
// после app.js и берёт оттуда escapeHtml, swapHtml, dot, icon, detailsHtml и разделы.

const PICTURE_POLL_MS = 5000;
// Раздел закрыт — смотрим изредка, только ради пометки в меню слева.
const PICTURE_POLL_HIDDEN_MS = 60 * 1000;

const pictureBodyEl = document.getElementById('pictureBody');
let pictureState = null;
let pictureError = null;
let picturePending = null; // что сейчас делаем: id пункта, 'all', 'restore', 'mine', 'measure'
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

const pictureNum = (v) => String(v).replace('.', ',');

function pictureButton(action, label, busyLabel, { primary = false, disabled = false } = {}) {
  const busy = picturePending === action;
  return `<button type="button" data-picture="${escapeHtml(action)}"${primary ? ' class="primary"' : ''}${disabled || picturePending ? ' disabled' : ''}>${busy ? busyLabel : label}</button>`;
}

function pictureItemHtml(item) {
  const right = item.canFix
    ? (item.later ? '<span class="row-meta">После эфира</span>' : pictureButton(item.id, 'Исправить', 'Исправляю…'))
    : '';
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
  const bits = [`${s.side}p`, `${pictureNum(s.fps)} к/с`];
  if (s.kbps) bits.push(`${s.kbps} кбит/с`);
  if (s.encoder) bits.push(`сжимает ${s.encoder}`);
  return escapeHtml(bits.join(' · '));
}

const PICTURE_BUSY = {
  stream: 'Идёт эфир: меняю только то, что не мигнёт у зрителя. Остальное — после.',
  record: 'Идёт запись: остальное поменяю, когда остановишь.',
  other: 'В OBS включена виртуальная камера или повтор: остальное поменяю, когда выключишь.',
};

function pictureResultHtml() {
  if (!pictureResult) return '';
  const { action, done, failed, later } = pictureResult;
  const lines = [];
  if (done) lines.push(`<div class="status-line">${dot('ok')}${action === 'restore' ? 'Вернул как было' : 'Готово, исправил'}</div>`);
  for (const f of failed) lines.push(`<div class="flow-warn">${escapeHtml(f.title)}: ${escapeHtml(f.error)}</div>`);
  if (later) lines.push(`<div class="status-line">${dot('wait')}Остальное — после эфира, нажми ещё раз</div>`);
  return lines.join('');
}

function pictureSavedHtml(saved) {
  if (!saved.length) return '';
  const mine = saved.filter((s) => s.mine !== null);
  const ours = saved.filter((s) => s.mine === null);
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
      ${state.busy === 'stream' ? '<span class="row-meta">После эфира</span>' : pictureButton('measure', uplink ? 'Измерить снова' : 'Измерить', 'Измеряю…')}
    </div>`;
}

function pictureHtml() {
  if (pictureError) {
    return `
      <div class="status-line" data-need>${dot('bad')}OBS не отвечает — включи в нём WebSocket</div>
      ${OBS_WEBSOCKET_HOWTO}
      <button type="button" data-picture="retry" style="align-self:flex-start">Проверить снова</button>`;
  }
  if (!pictureState) return '<div class="status-line"><span class="spinner"></span>Смотрю настройки OBS…</div>';
  const { items, notes, summary, busy, saved } = pictureState;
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
    : `
      <div class="flow-step is-compact picture-ok">
        <span class="step-check">${icon('check')}</span>
        <div class="step-txt"><b>Всё хорошо, OBS картинку не портит</b><span class="flow-step-meta">${pictureSummaryHtml(summary)}</span></div>
      </div>`;
  return `
    ${head}
    ${pictureResultHtml()}
    ${busy && items.some((i) => i.later) ? `<div class="status-line">${dot('wait')}${PICTURE_BUSY[busy]}</div>` : ''}
    ${items.length ? `<div class="stack-s">${items.map(pictureItemHtml).join('')}</div>` : ''}
    ${notes.map((n) => `<div class="${n.bad ? 'flow-warn' : 'row-meta'}">${escapeHtml(n.text)}</div>`).join('')}
    ${pictureUplinkHtml(pictureState)}
    ${pictureSavedHtml(saved)}`;
}

function renderPicture() {
  const count = pictureState && !pictureError ? pictureState.items.length : 0;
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

const PICTURE_ACTIONS = {
  all: () => pictureRequest('/fix', { all: true }),
  restore: () => pictureRequest('/restore', {}),
  force: () => pictureRequest('/restore', { force: true }),
  mine: () => pictureRequest('/restore', { keepMine: true }),
  measure: () => pictureRequest('/measure', {}),
};

async function runPicture(action) {
  if (picturePending) return;
  picturePending = action;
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
  if (Date.now() - picturePolledAt >= (pictureOpen() ? PICTURE_POLL_MS : PICTURE_POLL_HIDDEN_MS)) pollPicture();
}, 1000);
renderPicture();
pollPicture();
