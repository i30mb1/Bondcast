// --- Награды канала Twitch: создать, изменить, перенести, вернуть баллы ---------------------
// Вход в Twitch — только у телефона: панель передаёт ему команду и ждёт, что вышло. Телефон не на связи — показываем
// последнее известное, а кнопки, которым нужен Twitch (data-twitch), не нажимаются. Файлы мемов и опрос — в memes.js.
const REWARDS_SITE = 'https://dashboard.twitch.tv/viewer-rewards/channel-points/rewards';
const REWARDS_MAX_TITLE = 45;
const REWARDS_MAX_TEXT = 200;
const REWARDS_MAX_MS = 15000; // длиннее телефон не играет
const REWARDS_COLORS = [['#3B82F6', 'Синий'], ['#E24D8B', 'Розовый'], ['#D28E05', 'Жёлтый'], ['#00A888', 'Зелёный'], ['#8B6CF0', 'Фиолетовый'], ['#E76624', 'Оранжевый']];
const REWARDS_NEW = { title: '', cost: 3000, cooldownSec: 0, prompt: '', color: REWARDS_COLORS[0][0] };
const REWARDS_HIDDEN_KEY = 'rewardsMovedSeen'; // законченные переносы, про которые человек нажал «Понятно»

let rewardsView = null;   // ответ GET /api/rewards
let rewardsMisses = 0;    // сколько раз подряд не ответили; один пропуск — не беда
let rewardsEditing = null; // открытая правка
const rewardsOpened = new Set(); // старые награды, у которых раскрыт мем
const rewardsTitles = new Map(); // новое название для застрявшего переноса, пока его печатают
const rewardsErrors = new Map(); // что не вышло — в той же строке, где нажимали

const rewardsPoints = (n) => `${n} ${memesPlural(n, 'балл', 'балла', 'баллов')}`;
const rewardsPost = (what, body) => memesSendJson(`/api/rewards/${what}`, body);

function rewardsPause(sec) {
  if (!sec) return 'Без ограничения';
  const [n, ...words] = sec % 3600 === 0 ? [sec / 3600, 'час', 'часа', 'часов'] : sec % 60 === 0 ? [sec / 60, 'минуту', 'минуты', 'минут'] : [sec, 'секунду', 'секунды', 'секунд'];
  return `${n} ${memesPlural(n, ...words)}`;
}

// Список наград — с телефона, мемы — из библиотеки. Телефон ещё не рассказал, какие награды наши, — все считаем старыми.
function rewardsSort(told, memes) {
  const memeOf = new Map(memes.map((r) => [r.id, r.meme]));
  const all = (told ? told.map((r) => ({ ...r, meme: memeOf.get(r.id) || null })) : [...memes]).sort((a, b) => a.title.localeCompare(b.title, 'ru'));
  return { own: all.filter((r) => r.managed), old: all.filter((r) => !r.managed && r.meme), rest: all.filter((r) => !r.managed && !r.meme) };
}

// Только то, что поменяли: остальное могли в это время исправить на сайте Twitch.
const rewardsChanged = (before, now) => Object.fromEntries(Object.entries(now).filter(([key, value]) => before[key] !== value));

function rewardsProblem({ title, cost }) {
  if (!title) return 'Напишите название награды';
  if (!Number.isInteger(cost) || cost < 1) return 'Цена — целое число, не меньше 1';
  return '';
}

function rewardsMemeText(meme) {
  if (!meme) return 'мема пока нет';
  const looks = meme.files.map((f) => f.look);
  const picture = looks.includes('video') ? 'видео' : 'картинка';
  if (!looks.some((l) => l !== 'audio')) return 'звук';
  if (looks.includes('audio')) return `звук и ${picture === 'видео' ? picture : 'картинка'}`;
  return meme.hasSound ? `${picture} со звуком` : picture;
}

const rewardsMeta = (r) => [
  rewardsPoints(r.cost), rewardsMemeText(r.meme), r.meme && r.meme.ms ? memesSeconds(r.meme.ms) : '', r.cooldownSec ? `раз в ${rewardsPause(r.cooldownSec).replace(/^1 /, '')}` : '',
  r.enabled || r.managed ? '' : 'выключена', r.paused ? 'на паузе' : '',
  r.meme && r.meme.files.some((f) => f.status === 'queued') ? 'готовлю…' : '', r.meme && r.meme.files.some((f) => f.cut) ? 'обрезан до 15 секунд' : '',
].filter(Boolean).join(' · ');

// Чем кончился заказ: [слова, хорошо ли].
function rewardsOrderState({ state, auto }) {
  return {
    waiting: ['Ждёт очереди'], played: ['Сыграл'], failed: ['Не сыграл'], refunding: ['Возвращаю баллы…'],
    refunded: [auto ? 'Не сыграл, баллы вернулись' : 'Баллы вернулись', true], closed: ['Заказ закрыт'],
  }[state] || [''];
}

// --- Состояние ---

const rewardsPhone = () => (rewardsView ? rewardsView.phone : { state: '' });
const rewardsSilent = () => rewardsMisses > 1 || !rewardsView;
const rewardsReady = () => !rewardsSilent() && rewardsPhone().state === 'online' && rewardsPhone().access === 'ready';

function rewardsTake(view) {
  rewardsMisses = view ? 0 : rewardsMisses + 1;
  if (view) rewardsView = view;
}

// Что сделать, чтобы кнопки заработали; пусто — всё в порядке.
function rewardsTodo() {
  if (rewardsSilent()) return rewardsMisses ? 'Панель не отвечает про награды. Обновите страницу' : '';
  const { state, access } = rewardsPhone();
  if (state === 'never') return 'Откройте Bondcast на телефоне и войдите в Twitch — здесь появятся ваши награды';
  if (state === 'offline') return 'Откройте Bondcast на телефоне — без него награды здесь не поменять';
  if (access === 'login') return 'Twitch просит войти заново: откройте Bondcast на телефоне и войдите в Twitch ещё раз';
  if (access === 'logged_out') return 'Войдите в Twitch: это делается в Bondcast на телефоне';
  return '';
}

function rewardsDrawState() {
  const { state, access, channel } = rewardsPhone();
  const told = Boolean(rewardsView && rewardsView.rewards);
  const lines = [];
  if (rewardsView) {
    lines.push(state === 'online' ? ['ok', 'Телефон на связи'] : ['', state === 'never' ? 'Телефон ещё не подключался' : 'Телефон не на связи']);
    if (state === 'online') lines.push(access === 'ready' ? ['ok', `Twitch подключён${channel ? `: ${channel}` : ''}`] : ['wait', access === 'login' ? 'Нужно войти в Twitch заново' : 'Twitch не подключён']);
    else if (channel) lines.push(['', `Twitch: ${channel}`]);
  }
  // Пока наград нет, сервер просит открыть телефон — это уже сказано в rewardsTodo.
  if (memesView && (memesView.rewards.length || !rewardsTodo())) {
    const { tone, text } = memesView.status;
    lines.push([tone, tone === 'ok' ? 'Все мемы уже на телефоне' : text]);
  }
  if (told) lines.push([rewardsView.used >= rewardsView.max ? 'wait' : 'ok', `${rewardsView.used} из ${rewardsView.max} наград`]);
  memesEl('memesState').replaceChildren(...lines.map(([tone, textContent]) => memesNode('span', { className: 'status-line' }, [
    memesNode('span', { className: tone === 'busy' ? 'spinner' : `dot ${tone}` }), memesNode('span', { textContent }),
  ])));
  const todo = rewardsTodo();
  memesEl('rewardsAsk').textContent = todo;
  memesEl('rewardsAsk').hidden = !todo;
}

// Нажать нельзя: нужен телефон — disabled, команда уже идёт — aria-disabled (фокус остаётся на кнопке).
function rewardsLock() {
  const ready = rewardsReady();
  const panel = document.querySelector('[data-section-panel="memes"]');
  for (const node of panel.querySelectorAll('[data-twitch]')) node.disabled = !ready;
  for (const node of panel.querySelectorAll('[data-job]')) {
    if (memesJobs.has(node.dataset.job)) node.setAttribute('aria-disabled', 'true');
    else node.removeAttribute('aria-disabled');
  }
  if (rewardsEditing) rewardsEditing.refresh();
}

// Команда из строки списка: ошибка остаётся в этой строке.
function rewardsRun(key, work) {
  if (memesJobs.has(key)) return Promise.resolve();
  rewardsErrors.delete(key);
  return memesRun(key, work, (text) => rewardsErrors.set(key, text));
}

// --- Строки наград ---

const rewardsNote = (text, tone = 'is-bad') => text && memesNode('span', { className: `meme-note ${tone}`, role: 'alert', textContent: text });
const rewardsName = (title, meta, error) => memesNode('div', { className: 'meme-name' }, [memesNode('b', { textContent: title }), memesNode('span', { className: 'meme-text', textContent: meta }), rewardsNote(error)]);

function rewardsSwatch(color) {
  const node = memesNode('span', { className: 'meme-swatch', 'aria-hidden': 'true' });
  node.style.background = color || 'var(--elevated)';
  return node;
}

function rewardsPlayButton(row, r, volume) {
  const play = memesButton('Проверить', () => memesPlay(row, memesSources(r.meme.files), r.meme.ms, play, volume()), '', { 'data-act': 'play', 'aria-label': `Проверить: ${r.title}` });
  return play;
}

// Громкость берём из свежего списка: gainDb строку не перерисовывает.
const rewardsVolumeOf = (id) => () => {
  const found = memesView && memesView.rewards.find((r) => r.id === id);
  return found && found.meme ? memesPercent(found.meme.gainDb) / 100 : 1;
};

// Файлы, про которые человеку надо что-то решить.
const rewardsTrouble = (r) => (r.meme ? r.meme.files.filter((f) => f.error || f.check).map((f) => memesFileLine(f, r.id)) : []);

function rewardsOwnRow({ r, error }) {
  const row = memesNode('div', { className: 'meme-row' });
  const toggle = memesButton('', () => rewardsRun(r.id, () => rewardsPost('update', { id: r.id, enabled: !r.enabled })), 'btn-ghost', {
    'data-act': 'toggle', 'data-job': r.id, 'data-twitch': '', 'aria-pressed': String(r.enabled), 'aria-label': `${r.enabled ? 'Включена' : 'Выключена'}: ${r.title}`,
  });
  toggle.append(memesNode('span', { className: `dot ${r.enabled ? 'ok' : ''}` }), r.enabled ? 'Включена' : 'Выключена');
  row.append(
    memesNode('div', { className: 'meme-line' }, [
      rewardsSwatch(r.color),
      rewardsName(r.title, rewardsMeta(r), error),
      memesNode('div', { className: 'meme-actions' }, [
        toggle,
        r.meme ? rewardsPlayButton(row, r, rewardsVolumeOf(r.id))
          : memesButton('Добавить мем', () => memesPickFor({ reward: r.id }), '', { 'data-act': 'add', 'data-job': r.id, 'aria-label': `Добавить мем: ${r.title}` }),
        memesButton('Изменить', () => rewardsEdit(r), '', { 'data-act': 'edit', 'aria-label': `Изменить: ${r.title}` }),
      ]),
    ]),
    ...rewardsTrouble(r),
  );
  return row;
}

function rewardsOldRow({ r, error, isMoving }) {
  const row = memesNode('div', { className: 'meme-row' });
  const volume = memesVolume(row, r.title, r.meme);
  const lacks = r.meme.files.some((f) => f.look === 'audio') ? ['Добавить картинку', MEMES_PICTURES] : ['Добавить звук', MEMES_SOUNDS];
  const more = memesNode('div', { className: 'meme-more', hidden: !rewardsOpened.has(r.id) }, [
    ...r.meme.files.map((f) => memesFileLine(f, r.id)),
    memesNode('div', { className: 'meme-line' }, [
      r.meme.files.length < 2 && memesButton(lacks[0], () => memesPickFor({ reward: r.id }, lacks[1]), '', { 'data-act': 'add', 'data-job': r.id }),
      r.meme.hasSound && memesNode('label', { className: 'meme-volume' }, ['Громкость', volume]),
    ]),
  ]);
  const troubles = rewardsTrouble(r);
  const open = memesButton('Заменить мем', () => {
    if (rewardsOpened.has(r.id)) rewardsOpened.delete(r.id);
    else rewardsOpened.add(r.id);
    show();
  }, '', { 'data-act': 'open', 'aria-label': `Заменить мем: ${r.title}` });
  // В раскрытом мемe те же строки есть целиком.
  const show = () => {
    const isOpen = rewardsOpened.has(r.id);
    more.hidden = !isOpen;
    troubles.forEach((t) => { t.hidden = isOpen; });
    open.setAttribute('aria-expanded', String(isOpen));
  };
  row.append(
    memesNode('div', { className: 'meme-line' }, [
      rewardsSwatch(r.color),
      rewardsName(r.title, rewardsMeta(r), error),
      memesNode('div', { className: 'meme-actions' }, [
        rewardsPlayButton(row, r, () => volume.value / 100),
        open,
        isMoving ? memesNode('span', { className: 'meme-text', textContent: 'Переносится' })
          : memesButton('Перенести', () => rewardsMove([r.id], r.id), 'primary', { 'data-act': 'move', 'data-job': r.id, 'data-twitch': '', 'aria-label': `Перенести: ${r.title}` }),
      ]),
    ]),
    ...troubles,
    more,
  );
  show();
  return row;
}

const rewardsRestRow = ({ r }) => memesNode('div', { className: 'meme-row' }, [memesNode('div', { className: 'meme-line' }, [
  rewardsName(r.title, [rewardsPoints(r.cost), r.enabled ? '' : 'выключена'].filter(Boolean).join(' · ')),
  memesButton('Добавить мем', () => memesPickFor({ reward: r.id }), '', { 'data-act': 'add', 'data-job': r.id, 'aria-label': `Добавить мем: ${r.title}` }),
])]);

// --- Новая награда и правка ---

// Место для одного файла: что лежит сейчас, что выбрали взамен.
function rewardsSlot(label, now, accept, redraw) {
  const slot = { now, picked: null, removed: false };
  const name = memesNode('span', {});
  const pick = memesButton('Выбрать', () => memesPickOne(accept, (file) => { slot.picked = file; slot.removed = false; slot.draw(); }), '', { 'data-job': 'editor' });
  const remove = memesButton('Убрать', () => { slot.removed = !slot.picked; slot.picked = null; slot.draw(); pick.focus(); }, 'btn-ghost', { 'data-job': 'editor', 'aria-label': `Убрать: ${label}` });
  slot.draw = () => {
    const file = slot.picked || (slot.removed ? null : slot.now);
    name.textContent = file ? file.name : 'Не выбран';
    pick.textContent = file ? 'Заменить' : 'Выбрать';
    pick.setAttribute('aria-label', `${pick.textContent}: ${label}`);
    remove.hidden = !file;
    redraw();
  };
  slot.node = memesNode('div', { className: 'meme-more meme-field' }, [
    memesNode('span', { className: 'meme-label', textContent: label }),
    memesNode('div', { className: 'meme-line' }, [memesNode('div', { className: 'meme-name' }, [name]), pick, remove]),
  ]);
  return slot;
}

const rewardsField = (id, label, input) => { input.id = id; return memesNode('div', { className: 'meme-field' }, [memesNode('label', { htmlFor: id, textContent: label }), input]); };

// r — награда для правки, null — новая.
function rewardsEdit(r) {
  const box = memesEl('rewardsEditor');
  if (memesJobs.has('editor')) { box.scrollIntoView({ block: 'start' }); return; }
  if (memesPlaying) memesPlaying.stop();
  memesSay('');
  const files = r && r.meme ? r.meme.files : [];
  const startVolume = r && r.meme ? Math.round(rewardsVolumeOf(r.id)() * 100) : 100;
  const e = { id: r ? r.id : null, before: r ? { title: r.title, cost: r.cost, cooldownSec: r.cooldownSec || 0, prompt: r.prompt || '', color: (r.color || '').toUpperCase() } : REWARDS_NEW };
  rewardsEditing = e;

  const heading = memesNode('h3', { className: 'meme-head', tabIndex: -1 });
  const title = memesNode('input', { type: 'text', maxLength: REWARDS_MAX_TITLE, value: e.before.title, autocomplete: 'off' });
  const cost = memesNode('input', { type: 'number', min: '1', step: '1', value: String(e.before.cost) });
  const pauses = [0, 30, 60, 300];
  if (!pauses.includes(e.before.cooldownSec)) pauses.push(e.before.cooldownSec);
  const pause = memesNode('select', {}, pauses.sort((a, b) => a - b).map((sec) => memesNode('option', { value: String(sec), textContent: rewardsPause(sec) })));
  pause.value = String(e.before.cooldownSec);
  const prompt = memesNode('input', { type: 'text', maxLength: REWARDS_MAX_TEXT, value: e.before.prompt, placeholder: 'Можно не заполнять', autocomplete: 'off' });

  let color = e.before.color;
  const palette = REWARDS_COLORS.some(([hex]) => hex === color) || !color ? REWARDS_COLORS : [[color, 'Как сейчас'], ...REWARDS_COLORS];
  const swatches = palette.map(([hex, name]) => {
    const dot = memesNode('i', {});
    dot.style.background = hex;
    return memesNode('button', { type: 'button', 'aria-label': name, title: name, 'aria-pressed': String(hex === color), onclick: () => {
      color = hex;
      swatches.forEach((node, i) => node.setAttribute('aria-pressed', String(palette[i][0] === color)));
      e.refresh();
    } }, [dot]);
  });

  const redraw = () => { if (memesPlaying && memesPlaying.row === body) memesPlaying.stop(); if (e.refresh) e.refresh(); };
  const sound = rewardsSlot('Звук', files.find((f) => f.look === 'audio') || null, MEMES_SOUNDS, redraw);
  const picture = rewardsSlot('Картинка, гифка или видео', files.find((f) => f.look !== 'audio') || null, MEMES_PICTURES, redraw);
  const slots = [sound, picture];

  const volume = memesNode('input', { type: 'range', min: String(MEMES_MIN_PERCENT), max: '100', step: '5', value: String(startVolume), id: 'rewardsVolume' });
  const percent = memesNode('output', { textContent: `${volume.value}%` });
  volume.oninput = () => { percent.textContent = `${volume.value}%`; if (memesPlaying && memesPlaying.row === body) memesPlaying.setVolume(volume.value / 100); };

  const body = memesNode('div'); // сюда встаёт проба мема
  const play = memesButton('Проверить', () => {
    const [s, p] = slots.map((slot) => slot.picked || (slot.removed ? null : slot.now));
    const url = (f) => f && (f instanceof File ? URL.createObjectURL(f) : `/api/memes/files/${encodeURIComponent(f.id)}/source`);
    memesPlay(body, { sound: url(s), picture: url(p), isVideo: Boolean(p) && (p instanceof File ? p.type.startsWith('video/') : p.look === 'video') }, REWARDS_MAX_MS, play, volume.value / 100);
  });

  const note = memesNode('div', { className: 'meme-ask' });
  const failed = memesNode('div', { className: 'flow-warn', role: 'alert' });
  const progress = memesNode('div', { className: 'status-line', role: 'status' });
  const step = (text) => progress.replaceChildren(...(text ? [memesNode('span', { className: 'spinner' }), memesNode('span', { textContent: text })] : []));
  const save = memesButton('', () => run(store), 'primary', { 'data-job': 'editor' });
  const cancel = memesButton('Отмена', () => { if (!memesJobs.has('editor')) rewardsClose(); }, 'btn-ghost', { 'data-job': 'editor' });
  const ask = memesButton('Удалить награду', () => { sure.hidden = false; ask.hidden = true; keep.focus(); }, 'meme-danger', { 'data-job': 'editor', 'data-twitch': '' });
  const keep = memesButton('Оставить', () => { sure.hidden = true; ask.hidden = false; ask.focus(); }, '', { 'data-job': 'editor' });
  const sure = memesNode('div', { className: 'meme-sure', hidden: true }, [
    memesNode('span', { className: 'meme-name', textContent: `Удалить «${e.before.title}» с Twitch? Баллы за заказы, которые ещё не сыграли, вернутся зрителям.` }),
    memesButton('Да, удалить', () => run(drop), 'meme-danger', { 'data-job': 'editor', 'data-twitch': '' }), keep,
  ]);

  const fields = () => ({ title: title.value.trim(), cost: Number(cost.value), cooldownSec: Number(pause.value), prompt: prompt.value.trim(), color });
  const changes = () => (e.id ? rewardsChanged(e.before, fields()) : fields());

  // Опрос зовёт это каждые пару секунд: меняем только слова и доступность, поля не трогаем.
  e.refresh = () => {
    const isFull = !e.id && Boolean(rewardsView) && rewardsView.used >= rewardsView.max;
    const needsPhone = !rewardsReady() && Object.keys(changes()).length > 0;
    heading.textContent = e.id ? 'Изменить награду' : 'Новая награда';
    save.textContent = e.id ? 'Сохранить' : 'Создать на Twitch';
    save.disabled = isFull || needsPhone;
    ask.hidden = !e.id || !sure.hidden;
    play.hidden = slots.every((s) => !s.picked && (s.removed || !s.now));
    let text = '';
    if (isFull) text = `Twitch разрешает не больше ${rewardsView.max} наград, и все места заняты. Удалите любую ненужную награду, тогда можно будет создать новую.`;
    else if (needsPhone) text = 'Сохранить можно, когда Bondcast открыт на телефоне и вошёл в Twitch. Написанное не пропадёт.';
    note.textContent = text;
    note.hidden = !text;
  };

  async function run(work) {
    failed.textContent = '';
    const problem = work === store ? rewardsProblem(fields()) : '';
    if (problem) { failed.textContent = problem; (fields().title ? cost : title).focus(); return; }
    if (memesPlaying) memesPlaying.stop();
    let done = null;
    await memesRun('editor', async () => { done = await work(); }, (text) => { failed.textContent = text; });
    step('');
    if (done) { memesSay(done); rewardsClose(); }
  }

  async function drop() {
    step('Удаляю с Twitch…');
    await rewardsPost('delete', { id: e.id });
    return `Награда «${e.before.title}» удалена с Twitch.${files.length ? ' Её мем остался в «Без награды».' : ''}`;
  }

  async function store() {
    const isNew = !e.id;
    const sent = fields();
    const changed = changes();
    if (isNew) {
      step('Создаю на Twitch…');
      e.id = (await rewardsPost('create', sent)).id;
    } else if (Object.keys(changed).length) {
      step('Сохраняю на Twitch…');
      await rewardsPost('update', { id: e.id, ...changed });
    }
    e.before = sent;
    try {
      await storeMeme();
    } catch (error) {
      // Правка остаётся открытой, выбранный файл — на месте: «Сохранить» попробует ещё раз.
      throw new Error(`${isNew ? 'Награда уже на Twitch, но мем не загрузился' : 'Мем не сохранился'}: ${error.message}. Нажмите «Сохранить» ещё раз или выберите другой файл`);
    }
    if (isNew) return `Награда «${sent.title}» появилась на Twitch.`;
    return Object.keys(changed).length ? 'Сохранено, зрители уже видят изменения.' : 'Сохранено.';
  }

  async function storeMeme() {
    let isChanged = Number(volume.value) !== startVolume;
    for (const slot of slots) {
      const { picked, now } = slot;
      if (picked) {
        step(`Загружаю «${picked.name}»…`);
        slot.now = { id: await memesPut(picked, picked.name, now ? { replace: now.id } : { reward: e.id }), name: picked.name, look: slot === sound ? 'audio' : picked.type.split('/')[0] };
        slot.picked = null;
        isChanged = true;
      } else if (slot.removed && now) {
        await memesSendJson('/api/memes/assign', { files: [now.id], reward: null });
        slot.now = null;
      }
      slot.removed = false;
    }
    const ids = slots.filter((s) => s.now).map((s) => s.now.id);
    if (ids.length && isChanged) await memesSendJson('/api/memes/gain', { files: ids, gainDb: memesGain(Number(volume.value)) });
  }

  for (const input of [title, cost, pause, prompt]) input.addEventListener('input', () => { failed.textContent = ''; e.refresh(); });
  for (const input of [title, cost, prompt]) input.onkeydown = (ev) => { if (ev.key === 'Enter' && !ev.isComposing) save.click(); };
  slots.forEach((s) => s.draw());
  e.refresh();
  box.replaceChildren(
    heading,
    memesNode('div', { className: 'meme-fields' }, [
      rewardsField('rewardsTitle', 'Название на Twitch', title), rewardsField('rewardsCost', 'Цена, баллов', cost), rewardsField('rewardsPause', 'Не чаще, чем раз в', pause),
    ]),
    rewardsField('rewardsPrompt', 'Описание для зрителей', prompt),
    memesNode('div', { className: 'meme-fields is-wide' }, slots.map((s) => s.node)),
    memesNode('div', { className: 'meme-line' }, [
      memesNode('label', { className: 'meme-volume meme-editor-volume' }, ['Громкость', volume, percent]), play,
      memesNode('div', { className: 'meme-colors', role: 'group', 'aria-label': 'Цвет награды' }, ['Цвет', ...swatches]),
    ]),
    body,
    memesNode('div', { className: 'meme-text' }, ['Иконку награды Twitch разрешает менять только на ', rewardsSiteLink('своём сайте'), '.']),
    sure, note, failed, progress,
    memesNode('div', { className: 'meme-actions' }, [save, cancel, ask]),
  );
  box.hidden = false;
  rewardsShowTab(false);
  rewardsLock();
  box.scrollIntoView({ block: 'start' });
  (r ? heading : title).focus({ preventScroll: true });
}

// Возвращаем человека туда, откуда он открыл правку.
function rewardsClose() {
  const { id } = rewardsEditing;
  if (memesPlaying) memesPlaying.stop();
  rewardsEditing = null;
  memesEl('rewardsEditor').hidden = true;
  memesEl('rewardsEditor').replaceChildren();
  const row = id && memesRows.get(memesEl('rewardsOwnList')).get(id);
  const back = row ? row.node.querySelector('[data-act="edit"]') : memesEl('rewardsNew');
  back.focus({ preventScroll: true });
  back.scrollIntoView({ block: 'center' });
}

const rewardsSiteLink = (text, className = '') => memesNode('a', { href: REWARDS_SITE, target: '_blank', rel: 'noopener', className, textContent: text });

// --- Перенос ---

const rewardsHidden = () => { try { return JSON.parse(localStorage.getItem(REWARDS_HIDDEN_KEY)) || []; } catch (e) { return []; } };
const rewardsMoving = () => (rewardsView ? rewardsView.transfers.filter((t) => t.step !== 'done' || !rewardsHidden().includes(t.id)) : []);

// key — строка, где нажали «Перенести»; у «Перенести все» строки нет.
async function rewardsMove(ids, key) {
  let isStarted = false;
  const start = async () => { await rewardsPost('transfer', { ids }); isStarted = true; };
  await (key ? rewardsRun(key, start) : memesRun('move-all', start));
  if (!isStarted || !rewardsMoving().length) return;
  memesEl('rewardsMoveTitle').scrollIntoView({ block: 'start' });
  memesEl('rewardsMoveTitle').focus({ preventScroll: true });
}

const REWARDS_STEPS = { waiting_delete: 'Ждёт, пока вы удалите старую награду', creating: 'Старая удалена, создаю такую же…', done: 'Готово, теперь это награда Bondcast' };

function rewardsMoveRow({ t, error }) {
  const isStuck = t.step === 'needs_help';
  const title = isStuck && memesNode('input', { type: 'text', maxLength: REWARDS_MAX_TITLE, value: rewardsTitles.get(t.id) || t.title, autocomplete: 'off', 'aria-label': `Новое название для «${t.title}»`, 'data-act': 'title' });
  const retry = isStuck && memesButton('Повторить', () => rewardsRun(t.id, async () => {
    const name = title.value.trim();
    await rewardsPost('transfer/retry', name && name !== t.title ? { id: t.id, title: name } : { id: t.id });
    rewardsTitles.delete(t.id);
  }), 'primary btn-lg', { 'data-act': 'retry', 'data-job': t.id, 'data-twitch': '' });
  if (isStuck) title.oninput = () => rewardsTitles.set(t.id, title.value);
  if (isStuck) title.onkeydown = (e) => { if (e.key === 'Enter' && !e.isComposing) retry.click(); };
  return memesNode('div', { className: 'meme-row' }, [
    memesNode('div', { className: 'meme-line' }, [
      memesNode('div', { className: 'meme-name' }, [
        memesNode('b', { textContent: t.title }),
        !isStuck && memesNode('span', { className: t.step === 'done' ? 'meme-good' : 'meme-text', textContent: REWARDS_STEPS[t.step] || 'Переношу…' }),
        t.why && rewardsNote(t.why, isStuck ? 'is-bad' : 'is-warn'),
        rewardsNote(error),
      ]),
      t.step === 'creating' && memesNode('span', { className: 'spinner' }),
      t.step === 'done' && t.hasImage && memesNode('a', { className: 'btn', href: `/api/rewards/transfer/${encodeURIComponent(t.id)}/image`, download: `${t.title}.png`, textContent: 'Скачать иконку', 'aria-label': `Скачать иконку: ${t.title}`, 'data-act': 'image' }),
      t.left && t.step !== 'done' && memesButton('Не переносить', () => rewardsRun(t.id, () => rewardsPost('transfer/cancel', { id: t.id })), 'btn-ghost', { 'data-act': 'cancel', 'data-job': t.id, 'data-twitch': '', 'aria-label': `Не переносить: ${t.title}` }),
    ]),
    isStuck && memesNode('div', { className: 'meme-line' }, [memesNode('div', { className: 'meme-name' }, [title]), retry]),
  ]);
}

function rewardsDrawMove() {
  const all = rewardsMoving();
  const box = memesEl('rewardsMove');
  box.hidden = !all.length;
  if (!all.length) return;
  const waiting = all.filter((t) => t.step === 'waiting_delete').length;
  const done = all.filter((t) => t.step === 'done');
  const isDone = done.length === all.length;
  const one = all.length === 1;
  const name = one ? `«${all[0].title}»` : `${all.length} ${memesPlural(all.length, 'награда', 'награды', 'наград')}`;
  memesEl('rewardsMoveTitle').textContent = isDone ? `Перенос закончен: ${name}` : one ? `Перенос ${name} в Bondcast` : `Перенос в Bondcast: ${name}`;

  // Шаги и кнопки зависят только от этих чисел: пока они те же, не перерисовываем — фокус может стоять на ссылке.
  memesSync(memesEl('rewardsMoveSteps'), [{ key: 'steps', data: { waiting, isDone, one, total: all.length, hasImage: done.some((t) => t.hasImage) } }], ({ hasImage }) => memesNode('div', { className: 'stack-s' }, isDone ? [
    hasImage && memesNode('div', { className: 'meme-text' }, ['Мемы остались на своих местах. Иконку Twitch разрешает поставить только на ', rewardsSiteLink('своём сайте'), ': скачайте её здесь и загрузите там в настройках награды.']),
  ] : [
    memesNode('ol', { className: 'meme-steps' }, [
      memesNode('li', { textContent: 'Название, цена, описание и цвет сохранены.' }),
      memesNode('li', {}, [memesNode('b', { textContent: one ? 'Удалите старую награду на Twitch.' : 'Удалите старые награды на Twitch.' }), ' Это можете сделать только вы.']),
      memesNode('li', { textContent: one ? 'Bondcast заметит удаление и сразу создаст такую же. Мем останется на ней.' : 'Bondcast заметит удаление и сразу создаст такие же. Мемы останутся на них.' }),
    ]),
    waiting && memesNode('span', { className: 'meme-note is-warn', textContent: one ? 'Если за эту награду кому-то надо вернуть баллы, сделайте это на Twitch до удаления.' : 'Если за эти награды кому-то надо вернуть баллы, сделайте это на Twitch до удаления.' }),
    memesNode('b', { role: 'status', textContent: `Удалено ${all.length - waiting} из ${all.length}` }),
  ]));

  // «Телефон не на связи» уже сказано наверху раздела — не повторяем в каждой строке.
  const why = (t) => (t.step === 'needs_help' || rewardsReady() ? t.why : null);
  memesSync(memesEl('rewardsMoveList'), all.map((t) => ({ key: t.id, data: { t: { ...t, why: why(t) }, error: rewardsErrors.get(t.id) } })), rewardsMoveRow);

  memesSync(memesEl('rewardsMoveActions'), [
    waiting && { key: 'site', data: {} }, done.length && { key: 'seen', data: { isDone } },
  ].filter(Boolean), (data) => ('isDone' in data
    ? memesButton(data.isDone ? 'Понятно' : 'Скрыть готовые', () => {
      // Убираем из памяти те, о которых панель уже забыла.
      localStorage.setItem(REWARDS_HIDDEN_KEY, JSON.stringify(rewardsView.transfers.filter((t) => t.step === 'done').map((t) => t.id)));
      memesDraw();
    }, 'btn-ghost', { 'data-act': 'seen' })
    : rewardsSiteLink('Открыть награды на Twitch', 'btn primary')));
}

// --- Сыгранные мемы ---

function rewardsTime(at) {
  const date = new Date(at);
  const time = date.toLocaleTimeString('ru', { hour: '2-digit', minute: '2-digit' });
  return date.toDateString() === new Date().toDateString() ? time : `${date.toLocaleDateString('ru', { day: 'numeric', month: 'short' })}, ${time}`;
}

function rewardsOrderRow({ o, queue, error }) {
  const [text, isGood] = rewardsOrderState(o);
  return memesNode('div', { className: 'meme-row' }, [memesNode('div', { className: 'meme-line' }, [
    memesNode('span', { className: 'meme-time', textContent: rewardsTime(o.at) }),
    rewardsName(o.title, `${o.user}, ${rewardsPoints(o.cost)}`, error),
    memesNode('span', { className: isGood ? 'meme-good' : 'meme-text', textContent: text }),
    o.canRefund && memesButton('Вернуть баллы', () => rewardsRun(o.id, () => rewardsPost('refund', { orders: [o.id] })), '', { 'data-act': 'refund', 'data-job': o.id, 'data-twitch': '', 'aria-label': `Вернуть баллы: ${o.title}, ${o.user}` }),
    queue && memesNode('a', { className: 'btn btn-ghost', href: queue, target: '_blank', rel: 'noopener', textContent: 'Очередь на Twitch', 'data-act': 'queue' }),
  ])]);
}

function rewardsDrawHistory() {
  const orders = rewardsView ? rewardsView.orders : [];
  const { channel } = rewardsPhone();
  memesSync(memesEl('memesHistoryList'), orders.map((o) => {
    // Заказ не закрыт, а вернуть отсюда нельзя — награда старая: баллы за неё возвращают в очереди на сайте.
    const isOld = !o.canRefund && ['waiting', 'played', 'failed'].includes(o.state);
    return { key: o.id, data: { o, error: rewardsErrors.get(o.id), queue: isOld && channel ? `https://www.twitch.tv/popout/moderator/${encodeURIComponent(channel)}/reward-queue` : null } };
  }), rewardsOrderRow);
  memesEl('memesHistoryEmpty').hidden = orders.length > 0;
}

// --- Всё вместе ---

function rewardsDraw() {
  rewardsDrawState();
  const told = rewardsView && rewardsView.rewards;
  const { own, old, rest } = rewardsSort(told, memesView ? memesView.rewards : []);
  const moving = new Set((rewardsView ? rewardsView.transfers : []).filter((t) => t.step !== 'done').map((t) => t.id));
  const rows = (list, extra = () => ({})) => list.map((r) => ({ key: r.id, data: { r, error: rewardsErrors.get(r.id), ...extra(r) } }));

  memesSync(memesEl('rewardsOwnList'), rows(own), rewardsOwnRow);
  memesEl('rewardsOwn').hidden = !own.length;
  memesSync(memesEl('rewardsOldList'), rows(old, (r) => ({ isMoving: moving.has(r.id) })), rewardsOldRow);
  memesEl('rewardsOld').hidden = !old.length;
  const free = old.filter((r) => !moving.has(r.id));
  memesEl('rewardsMoveAll').hidden = free.length < 2;
  memesEl('rewardsMoveAll').textContent = `Перенести все: ${free.length}`;
  memesEl('rewardsMoveAll').onclick = () => rewardsMove(free.map((r) => r.id));
  memesSync(memesEl('memesRestList'), rows(rest), rewardsRestRow);
  memesEl('memesRestTitle').textContent = `Награды без мема: ${rest.length}`;
  memesEl('memesRest').hidden = !rest.length;

  rewardsDrawMove();
  rewardsDrawHistory();
}

function rewardsShowTab(isHistory) {
  if (memesPlaying && isHistory) memesPlaying.stop();
  memesEl('memesList').hidden = isHistory;
  memesEl('memesHistory').hidden = !isHistory;
  for (const [id, isOn] of [['memesTabList', !isHistory], ['memesTabHistory', isHistory]]) {
    memesEl(id).classList.toggle('active', isOn);
    memesEl(id).setAttribute('aria-pressed', String(isOn));
  }
}

function rewardsStart() {
  memesEl('rewardsNew').onclick = () => rewardsEdit(null);
  memesEl('memesTabList').onclick = () => rewardsShowTab(false);
  memesEl('memesTabHistory').onclick = () => rewardsShowTab(true);
}
