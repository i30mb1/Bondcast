// --- Шаг «Камера в OBS» и «Подключить OBS» -------------------------------------------
// Что показать и что нажать, решает сервер (panel/obs-camera.js, panel/obs-link.js), здесь —
// слова и кнопки. Шаг рисует app.js: obsCameraStepHtml() зовётся из obsSteps().

const OBS_CAMERA_POLL_MS = 5000;
const OBS_CAMERA_FAST_MS = 1500; // OBS запускается или закрывается — человек смотрит на экран и ждёт
const OBS_CAMERA_SAID_MS = 20000; // дальше итог нажатия только мешает: положение уже другое
const OBS_LINK_BUSY = ['waiting', 'working', 'close', 'opening'];

let obsCamera = null;        // последний ответ /api/obs/camera
let obsCameraName = null;    // про какой эфир этот ответ
let obsCameraPending = null; // 'add' | 'over' | 'undo'
let obsCameraResult = null;  // { ok, message, needsOver, name } — итог последнего нажатия
let obsCameraPolledAt = 0;
let obsCameraPolling = false;

const obsLinkBusy = () => Boolean(obsCamera && obsCamera.link && OBS_LINK_BUSY.includes(obsCamera.link.step));

function obsCameraButton(action, label, busyLabel, look = 'primary') {
  const busy = obsCameraPending === action;
  return `<button type="button" data-obs-camera="${action}" class="${look}"${obsCameraPending ? ' disabled' : ''}>${busy ? busyLabel : label}</button>`;
}

// Заголовок, пояснение и кнопка для состояния из ответа сервера.
function obsCameraWords(s) {
  const scene = s.scene ? `«${s.scene}»` : '';
  switch (s.state) {
    case 'ready': {
      if (s.hidden && s.inside) return { title: 'Камера в OBS скрыта', meta: `Включи её глазик внутри «${s.inside}»` };
      if (s.hidden) return { title: 'Камера в OBS скрыта', meta: `В сцене ${scene}`, right: obsCameraButton('add', 'Показать', 'Показываю…') };
      if (s.here) return { ok: true, title: `Камера в OBS · сцена ${scene}` };
      if (s.fallback) return { ok: true, title: `Камера в OBS · сцена ${scene}` };
      return { ok: true, title: `Камера в OBS · сцена ${scene}`, extra: obsCameraButton('add', 'Добавить и в открытую сцену', 'Добавляю…', '') };
    }
    case 'none':
      if (s.reason) {
        return {
          title: 'Камера в OBS не покажет картинку',
          meta: s.reason === 'old_address' ? 'В ней старый адрес компьютера' : 'В ней другое имя стрима',
          right: obsCameraButton('add', 'Исправить', 'Исправляю…'),
        };
      }
      if (s.fallback) return { title: 'Добавь камеру в OBS', meta: `Сейчас открыта заставка ${scene} — открой другую сцену` };
      return { title: 'Добавь камеру в OBS', meta: `Появится в сцене ${scene}`, right: obsCameraButton('add', 'Добавить', 'Добавляю…') };
    case 'closed':
      return s.sure
        ? { title: 'OBS закрыт', meta: 'Без него зрители тебя не видят', connect: 'Запустить OBS' }
        : { title: 'Подключи OBS', meta: 'Он закрыт или не пускает панель', connect: 'Подключить OBS' };
    case 'disabled': return { title: 'OBS не пускает панель', meta: 'Закрой OBS — остальное сделаю сам', connect: 'Подключить OBS' };
    case 'password': return { title: 'OBS не пускает панель', meta: 'Нужен пароль — возьму его сам', connect: 'Подключить OBS' };
    default: return { title: 'OBS не отвечает', meta: 'Если он завис — закрой и открой снова', connect: 'Подключить OBS' };
  }
}

// Ссылка руками остаётся всегда: OBS бывает и на другом компьютере. Стоит под шагом во всю
// ширину (.obs-camera-manual): рядом с кнопкой на телефоне адрес не поместился бы.
function obsCameraManualHtml(name) {
  const lan = obsLanUrl(name);
  return `
    <details class="nested obs-camera-manual">
      <summary>Вручную</summary>
      <div class="body">
        ${pathHtml('В OBS: Источники → + → Медиаисточник → «Ввод»')}
        ${addrRow('', obsPlayUrl(name))}
        ${lan ? `<details class="nested"><summary>OBS на другом компьютере</summary><div class="body">${addrRow('', lan)}</div></details>` : ''}
      </div>
    </details>`;
}

function obsCameraStepHtml(name) {
  const s = obsCameraName === name ? obsCamera : null;
  const manual = obsCameraManualHtml(name);
  if (!s) return stepHtml(NUM, 'Добавь камеру в OBS', 'Смотрю, что в OBS…', '', manual);
  const w = obsCameraWords(s);
  const link = s.link || {};
  let right = w.right || '';
  let line = '';
  if (w.connect) {
    right = obsLinkBusy() ? '<span class="spinner"></span>'
      : `<button type="button" class="primary" data-obs-camera="connect">${w.connect}</button>`;
    if (link.text) line = link.text;
  }
  const result = obsCameraResult && obsCameraResult.name === name ? obsCameraResult : null;
  let said = result && !w.connect ? result.message : '';
  if (said && result.needsOver) {
    line = said;
    said = '';
    right = obsCameraButton('over', 'Положить поверх', 'Добавляю…');
  }
  // «Камера в сцене «…»» уже сказано заголовком шага.
  if (w.ok && /^Камера (уже )?в сцене «[^»]*»$/.test(said)) said = '';
  // Правка могла быть в другой сцене — тогда говорим в какой, чтобы камера не пропала неожиданно.
  const elsewhere = s.canUndo && s.undoScene && !(s.here && s.undoScene === s.scene);
  const undo = s.canUndo ? obsCameraButton('undo', `Вернуть как было${elsewhere ? ` в «${escapeHtml(s.undoScene)}»` : ''}`, 'Возвращаю…', 'btn-ghost') : '';
  if (!right && !elsewhere) right = undo;
  const row = [w.extra, right === undo ? '' : undo].filter(Boolean).join('');
  const extra = `${said ? `<div class="status-line">${dot(result.ok ? 'ok' : 'wait')}${escapeHtml(said)}</div>` : ''}${row ? `<div class="obs-camera-row">${row}</div>` : ''}`;
  if (w.ok) return compactStepHtml('ok', escapeHtml(w.title), right + manual, extra);
  // Пока скрипт работает, его слова важнее общих: «Закрой OBS» — это и есть то, что надо сделать.
  return stepHtml(NUM, escapeHtml(w.title), escapeHtml(line || w.meta), extra, right + manual);
}

async function obsCameraPost(url, body = {}) {
  const res = await fetch(url, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
  const data = await res.json().catch(() => ({}));
  if (!res.ok && !data.message) throw new Error(data.error || 'Панель не ответила');
  return data;
}

// Эфир, для которого открыты шаги: свой или приглашённого друга.
const obsCameraStream = () => (activeFlowId === 'invite' ? inviteStreamName : currentStreamName);

async function pollObsCamera(force = false) {
  const name = obsCameraStream();
  const wait = obsLinkBusy() ? OBS_CAMERA_FAST_MS : OBS_CAMERA_POLL_MS;
  const due = force || obsCameraName !== name || Date.now() - obsCameraPolledAt >= wait;
  if (!due || obsCameraPolling || document.hidden || !name || !activeFlowId) return;
  obsCameraPolling = true;
  obsCameraPolledAt = Date.now();
  try {
    const res = await fetch(`/api/obs/camera?name=${encodeURIComponent(name)}`);
    if (!res.ok) throw new Error();
    const next = await res.json();
    const changed = obsCameraName !== name || JSON.stringify(next) !== JSON.stringify(obsCamera);
    // OBS ожил — оживают и остальные карточки, которым он нужен.
    if (obsCamera && obsCamera.scene === null && next.scene !== null) refreshObsScenes();
    obsCamera = next;
    obsCameraName = name;
    if (changed) renderFlowList();
  } catch (e) { /* панель не ответила — следующий опрос поправит */ } finally {
    obsCameraPolling = false;
  }
}

async function runObsCamera(action, name = obsCameraStream()) {
  if (obsCameraPending) return obsCameraResult;
  obsCameraPending = action;
  obsCameraResult = null;
  renderFlowList();
  try {
    obsCameraResult = action === 'undo'
      ? await obsCameraPost('/api/obs/camera/undo')
      : await obsCameraPost('/api/obs/camera', { name, over: action === 'over' });
  } catch (e) {
    obsCameraResult = { ok: false, message: e.message };
  }
  obsCameraResult.name = name;
  obsCameraPending = null;
  const said = obsCameraResult;
  setTimeout(() => { if (obsCameraResult === said) { obsCameraResult = null; renderFlowList(); } }, OBS_CAMERA_SAID_MS);
  renderFlowList();
  await pollObsCamera(true);
  return said;
}

// Запустить OBS и заодно наладить связь. Панель в контейнере сама не может ни того ни другого:
// ссылку bondcast-obs:// Windows отдаёт launch-obs.ps1. Сначала предупреждаем панель, что кнопку
// нажал человек, — без этого скрипт настройки OBS не тронет.
async function connectObs() {
  const started = obsCameraPost('/api/obs/link/start').catch(() => {});
  await Promise.race([started, new Promise((r) => { setTimeout(r, 1500); })]);
  window.location.href = 'bondcast-obs://connect';
  pollObsCamera(true);
}

document.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-obs-camera]');
  if (!btn) return;
  if (btn.dataset.obsCamera === 'connect') connectObs();
  else runObsCamera(btn.dataset.obsCamera);
});
// Файл стоит перед app.js (тот рисует шаг сразу при загрузке), а опрос ждёт его переменных.
document.addEventListener('DOMContentLoaded', () => {
  document.addEventListener('visibilitychange', () => pollObsCamera(true));
  setInterval(pollObsCamera, 500);
  pollObsCamera(true);
});
