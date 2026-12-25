// --- Донаты: список с телефона, показ, чтение вслух, громкость ------------------------------------
// Играет и хранит их телефон, панель показывает его рассказ и передаёт нажатия (panel/donations.js). Имена и сообщения пришли от
// зрителей, поэтому только textContent. Узлы и строки берёт из memes.js и rewards.js, поэтому подключается после них.
const DONATIONS_POLL_MS = 1500;
const DONATIONS_VOICE_BUSY_MS = 2000; // голос ставится — человек смотрит и ждёт
const DONATIONS_VOICE_MS = 60 * 1000;
const DONATIONS_ERROR_MS = 60 * 1000;
const DONATIONS_MARKS = { waiting: ['ждёт', ''], heard: ['только звук', ''], not_shown: ['не показан', 'is-warn'] };

let donationsView = null;
let donationsMisses = 0;    // столько опросов подряд без ответа; прежнее оставляем на экране
let donationsPolledAt = 0;
let donationsPolling = false;
let donationsChanges = 0;   // ответ, спрошенный до нажатия, уже не нужен
const donationsWant = {};   // что выбрали, а телефон ещё не подтвердил: на экране видно сразу
const donationsJobs = new Set();
const donationsErrors = new Map(); // что не вышло — там же, где нажимали: { text, at }
let donationsVolumeHeld = false; // ползунок ведут: `:active` у него под пальцем нет

let donationsVoice = null;  // ответ GET /api/voice/status
let donationsVoiceAt = 0;
let donationsVoiceAsk = null; // { text, anyway } — ждём согласия человека

const donationsOnline = () => donationsMisses < 2 && Boolean(donationsView && donationsView.phone.isOnline);
const donationsIsIn = () => Boolean(donationsView) && ['live', 'connecting'].includes(donationsView.login);
const donationsNow = (name) => (name in donationsWant ? donationsWant[name] : donationsView[name]);
const donationsFail = (key, text) => donationsErrors.set(key, { text, at: Date.now() });
const donationsSaid = (key) => { const e = donationsErrors.get(key); return e && Date.now() - e.at < DONATIONS_ERROR_MS ? e.text : ''; };
const donationsSkipKey = (d) => `skip ${d.id}`;
const donationsName = (d) => d.name || 'Аноним';
const donationsText = (d) => (d.isVoice ? 'Голосовое сообщение' : d.text || 'Без сообщения');

// --- Команды ---

async function donationsSend(what, body) {
  donationsChanges += 1;
  let error = '';
  try {
    await memesSendJson(`/api/donations/${what}`, body);
  } catch (e) {
    error = e.message;
  }
  donationsChanges += 1;
  await donationsFetch();
  return error;
}

async function donationsRun(key, what, body) {
  if (donationsJobs.has(key)) return;
  donationsJobs.add(key);
  donationsErrors.delete(key);
  donationsDraw();
  const error = await donationsSend(what, body);
  if (error) donationsFail(key, error);
  donationsJobs.delete(key);
  donationsDraw();
}

// Передумали, пока ждём телефон, — следом уйдёт последнее выбранное.
async function donationsSet(name, value) {
  if (!donationsOnline()) { donationsDraw(); nudge(memesEl('donationsState')); return; }
  donationsWant[name] = value;
  donationsErrors.delete('set');
  donationsDraw();
  if (donationsJobs.has(name)) return;
  donationsJobs.add(name);
  let sent;
  let error;
  do {
    sent = donationsWant[name];
    error = await donationsSend('set', { [name]: sent });
  } while (!error && donationsWant[name] !== sent);
  if (error) donationsFail('set', error);
  delete donationsWant[name];
  donationsJobs.delete(name);
  donationsDraw();
}

// --- Голос с компьютера (docs/voice.md) ---

// Что сказать под «Читать вслух»: { note, button, act }; null — читает голос с компьютера, говорить не о чем.
function donationsVoiceSay({ state, step, percent, error, works, outdated, installed }) {
  if (state === 'ready') return null;
  if (state === 'installing') return { note: percent === null ? `${step}…` : `${step}, ${percent}%`, isBusy: true };
  if (state === 'starting') return { note: 'Голос включается, это около минуты', isBusy: true };
  const now = works ? '' : 'Пока голосом телефона';
  const note = [now, error].filter(Boolean).join('. ');
  if (state === 'no_gpu') return { note };
  if (installed && !outdated) return { note, button: 'Включить голос', act: 'on' };
  return { note, button: works ? 'Обновить голос' : 'Установить голос', act: 'install' };
}

async function donationsVoiceSend(act, body = {}) {
  if (donationsJobs.has('voice-setup')) return;
  donationsJobs.add('voice-setup');
  donationsVoiceAsk = null;
  donationsErrors.delete('voice');
  donationsDraw();
  try {
    const res = await fetch(`/api/voice/${act}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    const data = await res.json();
    if (res.ok) donationsVoice = data;
    else if (data.canAnyway) donationsVoiceAsk = { text: data.error, anyway: true };
    else donationsFail('voice', data.error || MEMES_SILENT);
  } catch (e) {
    donationsFail('voice', MEMES_SILENT);
  }
  donationsVoiceAt = Date.now();
  donationsJobs.delete('voice-setup');
  donationsDraw();
}

const donationsVoiceNote = ({ note, isBusy }) => memesNode('span', { className: 'meme-note donation-note' }, [isBusy && memesNode('span', { className: 'spinner' }), memesNode('span', { textContent: note })]);
const donationsVoiceButton = ({ button, act, isLocked }) => donationsLocked(memesButton(button, () => {
  if (act === 'on') { donationsVoiceSend('on'); return; }
  donationsErrors.delete('voice');
  donationsVoiceAsk = { text: 'Голос скачается один раз, 4,6 ГБ', anyway: false };
  donationsDraw();
  memesEl('donationsVoiceAsk').querySelector('button').focus();
}, '', { 'data-act': act }), isLocked);

const donationsVoiceConfirm = ({ text, anyway }) => memesNode('div', { className: 'meme-line' }, [
  memesNode('span', { className: 'meme-name', textContent: text }),
  memesButton(anyway ? 'Всё равно установить' : 'Скачать', () => donationsVoiceSend('install', { anyway }), 'primary', { 'data-act': 'yes' }),
  memesButton('Отмена', () => { donationsVoiceAsk = null; donationsDraw(); }, 'btn-ghost', { 'data-act': 'no' }),
]);

// --- Место карточки на кадре ---

let donationsStage = null; // кадр открыт
let donationsBack = null;  // снимок эфира под карточкой

// Как громкость: отпустили — сразу ушло на телефон.
function donationsPlaceTurn() {
  const box = memesEl('donationsStage');
  if (donationsStage) {
    donationsStage = null;
    box.replaceChildren();
    donationsDraw();
    return;
  }
  const stage = rewardsStage({
    isBusy: () => false, touched() {},
    card: rewardsCard(['Лена ', memesNode('span', { className: 'donation-amount', textContent: '500 ₽' })], 'Привет! Удачного эфира'),
    cardPlaced: (place) => donationsSet('place', place),
  });
  donationsStage = stage;
  box.replaceChildren(memesNode('div', { className: 'meme-air' }, [stage.node]), memesNode('span', { className: 'meme-hint', textContent: 'Тащите карточку по кадру. Место одно для донатов и сообщений за баллы' }));
  memesSendJson('/api/memes/frame', {}).then(({ frame }) => { donationsBack = frame; donationsDraw(); }).catch(() => {});
  donationsDraw();
}

function donationsDrawPlace(isOnline) {
  const place = donationsNow('place');
  const why = !isOnline ? 'Телефон не на связи' : place ? '' : 'Обновите Bondcast на телефоне';
  memesEl('donationsPlaceWhy').textContent = why;
  memesEl('donationsStage').hidden = !donationsStage;
  const button = memesEl('donationsPlaceDo');
  button.hidden = Boolean(why) && !donationsStage;
  button.textContent = donationsStage ? 'Готово' : 'Изменить';
  button.setAttribute('aria-expanded', String(Boolean(donationsStage)));
  if (!donationsStage) return;
  donationsStage.background(donationsBack); // пока карточку держат, кадр не меняется — поэтому каждый раз
  donationsStage.card(place || REWARDS_CARD, !why);
}

// --- Строки ---

const donationsWho = (d) => memesNode('div', { className: 'donation-who' }, [memesNode('b', { textContent: donationsName(d) }), ' ', memesNode('span', { className: 'donation-amount', textContent: d.amount })]);
const donationsProblem = (text) => text && memesNode('span', { className: 'meme-note is-bad', role: 'alert', textContent: text });
const donationsLocked = (button, isBusy) => { button.setAttribute('aria-disabled', String(isBusy)); return button; };

const donationsCard = ({ d, isBusy, error }) => memesNode('div', { className: 'meme-line', 'data-donation': d.id }, [
  memesNode('div', { className: 'meme-name' }, [
    memesNode('div', { className: 'donation-muted', textContent: 'Играет на телефоне' }),
    donationsWho(d), memesNode('div', { textContent: donationsText(d) }), donationsProblem(error),
  ]),
  donationsLocked(memesButton('Пропустить', () => donationsRun(donationsSkipKey(d), 'skip', { id: d.id }), 'primary', { 'data-act': 'skip' }), isBusy),
]);

function donationsRow({ d, canReplay, isBusy, error }) {
  const [mark, tone] = DONATIONS_MARKS[d.state] || [];
  return memesNode('div', { className: 'donation-row', tabIndex: -1, 'data-donation': d.id }, [
    memesNode('time', { textContent: rewardsTime(d.at) }),
    memesNode('div', { className: 'donation-text' }, [
      donationsWho(d),
      memesNode('span', { className: 'donation-muted', textContent: donationsText(d) }),
      mark && memesNode('span', { className: `donation-muted ${tone}`, textContent: ` · ${mark}` }),
      donationsProblem(error),
    ]),
    canReplay && donationsLocked(memesButton('Показать ещё раз', () => donationsRun(d.id, 'replay', { id: d.id }), '', { 'data-act': 'replay', 'aria-label': `Показать ещё раз: ${donationsName(d)}, ${d.amount}` }), isBusy),
  ]);
}

// --- Страница ---

// Кнопку входа телефон показывает, только пока донаты включены.
function donationsSayLogin({ login, enabled }) {
  if (login === 'live') return ['ok', 'DonationAlerts подключён'];
  if (login === 'connecting') return ['wait', 'Подключаюсь к DonationAlerts…'];
  const where = `«На кадре» → ${enabled ? '' : 'включить «Донаты» → '}«Войти в DonationAlerts»`;
  return ['wait', login === 'login' ? `DonationAlerts просит войти заново. На телефоне: ${where}` : `Войдите на телефоне: ${where}`];
}

// Нажали с клавиатуры, а кнопка исчезла: остаёмся на том же донате, не на соседней кнопке — зажатый Enter нажал бы её.
function donationsKeepFocus(held) {
  if (held.isConnected || document.activeElement !== document.body) return;
  const at = held.closest('[data-donation]');
  const row = at && memesEl('donationsList').querySelector(`[data-donation="${at.dataset.donation}"]`);
  (row || memesEl('donationsVoiceDo').querySelector('button') || memesEl('donationsAloud')).focus({ preventScroll: true });
}

// Состояние одной строкой: [цвет точки, слова].
function donationsSay() {
  if (donationsMisses > 1) return ['wait', 'Панель не отвечает. Обнови страницу'];
  const { phone, donations } = donationsView;
  if (!phone.isOnline) return ['wait', `Телефон не на связи${donations.length ? `. Список на ${rewardsTime(phone.at)}` : ''}`];
  return donationsSayLogin(donationsView);
}

function donationsDraw() {
  if (!donationsView && donationsMisses < 2) return;
  const held = document.activeElement;
  const [tone, text] = donationsSay();
  memesEl('donationsDot').className = `dot ${tone}`;
  memesEl('donationsStateText').textContent = text;

  const isIn = donationsIsIn();
  const isOnline = donationsOnline();
  const isOn = isIn && donationsNow('enabled');
  memesEl('donationsOn').hidden = !isIn;
  memesEl('donationsSet').hidden = !isOn;
  memesEl('donationsPlace').hidden = !isOn;
  const problem = donationsSaid('set') || donationsSaid('voice');
  memesEl('donationsError').textContent = problem;
  memesEl('donationsError').hidden = !problem;
  if (isIn) {
    setSwitch(memesEl('donationsOn'), isOn);
    setSwitch(memesEl('donationsAloud'), donationsNow('voice'));
    donationsDrawVolume();
    donationsDrawPlace(isOnline);
  }

  const say = isOn && donationsNow('voice') && donationsVoice && donationsVoiceSay(donationsVoice);
  memesSync(memesEl('donationsVoiceNote'), say && say.note ? [{ key: 'note', data: { note: say.note, isBusy: say.isBusy } }] : [], donationsVoiceNote);
  memesSync(memesEl('donationsVoiceDo'), say && say.button ? [{ key: 'do', data: { button: say.button, act: say.act, isLocked: donationsJobs.has('voice-setup') } }] : [], donationsVoiceButton);
  const ask = say && donationsVoiceAsk;
  memesSync(memesEl('donationsVoiceAsk'), ask ? [{ key: 'ask', data: ask }] : [], donationsVoiceConfirm);
  memesEl('donationsVoiceAsk').hidden = !ask;

  const all = donationsView ? donationsView.donations : [];
  const playing = isOnline && all.find((d) => d.state === 'playing');
  memesSync(memesEl('donationsPlaying'), playing ? [{ key: playing.id, data: { d: playing, isBusy: donationsJobs.has(donationsSkipKey(playing)), error: donationsSaid(donationsSkipKey(playing)) } }] : [], donationsCard);
  memesEl('donationsPlaying').hidden = !playing;
  memesSync(memesEl('donationsList'), all.map((d) => ({
    key: d.id, data: { d, canReplay: isOnline && !['playing', 'waiting'].includes(d.state), isBusy: donationsJobs.has(d.id), error: donationsSaid(d.id) },
  })), donationsRow);
  memesEl('donationsEmpty').hidden = all.length > 0;
  memesEl('donationsListCard').hidden = !isIn && !all.length;
  donationsKeepFocus(held);
}

const donationsShowVolume = () => { memesEl('donationsVolumeOut').textContent = `${memesEl('donationsVolume').value}%`; };

function donationsDrawVolume() {
  if (donationsVolumeHeld) return;
  memesEl('donationsVolume').value = donationsNow('volume');
  donationsShowVolume();
}

// --- Опрос ---

const donationsOpen = () => uiState.section === 'donations' && !document.hidden;

async function donationsFetch() {
  donationsPolledAt = Date.now();
  const asked = donationsChanges;
  const view = await memesAsk('/api/donations').catch(() => null);
  if (asked !== donationsChanges) return;
  donationsMisses = view ? 0 : donationsMisses + 1;
  if (view) donationsView = view;
}

async function donationsPoll() {
  if (!donationsOpen() || donationsPolling || Date.now() - donationsPolledAt < DONATIONS_POLL_MS) return;
  donationsPolling = true;
  await donationsFetch();
  donationsPolling = false;
  donationsDraw();
}

// Без строки «Читать вслух» спрашивать незачем: на компьютере без голоса панель в ответ проверяет видеокарту.
async function donationsVoicePoll() {
  if (!donationsOpen() || donationsJobs.has('voice-setup') || !donationsIsIn() || !donationsNow('enabled') || !donationsNow('voice')) return;
  const isBusy = donationsVoice && ['installing', 'starting'].includes(donationsVoice.state);
  if (Date.now() - donationsVoiceAt < (isBusy ? DONATIONS_VOICE_BUSY_MS : DONATIONS_VOICE_MS)) return;
  donationsVoiceAt = Infinity; // ответа ещё ждём
  const seen = await memesAsk('/api/voice/status').catch(() => null);
  donationsVoiceAt = Date.now();
  if (!seen || donationsJobs.has('voice-setup')) return;
  donationsVoice = seen;
  donationsDraw();
}

{
  memesEl('donationsOn').onclick = () => donationsSet('enabled', !donationsNow('enabled'));
  memesEl('donationsAloud').onclick = () => donationsSet('voice', !donationsNow('voice'));
  memesEl('donationsPlaceDo').onclick = donationsPlaceTurn;
  const volume = memesEl('donationsVolume');
  const release = () => { donationsVolumeHeld = false; };
  volume.oninput = () => { donationsVolumeHeld = true; donationsShowVolume(); };
  volume.onchange = () => { release(); donationsSet('volume', Number(volume.value)); };
  volume.onpointerup = release; // вернули, где был, — change не придёт
  volume.onpointercancel = release;
  const look = () => { donationsPolledAt = 0; donationsPoll(); };
  document.addEventListener('sectionchange', look);
  document.addEventListener('visibilitychange', look);
  setInterval(() => { donationsPoll(); donationsVoicePoll(); }, 500);
  look();
}
