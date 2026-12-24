// Карточка «Сейчас» вверху страницы: одна строка о том, что происходит, и не больше одной главной кнопки. Что показать,
// решает сервер (panel/now.js), здесь — разметка, часы и нажатия. Подключается последней: берёт escapeHtml, icon,
// setHtml, setSection и шаги подключения из app.js, connectObs и pollObsCamera — из obs-camera.js.
const NOW_POLL_MS = 2500;
const NOW_TIMEOUT_MS = 4000;
const NOW_CONFIRM_MS = 8000;
// Вернуть нажатое можно две минуты: дальше кнопка только мешала бы.
const NOW_UNDO_MS = 2 * 60 * 1000;
// Второго нажатия просит то, что увидят чужие люди.
const NOW_ASK = { 'start-stream': 'Точно начать?', 'stop-stream': 'Точно завершить?' };
// «Положить поверх» спрашивает сервер: весь экран в сцене уже чем-то занят, и он назвал чем. Читать дольше.
const NOW_OVER = 'over-camera';
const NOW_OVER_MS = 30000;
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
let nowOverText = '';  // что закроет камера, если положить её поверх
let nowFocus = false;  // фокус был на кнопке карточки: разметка сменится — вернём его на место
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
  const whole = text.replace(/Wi-Fi/g, 'Wi\u2011Fi'); // на телефоне строка рвалась бы посреди «Wi-Fi»
  return clock ? whole.replace('{t}', nowClock(clock.ms + Date.now() - nowAt, clock.as)) : whole;
}

// Часы идут и между опросами, поэтому текст обновляется отдельно от разметки.
function nowTick() {
  const s = nowShown();
  if (!s) return;
  const put = (el, text) => { if (el.textContent !== text) el.textContent = text; };
  put(nowTitleEl, nowFill(s.title, s.clock));
  put(nowTextEl, nowFill(s.text, s.clock));
}

// Возвращать есть что, только пока оно есть: OBS закрыли или трансляцию завершили в нём самом — кнопка ни к чему.
function nowUndoFor(s) {
  if (!nowUndo || Date.now() >= nowUndo.until || (s.button && s.button.action === nowUndo.action)) return null;
  const state = (id) => ((s.chain || []).find((l) => l.id === id) || {}).state;
  if (nowUndo.action === 'stop-stream') return ['ok', 'bad'].includes(state('site')) ? nowUndo : null;
  return state('obs') === 'bad' || s.id === 'obs-linking' ? null : nowUndo;
}

const NOW_BUSY = { 'launch-obs': 'Подключаю OBS…', 'add-camera': 'Выполняю…', 'over-camera': 'Выполняю…', 'start-stream': 'Начинаю…', 'stop-stream': 'Завершаю…', 'start-server': 'Запускаю…', 'undo-camera': 'Возвращаю…' };

function nowActionsHtml(s) {
  const { button } = s;
  let html = '';
  if (nowBusy) html = `<button type="button" class="primary" disabled>${escapeHtml(NOW_BUSY[nowBusy] || 'Подожди…')}</button>`;
  else if (nowConfirm) {
    const over = nowConfirm === NOW_OVER;
    html = `<span id="nowAsk"${over ? ' class="now-ask"' : ''}>${escapeHtml(over ? nowOverText : NOW_ASK[nowConfirm])}</span>
      <button type="button" class="primary" data-now="${nowConfirm}" aria-describedby="nowAsk">${over ? 'Положить поверх' : 'Да'}</button>
      <button type="button" class="btn-ghost" data-now="cancel" aria-describedby="nowAsk">Отмена</button>`;
  } else if (button && button.action === 'install') {
    html = `<a class="btn" href="${PLAY_URL}" target="_blank" rel="noopener">${escapeHtml(button.label)}</a>`;
  } else if (button) {
    html = `<button type="button" class="primary" data-now="${button.action}">${escapeHtml(button.label)}</button>`;
  }
  const undo = nowBusy || nowConfirm ? null : nowUndoFor(s);
  if (undo) html += `<button type="button" class="btn-ghost" data-now="${undo.action}">${escapeHtml(undo.label)}</button>`;
  if (nowError) html += `<span class="now-error" role="alert">${escapeHtml(nowError)}</span>`;
  return html;
}

function nowRender() {
  const s = nowShown();
  if (!s) return;
  if (nowErrorFor !== s.id) nowError = '';
  // Пока человек думал, повод пропал — вопрос тоже.
  const asked = nowConfirm === NOW_OVER ? 'add-camera' : nowConfirm;
  const offered = [s.button, nowUndoFor(s)].some((b) => b && b.action === asked);
  if (nowConfirm && (!offered || nowDead())) nowConfirm = '';
  nowCardEl.hidden = false;
  nowCardEl.dataset.tone = s.tone;
  document.body.classList.toggle('panel-dead', nowDead());
  nowTick();
  const actions = nowActionsHtml(s);
  const held = nowActionsEl.contains(document.activeElement);
  nowActionsEl.hidden = !actions;
  if (setHtml(nowActionsEl, actions)) {
    nowFocus = nowFocus || held;
    nowKeepFocus();
  }
  nowNetsEl.hidden = !s.nets.length;
  setHtml(nowNetsEl, s.nets.map((n) => `<span class="now-net${n.up ? '' : ' is-off'}">${escapeHtml(n.label)}<i style="--share:${n.up ? Number(n.share) : 0}%"></i>${n.up ? `${Number(n.share)} %` : 'нет'}</span>`).join(''));
  nowDetailsEl.hidden = !s.details.length;
  setHtml(nowDetailsEl, s.details.length ? detailsHtml('Подробнее', s.details.map((d) => `<div>${escapeHtml(d)}</div>`).join('')) : '');
  setHtml(nowChainEl, s.chain.map((l) => `<li class="now-link is-${l.state}"><span class="now-badge">${icon(NOW_ICONS[l.id])}</span><b>${escapeHtml(l.label)}</b><span>${escapeHtml(l.note)}</span></li>`).join(''));
}

// Кнопку нажали с клавиатуры, а разметка сменилась: без этого фокус улетел бы в начало страницы. На вопросе встаём на
// «Отмена»: зажатый Enter не должен ответить «да» за человека. Кнопок не осталось — на саму карточку.
function nowKeepFocus() {
  if (!nowFocus || nowBusy) return;
  nowFocus = false;
  if (document.activeElement && document.activeElement !== document.body) return; // человек уже ушёл дальше
  const next = nowActionsEl.querySelector(nowConfirm ? '[data-now="cancel"]' : 'button, a');
  (next || nowCardEl).focus({ preventScroll: true });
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
  if (!res.ok || answer.ok === false) throw Object.assign(new Error(answer.message || answer.error || 'Не получилось'), { needsOver: answer.needsOver === true });
  return answer;
}

// Сначала шаги раскрываются (FLOW_OPEN_MS из source.js), потом едем к нужному: на ещё короткой странице код остался бы под нижним краем.
function nowScrollTo(key, unfold) {
  setTimeout(() => {
    const el = flowPanelEl.querySelector(`[data-step-key="${key}"]`) || flowPanelEl;
    const howto = unfold && el.querySelector('details');
    if (howto) howto.open = true; // просили показать — разворачивать самому не нужно
    const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    el.scrollIntoView({ block: 'center', behavior: calm ? 'auto' : 'smooth' });
  }, FLOW_OPEN_MS);
}

function nowOpenConnect(key, unfold) {
  setSection('connect');
  // Код для Bondcast есть только в своей ветке. «Другое приложение» человек выбрал сам — его и показываем.
  if (activeFlowId === 'invite') setActiveFlow('bondcast');
  setupOpen = true;
  renderFlowList();
  nowScrollTo(key, unfold);
}

async function nowAddCamera(over) {
  const name = (nowData && nowData.stream) || currentStreamName;
  try {
    await nowPost('/api/obs/camera', { name, over });
  } catch (e) {
    if (!e.needsOver) throw e;
    nowOverText = e.message;
    nowAskFor(NOW_OVER, NOW_OVER_MS);
    return;
  }
  // Менять могло быть и нечего (камера уже стояла) — тогда и возвращать нечего.
  const camera = await fetch(`/api/obs/camera?name=${encodeURIComponent(name)}`).then((r) => r.json()).catch(() => null);
  if (camera && camera.canUndo) nowUndo = { action: 'undo-camera', name, label: 'Вернуть как было', until: Date.now() + NOW_UNDO_MS };
  pollObsCamera(true);
}

// Не ответили — вопрос сам убирается.
function nowAskFor(action, ms) {
  nowConfirm = action;
  nowConfirmTimer = setTimeout(() => { nowConfirm = ''; nowRender(); }, ms);
}

const NOW_ACTIONS = {
  'show-code': async () => {
    nowOpenConnect('final');
    await nowPost('/api/now/code-shown').catch(() => {});
  },
  'show-outside': () => nowOpenConnect('port-5000', true),
  'show-result': () => setSection('telemetry'),
  'show-logs': () => setSection('logs'),
  // Дальше карточку ведёт сервер: «жду ответа», «закрой OBS», «запускается» (now-obs.js).
  'launch-obs': () => connectObs(),
  'add-camera': () => nowAddCamera(false),
  'over-camera': () => nowAddCamera(true),
  'undo-camera': async () => {
    await nowPost('/api/obs/camera/undo', { name: (nowUndo && nowUndo.name) || '' });
    nowUndo = null;
    pollObsCamera(true);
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
    nowAskFor(action, NOW_CONFIRM_MS);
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
