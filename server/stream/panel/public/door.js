// Раздел «Вход с других устройств»: сама панель видна только на своём компьютере, остальным — по паролю (panel/door.js на сервере).
const doorBody = document.getElementById('doorBody');
let doorChanging = false; // открыта строка «Сменить пароль»

async function doorLoad() {
  try {
    const res = await fetch('/api/door');
    if (res.ok) doorState = await res.json();
  } catch (e) { /* «Панель не отвечает» уже сказано наверху */ }
  doorDraw();
  renderSectionNav();
}

async function doorSend(action, body = {}) {
  const say = document.getElementById('doorSay');
  const buttons = [...doorBody.querySelectorAll('button')];
  buttons.forEach((b) => { b.disabled = true; });
  try {
    const res = await fetch(`/api/door/${action}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    const answer = await res.json();
    if (!res.ok) throw new Error(answer.error);
    doorChanging = false;
    await doorLoad();
    doorBody.querySelector('button, input')?.focus();
  } catch (e) {
    buttons.forEach((b) => { b.disabled = false; });
    say.textContent = e instanceof TypeError ? 'Панель не ответила. Попробуй ещё раз' : e.message;
  }
}

const doorForm = (label, button) => `
  <form id="doorForm">
    <label class="field-label" for="doorPassword">${label}</label>
    <div class="name-row">
      <input type="password" id="doorPassword" autocomplete="new-password" minlength="8" maxlength="128" required placeholder="Не короче 8 знаков">
      <button type="submit" class="primary btn-lg">${button}</button>
    </div>
  </form>`;

function doorDraw() {
  if (!doorState) return;
  const { open, here, urls } = doorState;
  document.getElementById('doorMeta').textContent = open ? 'Открыт, вход по паролю' : 'Закрыт: панель видна только на этом компьютере';
  const say = '<div class="meme-note is-bad" id="doorSay" role="alert"></div>';
  let html;
  if (!here) html = '<div class="row-meta">Закрыть вход или сменить пароль можно на компьютере с сервером</div>';
  else if (!open) html = doorForm('Придумай пароль', 'Открыть') + say;
  else {
    html = `${urls.map((url) => addrRow('Адрес панели для телефона или ноутбука', url, '')).join('')}
      ${doorChanging ? doorForm('Новый пароль', 'Сменить') : ''}
      <div class="meme-actions">
        ${doorChanging ? '' : '<button type="button" id="doorChange">Сменить пароль</button>'}
        <button type="button" class="btn-ghost" id="doorClose">Закрыть вход</button>
      </div>${say}`;
  }
  if (!swapHtml(doorBody, html)) return;
  bindCopyButtons(doorBody);
  const form = document.getElementById('doorForm');
  if (form) form.onsubmit = (e) => { e.preventDefault(); doorSend('open', { password: document.getElementById('doorPassword').value }); };
  const change = document.getElementById('doorChange');
  if (change) change.onclick = () => { doorChanging = true; doorDraw(); document.getElementById('doorPassword').focus(); };
  const close = document.getElementById('doorClose');
  if (close) close.onclick = () => doorSend('close');
}

document.addEventListener('sectionchange', () => { if (uiState.section === 'door') doorLoad(); });
doorLoad();
