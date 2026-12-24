// «Сейчас в эфире»: добавлен ли этот эфир в OBS, и кнопка «Добавить» или «Убрать». Копировать ссылку
// не нужно: всё делает сервер (panel/obs-camera.js). Рисует app.js — renderServerStreams() зовёт liveObsHtml().
const LIVE_OBS_POLL_MS = 5000;
const LIVE_OBS_FAST_MS = 1500; // OBS запускается — человек смотрит на экран и ждёт
const LIVE_OBS_SAID_MS = 20000;
const LIVE_OBS_ASK_MS = 8000;
const LIVE_OBS_TIMEOUT_MS = 15000;
const LIVE_OBS_RUN_MS = 60000; // правка OBS — это десяток запросов, занятый OBS отвечает долго

const liveObs = new Map(); // имя эфира → { view, busy, ask: 'remove' | 'over', text }
let liveObsPolling = false;
let liveObsPolledAt = 0;

const liveObsOf = (name) => {
  if (!liveObs.has(name)) {
    liveObs.set(name, { view: null, busy: '', ask: '', text: '' });
    setTimeout(() => liveObsPoll(true), 0); // новый эфир — не ждём очередного опроса
  }
  return liveObs.get(name);
};

// Что написать и какую кнопку дать: [огонёк, слова, сцена или пояснение, действие, подпись].
function liveObsWords(v) {
  const scene = v.scene ? `«${v.scene}»` : '';
  switch (v.state) {
    case 'ready':
      if (v.hidden) return v.inside ? ['wait', 'Скрыто в OBS', `Внутри «${v.inside}»`] : ['wait', 'Скрыто в OBS', scene, 'add', 'Показать'];
      if (v.inside) return ['ok', 'Добавлено в OBS', scene];
      if (v.here) return ['ok', 'Добавлено в OBS', scene, 'remove', 'Убрать'];
      return v.fallback ? ['ok', 'Добавлено в OBS', scene] : ['wait', 'Добавлено в OBS', `Открыта другая сцена, а эфир в ${scene}`, 'add', 'Добавить и сюда'];
    case 'none':
      if (v.reason) return ['bad', 'В OBS без картинки', '', 'add', 'Исправить'];
      return v.fallback ? ['wait', 'Нет в OBS', 'Там открыта заставка'] : ['wait', 'Нет в OBS', '', 'add', 'Добавить'];
    case 'closed': return v.sure ? ['bad', 'OBS закрыт', '', 'connect', 'Запустить'] : ['bad', 'OBS не отвечает', '', 'connect', 'Подключить'];
    case 'disabled':
    case 'password': return ['bad', 'OBS не пускает панель', '', 'connect', 'Подключить'];
    default: return ['bad', 'OBS не отвечает', '', 'connect', 'Подключить'];
  }
}

function liveObsHtml(name) {
  const s = liveObsOf(name);
  const say = (mark, text, buttons = '', { long = false, meta = '' } = {}) => `<div class="live-obs" data-live-name="${escapeHtml(name)}">${mark}
    <span class="live-obs-txt${long ? ' live-obs-long' : ''}" role="status">${escapeHtml(text)}${meta ? `<span class="meta">${escapeHtml(meta)}</span>` : ''}</span>${buttons}</div>`;
  const button = (action, label, look = '') => `<button type="button" class="${look}" data-live-obs="${action}">${label}</button>`;
  const cancel = button('cancel', 'Отмена', 'btn-ghost');
  if (s.busy) return say('<span class="spinner"></span>', s.busy);
  if (s.ask === 'remove') return say('', 'Зрители перестанут его видеть', button('remove-yes', 'Убрать') + cancel, { long: true });
  if (s.ask === 'over') return say('', s.text, button('over', 'Положить поверх') + cancel, { long: true });
  // Такое имя сервер в OBS не добавит — остаётся ссылка.
  if (s.manual) return `<button type="button" class="copy-addr" data-value="${escapeHtml(obsPlayUrl(name))}">Ссылка для OBS</button>`;
  if (!s.view) return say('', 'Смотрю, что в OBS…');
  const link = s.view.link || {};
  if (OBS_LINK_BUSY.includes(link.step)) return say(dot('wait'), link.text || 'Подключаю OBS…');
  const [light, words, about, action, label] = liveObsWords(s.view);
  const meta = action === 'connect' && link.text ? link.text : about; // почему прошлое «Подключить» не вышло
  const html = say(dot(light), words, action ? button(action, label, action === 'remove' ? 'btn-ghost' : '') : '', { meta });
  return s.text ? html + `<div class="row-meta" role="alert">${escapeHtml(s.text)}</div>` : html;
}

// Разметка сменилась под нажатой кнопкой — фокус клавиатуры остаётся в той же строке. На вопросе встаём
// на «Отмена»: зажатый Enter не должен ответить за человека.
// keep — кнопка этой строки исчезала на время работы; человек уже ушёл в другое место — не перехватываем.
function liveObsRender(name, keep = false) {
  const active = document.activeElement;
  const held = active && active.closest('[data-live-name]');
  const back = held ? held.dataset.liveName : keep && (!active || active === document.body) ? name : null;
  renderServerStreams(latestStreams);
  if (back === null || (held && held.isConnected)) return;
  const row = [...document.querySelectorAll('[data-live-name]')].find((el) => el.dataset.liveName === back);
  const next = row && (row.querySelector('[data-live-obs="cancel"]') || row.querySelector('button'));
  if (next) next.focus({ preventScroll: true });
}

async function liveObsLook(name) {
  const s = liveObsOf(name);
  const res = await fetch(`/api/obs/camera?name=${encodeURIComponent(name)}`, { signal: AbortSignal.timeout(LIVE_OBS_TIMEOUT_MS) });
  if (res.status === 400 && !s.manual) {
    s.manual = true;
    liveObsRender(name);
  }
  if (!res.ok) throw new Error();
  const view = await res.json();
  const changed = JSON.stringify(view) !== JSON.stringify(s.view);
  s.view = view;
  if (changed) liveObsRender(name);
}

const liveObsLinking = () => [...liveObs.values()].some((s) => s.view && s.view.link && OBS_LINK_BUSY.includes(s.view.link.step));

async function liveObsPoll(now = false) {
  const wait = liveObsLinking() ? LIVE_OBS_FAST_MS : LIVE_OBS_POLL_MS;
  if (liveObsPolling || document.hidden || (!now && Date.now() - liveObsPolledAt < wait)) return;
  liveObsPolling = true;
  liveObsPolledAt = Date.now();
  const names = latestStreams.map((s) => s.name);
  for (const name of liveObs.keys()) if (!names.includes(name) && !liveObs.get(name).busy) liveObs.delete(name);
  // По очереди: у OBS один провод, а эфиров бывает несколько.
  for (const name of names) await liveObsLook(name).catch(() => {});
  liveObsPolling = false;
}

function liveObsAsk(name, ask, text = '') {
  const s = liveObsOf(name);
  const mine = { view: s.view, busy: '', ask, text, scene: (s.view && s.view.scene) || '' }; // сцена, про которую спросили
  liveObs.set(name, mine);
  // Не ответили — вопрос сам убирается.
  setTimeout(() => {
    if (liveObs.get(name) !== mine || !mine.ask) return;
    mine.ask = '';
    mine.text = '';
    liveObsRender(name);
  }, ask === 'over' ? 30000 : LIVE_OBS_ASK_MS);
}

async function liveObsRun(name, action) {
  const s = { ...liveObsOf(name), ask: '', text: '', busy: action === 'remove-yes' ? 'Убираю…' : 'Добавляю…' };
  liveObs.set(name, s);
  liveObsRender(name);
  const late = new Promise((_, no) => { setTimeout(() => no(new Error('OBS долго не отвечает. Посмотри, что в нём')), LIVE_OBS_RUN_MS); });
  let answer;
  try {
    answer = await Promise.race([late, action === 'remove-yes'
      ? obsCameraPost('/api/obs/camera/remove', { name, scene: s.scene })
      : obsCameraPost('/api/obs/camera', { name, over: action === 'over' })]);
  } catch (e) {
    answer = { ok: false, message: e.message };
  }
  await liveObsLook(name).catch(() => {});
  s.busy = '';
  if (answer.needsOver) liveObsAsk(name, 'over', answer.message);
  else if (!answer.ok) { // получилось — это и так видно в строке
    s.text = answer.message;
    setTimeout(() => { if (liveObs.get(name) === s && s.text) { s.text = ''; liveObsRender(name); } }, LIVE_OBS_SAID_MS);
  }
  liveObsRender(name, true);
  // «Вернуть как было» в карточке «Сейчас» — про прежнее нажатие, а этот эфир уже изменили.
  if (answer.ok && nowUndo && nowUndo.action === 'undo-camera' && nowUndo.name === name) nowUndo = null;
  pollObsCamera(true);
  nowPoll();
}

document.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-live-obs]');
  if (!btn) return;
  const name = btn.closest('[data-live-name]').dataset.liveName;
  const action = btn.dataset.liveObs;
  if (action === 'connect') { connectObs(); setTimeout(() => liveObsPoll(true), LIVE_OBS_FAST_MS); }
  else if (action === 'remove') { liveObsAsk(name, 'remove'); liveObsRender(name, true); }
  else if (action === 'cancel') { liveObs.set(name, { ...liveObsOf(name), ask: '', text: '' }); liveObsRender(name, true); }
  else liveObsRun(name, action);
});

document.addEventListener('DOMContentLoaded', () => {
  document.addEventListener('visibilitychange', () => liveObsPoll(true));
  setInterval(liveObsPoll, 500);
});
