// Карточка «Сейчас» вверху страницы: одна строка о том, что происходит, и не больше одной главной кнопки. Что показать,
// решает сервер (panel/now.js), здесь — разметка, часы и нажатия. Подключается последней: берёт escapeHtml, icon,
// setHtml, setSection и шаги подключения из app.js.
const NOW_POLL_MS = 2500;
const NOW_TIMEOUT_MS = 4000;
const NOW_CONFIRM_MS = 8000;
// Столько кнопка «Запустить OBS» ждёт, прежде чем её можно нажать снова: OBS открывается не сразу.
const NOW_LAUNCH_MS = 20000;
// Вернуть нажатое можно две минуты: дальше кнопка только мешала бы.
const NOW_UNDO_MS = 2 * 60 * 1000;
// Второго нажатия просит то, что увидят чужие люди.
const NOW_ASK = { 'start-stream': 'Точно начать?', 'stop-stream': 'Точно завершить?' };
const NOW_ICONS = { phone: 'phone', computer: 'monitor', obs: 'scene', site: 'users' };
const NOW_POST = (body) => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body || {}) });
const NOW_DEAD = { id: 'dead', tone: 'idle', title: 'Панель не отвечает', text: 'Подожди минуту. Не прошло — нажми ярлык «Запустить трансляцию»', button: null, details: [], clock: null, nets: [] };

const nowCardEl = document.getElementById('nowCard');
const nowTitleEl = document.getElementById('nowTitle');
const nowTextEl = document.getElementById('nowText');
const nowNetsEl = document.getElementById('nowNets');
const nowActionsEl = document.getElementById('nowActions');
const nowDetailsEl = document.getElementById('nowDetails');
const nowChainEl = document.getElementById('nowChain');

let nowData = null;    // последний ответ /api/now
let nowAt = 0;         // когда он пришёл
let nowMisses = 0;     // пропущенных опросов подряд
let nowBusy = '';      // действие, которое сейчас выполняется
let nowConfirm = '';   // действие, которое ждёт второго нажатия
let nowConfirmTimer = null;
let nowError = '';     // что не получилось; живёт, пока карточка говорит о том же самом
let nowErrorFor = '';  // в каком состоянии это случилось
let nowUndo = null;    // чем отменить последнее нажатие: { action, label, until }
let nowTimer = null;
let nowPollNo = 0;     // номер опроса: ответ на прежний после нажатия уже не нужен

// 0:12, 1:05 — для обрыва; «23 мин» — для трансляции.
function nowClock(ms, as) {
  const total = Math.max(0, Math.floor(ms / 1000));
  if (as === 'sec') return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`;
  const min = Math.floor(total / 60);
  if (min < 1) return 'меньше минуты';
  return min < 60 ? `${min} мин` : `${Math.floor(min / 60)} ч ${min % 60} мин`;
}

function nowDead() {
  return nowMisses >= 2;
}

// Что на экране: на мёртвой панели прежняя цепочка остаётся, но серой.
function nowShown() {
  if (nowDead()) return { ...NOW_DEAD, chain: ((nowData && nowData.chain) || []).map((l) => ({ ...l, state: 'off', note: '—' })) };
  return nowData;
}

function nowFill(text, clock) {
  return clock ? text.replace('{t}', nowClock(clock.ms + Date.now() - nowAt, clock.as)) : text;
}

// Часы идут и между опросами, поэтому текст обновляется отдельно от разметки.
function nowTick() {
  const s = nowShown();
  if (!s) return;
  const put = (el, text) => { if (el.textContent !== text) el.textContent = text; };
  put(nowTitleEl, nowFill(s.title, s.clock));
  put(nowTextEl, nowFill(s.text, s.clock));
}

const NOW_BUSY = { 'launch-obs': 'Запускаю OBS…', 'add-camera': 'Добавляю…', 'start-stream': 'Начинаю…', 'stop-stream': 'Завершаю…', 'start-server': 'Запускаю…', 'undo-camera': 'Возвращаю…' };

function nowActionsHtml(s) {
  const { button } = s;
  let html = '';
  if (nowBusy) html = `<button type="button" class="primary" disabled>${escapeHtml(NOW_BUSY[nowBusy] || 'Подожди…')}</button>`;
  else if (nowConfirm) {
    html = `<span>${NOW_ASK[nowConfirm]}</span>
      <button type="button" class="primary" data-now="${nowConfirm}">Да</button>
      <button type="button" class="btn-ghost" data-now="cancel">Отмена</button>`;
  } else if (button && button.action === 'install') {
    html = `<a class="btn" href="${PLAY_URL}" target="_blank" rel="noopener">${escapeHtml(button.label)}</a>`;
  } else if (button) {
    html = `<button type="button" class="primary" data-now="${button.action}">${escapeHtml(button.label)}</button>`;
  }
  if (!nowBusy && !nowConfirm && nowUndo && Date.now() < nowUndo.until && !(button && button.action === nowUndo.action)) {
    html += `<button type="button" class="btn-ghost" data-now="${nowUndo.action}">${escapeHtml(nowUndo.label)}</button>`;
  }
  if (nowError) html += `<span class="now-error" role="alert">${escapeHtml(nowError)}</span>`;
  return html;
}

function nowRender() {
  const s = nowShown();
  if (!s) return;
  if (nowErrorFor !== s.id) nowError = '';
  // Пока человек думал, повод пропал — вопрос тоже.
  const offered = [s.button, nowUndo].some((b) => b && b.action === nowConfirm);
  if (nowConfirm && (!offered || nowDead())) nowConfirm = '';
  nowCardEl.hidden = false;
  nowCardEl.dataset.tone = s.tone;
  document.body.classList.toggle('panel-dead', nowDead());
  nowTick();
  const actions = nowActionsHtml(s);
  nowActionsEl.hidden = !actions;
  setHtml(nowActionsEl, actions);
  nowNetsEl.hidden = !s.nets.length;
  setHtml(nowNetsEl, s.nets.map((n) => `<span class="now-net${n.up ? '' : ' is-off'}">${escapeHtml(n.label)}<i style="--share:${n.up ? Number(n.share) : 0}%"></i>${n.up ? `${Number(n.share)} %` : 'нет'}</span>`).join(''));
  nowDetailsEl.hidden = !s.details.length;
  setHtml(nowDetailsEl, s.details.length ? detailsHtml('Подробнее', s.details.map((d) => `<div>${escapeHtml(d)}</div>`).join('')) : '');
  setHtml(nowChainEl, s.chain.map((l) => `<li class="now-link is-${l.state}"><span class="now-badge">${icon(NOW_ICONS[l.id])}</span><b>${escapeHtml(l.label)}</b><span>${escapeHtml(l.note)}</span></li>`).join(''));
}

async function nowPoll() {
  clearTimeout(nowTimer);
  const no = ++nowPollNo;
  try {
    const query = `name=${encodeURIComponent(currentStreamName)}&friend=${encodeURIComponent(inviteStreamName)}`;
    const res = await fetch(`/api/now?${query}`, { signal: AbortSignal.timeout(NOW_TIMEOUT_MS) });
    if (!res.ok) throw new Error(String(res.status));
    const next = await res.json();
    if (no !== nowPollNo) return;
    const wasDead = nowDead();
    nowData = next;
    nowAt = Date.now();
    nowMisses = 0;
    // Обрыв мог случиться до того, как страницу открыли: о том, что телефон уже был, знает сервер.
    if (next.stream && !seenLive.has(next.stream)) {
      seenLive.add(next.stream);
      renderFlowList();
    }
    if (wasDead) {
      refreshConnections();
      pollStreamsAndCaptions();
    }
  } catch (e) {
    if (no !== nowPollNo) return;
    nowMisses += 1;
  }
  nowRender();
  nowTimer = setTimeout(nowPoll, NOW_POLL_MS);
}

async function nowPost(url, body) {
  const res = await fetch(url, NOW_POST(body));
  const answer = await res.json().catch(() => ({}));
  if (!res.ok || answer.ok === false) throw new Error(answer.message || answer.error || 'Не получилось');
  return answer;
}

function nowScrollTo(key, unfold) {
  requestAnimationFrame(() => {
    const el = flowPanelEl.querySelector(`[data-step-key="${key}"]`) || flowPanelEl;
    const howto = unfold && el.querySelector('details');
    if (howto) howto.open = true; // просили показать — разворачивать самому не нужно
    const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    el.scrollIntoView({ block: 'center', behavior: calm ? 'auto' : 'smooth' });
  });
}

function nowOpenConnect(key, unfold) {
  setSection('connect');
  // Код для Bondcast есть только в своей ветке. «Другое приложение» человек выбрал сам — его и показываем.
  if (!activeFlowId || activeFlowId === 'invite') setActiveFlow('bondcast');
  setupOpen = true;
  renderFlowList();
  nowScrollTo(key, unfold);
}

const NOW_ACTIONS = {
  'show-code': async () => {
    nowOpenConnect('final');
    await nowPost('/api/now/code-shown').catch(() => {});
  },
  'show-outside': () => nowOpenConnect('port-5000', true),
  'show-result': () => setSection('telemetry'),
  'show-logs': () => setSection('logs'),
  'launch-obs': async () => {
    window.location.href = 'bondcast-obs://launch';
    // Кнопку держим занятой, пока OBS открывается; как только он ответит, карточка сменится сама.
    const was = nowData && nowData.id;
    for (let waited = 0; waited < NOW_LAUNCH_MS && nowData && nowData.id === was; waited += 500) await new Promise((r) => { setTimeout(r, 500); });
    refreshObsScenes();
  },
  'add-camera': async () => {
    await nowPost('/api/obs/camera', { name: (nowData && nowData.stream) || currentStreamName });
    nowUndo = { action: 'undo-camera', label: 'Убрать камеру', until: Date.now() + NOW_UNDO_MS };
  },
  'undo-camera': async () => {
    await nowPost('/api/obs/camera/undo');
    nowUndo = null;
  },
  'start-stream': async () => {
    await nowPost('/api/now/stream', { on: true });
    nowUndo = { action: 'stop-stream', label: 'Завершить трансляцию', until: Date.now() + NOW_UNDO_MS };
  },
  'stop-stream': async () => {
    await nowPost('/api/now/stream', { on: false });
    nowUndo = null;
  },
  'start-server': () => nowPost('/api/now/start-server'),
};

async function nowPress(action) {
  if (nowBusy || nowDead()) return;
  clearTimeout(nowConfirmTimer);
  if (action === 'cancel') nowConfirm = '';
  else if (NOW_ASK[action] && nowConfirm !== action) {
    // Не ответили — вопрос сам убирается.
    nowConfirm = action;
    nowConfirmTimer = setTimeout(() => { nowConfirm = ''; nowRender(); }, NOW_CONFIRM_MS);
  } else {
    nowConfirm = '';
    nowError = '';
    nowBusy = action;
    nowRender();
    try {
      await NOW_ACTIONS[action]();
    } catch (e) {
      nowError = e.message;
      nowErrorFor = nowData ? nowData.id : '';
    }
    nowBusy = '';
    nowRender();
    nowPoll();
    return;
  }
  nowRender();
}

nowCardEl.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-now]');
  if (btn) nowPress(btn.dataset.now);
});

// Скрытую вкладку браузер почти не опрашивает: вернулись — сразу свежее.
document.addEventListener('visibilitychange', () => { if (!document.hidden) nowPoll(); });
setInterval(nowTick, 1000);
nowPoll();
