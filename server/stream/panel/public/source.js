// Чем снимают: по умолчанию сразу шаги Bondcast. Другие способы — под строкой «Стримишь не из Bondcast?» внизу;
// выбранный запоминается, и над его шагами стоят заголовок и «Вернуться к Bondcast». Подключается до app.js: тот
// рисует шаги выбранного способа (renderFlowList), отсюда берёт activeFlowId.
const HOME_FLOW = 'bondcast';
const OTHER_FLOWS = [
  { id: 'other-app', icon: 'swap', title: 'Другое приложение', hint: 'Moblin, Larix, PRISM' },
  { id: 'invite', icon: 'users', title: 'Компьютер друга', hint: 'Друг стримит из OBS' },
];
const FLOW_KEY = 'bondcast_flow';
// Раскрытие длится .22s (animateHeight): раньше страница ещё не выросла и докручивать некуда.
const FLOW_OPEN_MS = 240;

const flowHeadEl = document.getElementById('flowHead');
const flowTitleEl = document.getElementById('flowTitle');
const flowBackEl = document.getElementById('flowBack');
const flowOtherEl = document.getElementById('flowOther');
const flowOtherBtn = document.getElementById('flowOtherBtn');
const flowOtherBodyEl = document.getElementById('flowOtherBody');
const flowChoiceEl = document.getElementById('flowChoice');

const knownFlow = (id) => (OTHER_FLOWS.some((f) => f.id === id) ? id : HOME_FLOW);
let activeFlowId = knownFlow(localStorage.getItem(FLOW_KEY));
let flowChoiceOpen = false;

// Способ выбран всегда: повторное нажатие ничего не закрывает.
function setActiveFlow(id) {
  activeFlowId = knownFlow(id);
  localStorage.setItem(FLOW_KEY, activeFlowId);
  flowChoiceOpen = false;
  renderFlowList();
}

function renderFlowSource() {
  const other = OTHER_FLOWS.find((f) => f.id === activeFlowId);
  flowHeadEl.hidden = !other;
  setHtml(flowTitleEl, other ? escapeHtml(other.title) : '');
  flowOtherEl.hidden = !!other;
  flowOtherBtn.setAttribute('aria-expanded', String(flowChoiceOpen));
  flowChoiceEl.hidden = !flowChoiceOpen;
  setHtml(flowChoiceEl, OTHER_FLOWS.map((f) => `
    <button type="button" class="flow-pill" data-flow="${f.id}">
      <span class="flow-pill-badge">${icon(f.icon)}</span>
      <span class="flow-pill-title"><b>${escapeHtml(f.title)}</b><span class="flow-hint">${escapeHtml(f.hint)}</span></span>
    </button>`).join(''));
}

function flowShow(el, block) {
  const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  el.scrollIntoView({ block, behavior: calm ? 'auto' : 'smooth' });
}

// Нажатая кнопка пропала вместе со строкой: фокус — на начало новых шагов, и оно же на экране.
function pickFlow(id) {
  setActiveFlow(id);
  const el = activeFlowId === HOME_FLOW ? flowPanelEl : flowTitleEl;
  el.focus({ preventScroll: true });
  if (el.getBoundingClientRect().top < 0) flowShow(el, 'start');
}

function toggleFlowChoice() {
  flowChoiceOpen = !flowChoiceOpen;
  animateHeight(flowOtherBodyEl, renderFlowSource);
  if (flowChoiceOpen) setTimeout(() => { if (flowChoiceOpen) flowShow(flowOtherEl, 'nearest'); }, FLOW_OPEN_MS);
}

flowBackEl.addEventListener('click', () => pickFlow(HOME_FLOW));
flowOtherBtn.addEventListener('click', toggleFlowChoice);
flowChoiceEl.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-flow]');
  if (btn) pickFlow(btn.dataset.flow);
});
