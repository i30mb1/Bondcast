// --- Голосование за баллы: вопрос, ход, победитель ------------------------------------------
// Всё помнит Twitch, панель только спрашивает (panel/twitch-votes.js): начатое на телефоне или на сайте видно и здесь.
// Узлы, строки и кнопки входа берёт из memes.js и rewards.js, поэтому подключается после них.
const VOTES_POLL_MS = 3000;
const VOTES_MAX_OPTION = 25;
const VOTES_MIN = 2;
const VOTES_MAX = 10;
const VOTES_ARM_MS = 700; // кнопка встаёт туда, где был ответ: двойной клик не должен раздать баллы
const VOTES_USUAL = ['Да', 'Нет']; // подходят к большинству вопросов

let votesView = null;
let votesMisses = 0;    // столько опросов подряд без ответа; прежнее оставляем на экране
let votesPolledAt = 0;
let votesPolling = false;
let votesChanges = 0;   // ответ, спрошенный до нажатия, уже не нужен
let votesPicked = null; // { vote, option, at } — победитель, которого ещё не подтвердили
let votesBusy = false;
let votesError = '';

const votesTime = (ms) => { const s = Math.max(0, Math.ceil(ms / 1000)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
const votesLeft = (vote) => votesTime(vote.endsAt - Date.now());
const votesIsLive = (vote) => Boolean(vote) && ['ACTIVE', 'LOCKED'].includes(vote.status);
function votesPercents(options) {
  const all = options.reduce((sum, o) => sum + o.points, 0);
  return options.map((o) => (all ? Math.round((o.points * 100) / all) : 0));
}

// --- Команды ---

async function votesSend(what, body) {
  if (votesBusy) return false;
  votesBusy = true;
  votesError = '';
  votesChanges += 1;
  votesDraw();
  let isDone = true;
  try {
    await memesSendJson(`/api/votes/${what}`, body);
  } catch (e) {
    isDone = false;
    votesError = e.message;
  }
  votesChanges += 1;
  await votesFetch();
  votesBusy = false;
  votesDraw();
  return isDone;
}

// --- Идёт или ждёт победителя ---

function votesBar({ title }, percent) {
  const fill = memesNode('i');
  fill.style.width = `${percent}%`;
  return memesNode('div', { className: 'vote-bar' }, [fill, memesNode('b', { textContent: title }), memesNode('b', { textContent: `${percent}%` })]);
}

function votesGive(id, winner) {
  if (votesPicked && performance.now() - votesPicked.at >= VOTES_ARM_MS) votesSend('finish', { id, winner });
}

function votesCard({ vote, picked, busy }) {
  const lock = (button) => { button.setAttribute('aria-disabled', String(busy)); return button; };
  const button = (text, run, className, act) => lock(memesButton(text, () => { if (!votesBusy) run(); }, className, { 'data-act': act }));
  const cancel = button('Отменить и вернуть всем', () => votesSend('cancel', { id: vote.id }), '', 'cancel');
  const question = memesNode('h3', { className: 'meme-head', textContent: vote.title });
  if (vote.status === 'RESOLVED') {
    const winner = vote.options.find((o) => o.id === vote.winner);
    return memesNode('div', { className: 'stack-s' }, [question, memesNode('div', { className: 'meme-good', textContent: `Баллы у тех, кто выбрал «${winner ? winner.title : ''}»` })]);
  }
  if (vote.status === 'CANCELED') return memesNode('div', { className: 'stack-s' }, [question, memesNode('div', { textContent: 'Баллы вернулись всем' })]);
  if (vote.status === 'ACTIVE') {
    const percents = votesPercents(vote.options);
    return memesNode('div', { className: 'stack' }, [
      memesNode('div', { className: 'meme-line' }, [memesNode('div', { className: 'meme-name' }, [question]), memesNode('span', { className: 'meme-text' }, ['Ещё ', memesNode('span', { className: 'vote-left', textContent: votesLeft(vote) })])]),
      memesNode('div', { className: 'stack-s' }, vote.options.map((o, i) => votesBar(o, percents[i]))),
      memesNode('div', { className: 'meme-actions' }, [button('Закончить приём', () => votesSend('lock', { id: vote.id }), 'primary', 'lock'), cancel]),
    ]);
  }
  const winner = vote.options.find((o) => o.id === picked);
  if (winner) {
    return memesNode('div', { className: 'stack' }, [
      memesNode('div', {}, [memesNode('h3', { className: 'meme-head', textContent: `Отдать баллы тем, кто выбрал «${winner.title}»?` }), memesNode('div', { className: 'meme-text', textContent: 'Потом не отменить' })]),
      memesNode('div', { className: 'meme-actions' }, [
        button('Отдать баллы', () => votesGive(vote.id, winner.id), 'primary', 'give'),
        button('Другой ответ', () => { votesPicked = null; votesDraw(); }, '', 'other'),
      ]),
    ]);
  }
  return memesNode('div', { className: 'stack' }, [
    memesNode('div', {}, [memesNode('div', { className: 'meme-text', textContent: vote.title }), memesNode('h3', { className: 'meme-head', textContent: 'Кто победил?' })]),
    memesNode('div', { className: 'vote-winners' }, vote.options.map((o) => button(o.title, () => { votesPicked = { vote: vote.id, option: o.id, at: performance.now() }; votesDraw(); }, 'primary btn-lg', `win-${o.id}`))),
    memesNode('div', { className: 'meme-actions' }, [cancel]),
  ]);
}

// --- Вопрос. Поля не перерисовываем: в них печатают ---

const votesInputs = () => [...memesEl('votesOptions').querySelectorAll('input')];
function votesAnswers() { return votesInputs().map((i) => i.value.trim()).filter(Boolean); }

function votesNumber() {
  const inputs = votesInputs();
  inputs.forEach((input, i) => {
    input.setAttribute('aria-label', `Ответ ${i + 1}`);
    input.placeholder = `Ответ ${i + 1}`;
    input.nextElementSibling.hidden = inputs.length <= VOTES_MIN;
    input.nextElementSibling.setAttribute('aria-label', `Убрать ответ ${i + 1}`);
  });
  memesEl('votesAdd').hidden = inputs.length >= VOTES_MAX;
}

function votesAddOption(value = '') {
  const row = memesNode('div', { className: 'vote-option' });
  row.append(memesNode('input', { type: 'text', maxLength: VOTES_MAX_OPTION, value, autocomplete: 'off' }), memesIconButton('x', () => {
    row.remove();
    votesNumber();
    votesInputs().at(-1).focus();
  }, 'meme-x'));
  // «Да» и «Нет» вписаны за человека: своё слово их заменяет
  row.firstChild.onfocus = (e) => { if (VOTES_USUAL.includes(e.target.value)) e.target.select(); };
  memesEl('votesOptions').append(row);
  votesNumber();
}

const votesMinutesShow = () => { memesEl('votesMinutesOut').textContent = `${memesEl('votesMinutes').value} мин`; };

function votesReset() {
  memesEl('votesMinutes').value = 2;
  votesMinutesShow();
  memesEl('votesTitle').value = '';
  memesEl('votesOptions').replaceChildren();
  VOTES_USUAL.forEach((text) => votesAddOption(text));
}

function votesProblem(title, options) {
  if (!title) return 'Напишите вопрос';
  if (options.length < VOTES_MIN) return 'Нужно хотя бы два ответа';
  return new Set(options.map((o) => o.toLowerCase())).size < options.length ? 'Ответы должны отличаться' : '';
}

async function votesStart() {
  const title = memesEl('votesTitle').value.trim();
  const options = votesAnswers();
  votesError = votesProblem(title, options);
  if (votesError) { votesDraw(); return; }
  if (await votesSend('open', { title, options, seconds: Number(memesEl('votesMinutes').value) * 60 })) votesReset();
}

// --- Страница ---

function votesDraw() {
  const { access, vote, why } = votesView || {};
  const live = votesIsLive(vote);
  if (!vote || (votesPicked && votesPicked.vote !== vote.id)) votesPicked = null;
  memesEl('votesMark').hidden = !live;
  memesEl('votesMark').textContent = live && vote.status === 'LOCKED' ? '· кто победил?' : '· идёт';
  memesSync(memesEl('votesLive'), vote ? [{ key: vote.id, data: { vote, picked: votesPicked && votesPicked.option, busy: votesBusy } }] : [], votesCard);
  memesEl('votesLive').hidden = !vote;
  memesEl('votesForm').hidden = access !== 'ready' || live;
  memesEl('votesStart').setAttribute('aria-disabled', String(votesBusy));
  memesEl('votesStart').textContent = votesBusy ? 'Ждём Twitch…' : 'Начать';
  // «Войдите в Twitch» для вошедших впервые уже сказано под шапкой раздела
  memesEl('votesAgain').hidden = access !== 'again';
  const error = votesError || (access === 'ready' && why) || (votesMisses > (votesView ? 1 : 0) ? MEMES_SILENT : '');
  memesEl('votesError').textContent = error || '';
  memesEl('votesError').hidden = !error;
  memesEl('votesCard').hidden = !error && !vote && access !== 'ready' && access !== 'again';
}

async function votesFetch() {
  votesPolledAt = Date.now();
  const asked = votesChanges;
  const view = await memesAsk('/api/votes').catch(() => null);
  if (asked !== votesChanges) return;
  votesMisses = view ? 0 : votesMisses + 1;
  if (view) votesView = view;
}

// итог, ушедший с экрана сам, — не перемена: под ним уже могли начать новое
const votesMoment = () => { const vote = votesView && votesView.vote; return votesIsLive(vote) ? `${vote.id} ${vote.status}` : ''; };

async function votesPoll() {
  if (!memesOpen() || votesPolling || votesBusy || Date.now() - votesPolledAt < VOTES_POLL_MS) return;
  votesPolling = true;
  const before = votesMoment();
  await votesFetch();
  if (before !== votesMoment() && !votesBusy) votesError = ''; // это было про другое
  votesPolling = false;
  votesDraw();
}

{
  votesReset();
  memesEl('votesForm').addEventListener('submit', (e) => { e.preventDefault(); votesStart(); });
  memesEl('votesForm').addEventListener('input', () => { if (votesError) { votesError = ''; votesDraw(); } });
  // зажатый Enter прошёл бы от приёма до раздачи баллов сам
  memesEl('votesLive').addEventListener('keydown', (e) => { if (e.repeat && e.key === 'Enter') e.preventDefault(); });
  memesEl('votesAdd').onclick = () => { votesAddOption(); votesInputs().at(-1).focus(); };
  memesEl('votesLogin').onclick = () => rewardsTwitch('login');
  memesEl('votesMinutes').oninput = votesMinutesShow;
  setInterval(() => {
    votesPoll();
    const left = votesView && votesView.vote && document.querySelector('#votesLive .vote-left');
    if (left) left.textContent = votesLeft(votesView.vote);
  }, 500);
}
