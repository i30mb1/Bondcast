// --- Награды канала Twitch: создать, изменить, перенести, вернуть баллы ---------------------
// Менять награды может телефон с Bondcast или сама панель, если в ней вошли в Twitch. Нет ни того ни другого — показываем
// последнее известное, а кнопки, которым нужен Twitch (data-twitch), не нажимаются. Файлы мемов и опрос — в memes.js.
const REWARDS_MAX_TITLE = 45;
const REWARDS_MAX_TEXT = 200;
const REWARDS_MAX_MS = 15000; // длиннее телефон не играет
const REWARDS_COLORS = [['#3B82F6', 'Синий'], ['#E24D8B', 'Розовый'], ['#D28E05', 'Жёлтый'], ['#00A888', 'Зелёный'], ['#8B6CF0', 'Фиолетовый'], ['#E76624', 'Оранжевый']];
const REWARDS_NEW = { title: '', cost: 3000, cooldownSec: 0, prompt: '', color: REWARDS_COLORS[0][0] };
// Свои награды на той странице — после испытаний, усилений и стандартных: сразу их не видно, а ссылкой туда не попасть.
const REWARDS_BIN = 'На Twitch пролистайте вниз до «Пользовательских наград» и нажмите корзину';
const REWARDS_HIDDEN_KEY = 'rewardsMovedSeen'; // законченные переносы, про которые человек нажал «Понятно»

let rewardsView = null;   // ответ GET /api/rewards
let rewardsMisses = 0;    // сколько раз подряд не ответили; один пропуск — не беда
let rewardsEditing = null; // открытая правка
const rewardsTitles = new Map(); // новое название для застрявшего переноса, пока его печатают
const rewardsErrors = new Map(); // что не вышло — в той же строке, где нажимали

const rewardsPoints = (n) => `${n} ${memesPlural(n, 'балл', 'балла', 'баллов')}`;
const rewardsPost = (what, body) => memesSendJson(`/api/rewards/${what}`, body);

function rewardsPause(sec) {
  if (!sec) return 'Без паузы';
  const [n, ...words] = sec % 3600 === 0 ? [sec / 3600, 'час', 'часа', 'часов'] : sec % 60 === 0 ? [sec / 60, 'минуту', 'минуты', 'минут'] : [sec, 'секунду', 'секунды', 'секунд'];
  return `${n} ${memesPlural(n, ...words)}`;
}

// За эту награду телефон что-то играет: мем или само сообщение зрителя.
const rewardsPlays = (r) => Boolean(r.meme || r.face || r.speak);
// Читать нечего: Twitch не просит зрителя написать текст.
const rewardsNoText = (r) => Boolean(r.speak) && r.input === false;

// Список наград — с Twitch, мемы — из библиотеки. Twitch ещё не рассказал, какие награды наши, — все считаем старыми.
function rewardsSort(told, memes) {
  const known = new Map(memes.map((r) => [r.id, r]));
  const mine = (r) => { const { meme = null, face = null, speak = false } = known.get(r.id) || {}; return { ...r, meme, face, speak }; };
  const all = (told || memes).map(mine).sort((a, b) => a.title.localeCompare(b.title, 'ru'));
  return { on: all.filter(rewardsPlays), off: all.filter((r) => !rewardsPlays(r)) };
}

// Только то, что поменяли: остальное могли в это время исправить на сайте Twitch.
const rewardsChanged = (before, now) => Object.fromEntries(Object.entries(now).filter(([key, value]) => before[key] !== value));

function rewardsProblem({ title, cost }) {
  if (!title) return 'Напишите название награды';
  if (!Number.isInteger(cost) || cost < 1) return 'Цена — целое число, не меньше 1';
  return '';
}

// Что есть у мема: чего нет, видно на плитке, не открывая награду.
function rewardsHas(meme) {
  const picture = meme.files.find((f) => f.look !== 'audio');
  return { picture: picture ? picture.look : null, sound: meme.hasSound };
}

// Пока файл готовится, есть ли в нём звук, ещё не известно.
const rewardsIsQueued = (meme) => meme.files.some((f) => f.status === 'queued');

function rewardsMemeText(meme) {
  if (rewardsIsQueued(meme)) return 'Готовлю…';
  const { picture, sound } = rewardsHas(meme);
  return [picture ? (picture === 'video' ? 'Есть видео' : 'Есть картинка') : 'Картинки нет', sound ? 'есть звук' : 'звука нет'].join(', ');
}

const REWARDS_ALOUD = 'Читает сообщение вслух';
// Эффекты на лицах рисует телефон: файл им не нужен.
const REWARDS_FACES = { vomit: 'Рвота', rainbow: 'Радуга' };

function rewardsHasText(r) {
  if (!r.face) return rewardsMemeText(r.meme);
  return `${REWARDS_FACES[r.face.look]} на лицах, ${r.meme && r.meme.hasSound ? 'есть звук' : 'звука нет'}`;
}

const rewardsPlaysText = (r) => [(r.meme || r.face) && rewardsHasText(r), r.speak && REWARDS_ALOUD].filter(Boolean).join('. ');

function rewardsBadge(meme) {
  const text = rewardsMemeText(meme);
  if (rewardsIsQueued(meme)) return memesNode('span', { className: 'meme-badge', textContent: text });
  const has = rewardsHas(meme);
  const mark = (name, isHere) => memesNode('span', { className: isHere ? '' : 'is-no' }, [memesIcon(name)]);
  return memesNode('span', { className: 'meme-has', title: text }, [mark(has.picture === 'video' ? 'film' : 'image', has.picture), mark('note', has.sound)]);
}

// Чем кончился заказ: [слова, хорошо ли].
function rewardsOrderState({ state, auto }) {
  return {
    waiting: ['Ждёт очереди'], played: ['Сыграл'], failed: ['Не сыграл'], refunding: ['Возвращаю баллы…'],
    refunded: [auto ? 'Не сыграл, баллы вернулись' : 'Баллы вернулись', true], closed: ['Заказ закрыт'],
  }[state] || [''];
}

// --- Состояние ---

const rewardsSilent = () => rewardsMisses > 1 || !rewardsView;
const rewardsReady = () => !rewardsSilent() && rewardsView.isReady;

function rewardsTake(view) {
  rewardsMisses = view ? 0 : rewardsMisses + 1;
  if (view) rewardsView = view;
}

// Просьба под шапкой раздела: [слова, кнопка входа]; null — всё в порядке.
function rewardsTodo() {
  if (rewardsSilent()) return rewardsMisses ? ['Панель не отвечает про награды. Обновите страницу', ''] : null;
  const { panel } = rewardsView;
  if (panel.state === 'code') return [`Код: ${panel.code}. Откройте Twitch, сверьте код и разрешите доступ`, 'code'];
  if (panel.why) return [panel.why, 'login'];
  if (panel.state === 'ready') return null;
  return [rewardsReady() ? 'Войдите в Twitch здесь, и награды можно будет менять без телефона' : 'Войдите в Twitch, и награды можно будет менять прямо здесь', 'login'];
}

const rewardsTwitch = (what, failed) => memesRun('twitch', () => rewardsPost(`twitch/${what}`, {}), failed);

// failed — куда писать ошибку: из окна правки плашку страницы не видно.
function rewardsAskRow({ text, button, uri }, failed) {
  return memesNode('div', { className: 'meme-line' }, [
    memesNode('span', { className: 'meme-name', textContent: text }),
    button === 'login' && memesButton('Войти в Twitch', () => rewardsTwitch('login', failed), 'primary', { 'data-act': 'login', 'data-job': 'twitch' }),
    button === 'code' && memesNode('a', { className: 'btn primary', href: uri, target: '_blank', rel: 'noopener', textContent: 'Открыть Twitch ↗', 'data-act': 'login' }),
    button === 'code' && memesButton('Отмена', () => rewardsTwitch('cancel', failed), 'btn-ghost', { 'data-act': 'cancel', 'data-job': 'twitch' }),
  ]);
}

// Строки состояния: [цвет точки, слова, есть ли «Выйти»].
function rewardsLines() {
  const lines = [];
  if (rewardsView) {
    const { phone, panel } = rewardsView;
    const isHere = panel.state !== 'out' && panel.channel;
    if (isHere) lines.push(['ok', `Twitch подключён, канал ${panel.channel}`, true]);
    if (isHere && phone.channel && phone.channel !== panel.channel) lines.push(['wait', `На телефоне другой канал: ${phone.channel}. Мемы играют только на нём`]);
    else if (phone.state !== 'online') lines.push(['', phone.state === 'never' ? 'Телефон ещё не подключался' : 'Телефон не на связи']);
    else if (phone.access !== 'ready') lines.push(['wait', 'На телефоне нужно войти в Twitch, иначе мемы не сыграют']);
    else lines.push(['ok', `Телефон на связи${isHere ? '' : `, канал ${phone.channel}`}`]);
  }
  // Что делать без наград и без мемов, сказано ниже: у «Новой награды» и у группы «Без мема».
  if (rewardsView && rewardsView.rewards && !rewardsView.rewards.length) lines.push(['wait', 'Наград пока нет — нажмите «Новая награда»']);
  else if (memesView && memesView.rewards.some(rewardsPlays)) {
    const { tone, text } = memesView.status;
    const isLater = tone === 'wait' && rewardsView && rewardsView.phone.air;
    lines.push([tone, tone === 'ok' ? 'Все мемы уже на телефоне' : isLater ? 'Телефон в эфире: новые мемы заберёт после него, а чтение вслух меняется сразу' : text]);
  }
  return lines;
}

function rewardsDrawState() {
  memesSync(memesEl('memesState'), rewardsLines().map((data, i) => ({ key: i, data })), ([tone, textContent, canLeave]) => memesNode('span', { className: 'status-line' }, [
    memesNode('span', { className: tone === 'busy' ? 'spinner' : `dot ${tone}` }), memesNode('span', { textContent }),
    canLeave && memesButton('Выйти', () => rewardsTwitch('logout'), 'meme-leave', { 'data-act': 'leave', 'data-job': 'twitch', 'aria-label': 'Выйти из Twitch в панели' }),
  ]));
  const todo = rewardsTodo();
  const box = memesEl('rewardsAsk');
  memesSync(box, todo ? [{ key: 'ask', data: { text: todo[0], button: todo[1], uri: rewardsView && rewardsView.panel.uri } }] : [], rewardsAskRow);
  box.hidden = !todo;
}

// Нажать нельзя: нет входа в Twitch — disabled, команда уже идёт — aria-disabled (фокус остаётся на кнопке).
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

// Громкость берём из свежего списка: gainDb строку не перерисовывает.
const rewardsVolumeOf = (id) => () => {
  const found = memesView && memesView.rewards.find((r) => r.id === id);
  return found && found.meme ? memesPercent(found.meme.gainDb) / 100 : 1;
};

// Что зрители увидят в кадре. Смотреть не на что или браузер такое не показывает — иконка награды, нет и её — первая буква.
function rewardsFace(r) {
  const face = memesNode('span', { className: 'meme-face' });
  face.style.setProperty('--tile', r.color || '#3d3d3d');
  const letter = () => memesNode('span', { className: 'meme-letter', textContent: [...r.title.trim()][0] || '?' });
  const icon = () => (r.image ? memesNode('img', { className: 'meme-icon', src: r.image, alt: '', loading: 'lazy', onerror: (e) => e.target.replaceWith(letter()) }) : letter());
  const picture = !r.face && r.meme && r.meme.files.find((f) => f.look !== 'audio');
  if (!picture) { face.append(icon()); return face; }
  const src = `/api/memes/files/${encodeURIComponent(picture.id)}/source`;
  const onerror = (e) => e.target.replaceWith(icon());
  face.append(picture.look === 'video'
    ? memesNode('video', { src: `${src}#t=0.5`, muted: true, playsInline: true, preload: 'metadata', tabIndex: -1, onerror })
    : memesNode('img', { src, alt: '', loading: 'lazy', onerror }));
  return face;
}

// Плитка. Нажали на саму плитку: играет — всё про награду, без мема — сразу выбор файла. Файл можно и бросить сверху.
function rewardsTile({ r, error, isMoving }) {
  const face = rewardsFace(r);
  const troubles = r.meme ? r.meme.files.filter((f) => f.error || f.check) : [];
  const open = memesNode('button', {
    type: 'button', className: 'meme-open', 'data-act': 'open', 'data-job': r.id, 'aria-label': rewardsPlays(r) ? `Изменить: ${r.title}. ${rewardsPlaysText(r)}` : `Добавить мем: ${r.title}`, onclick: () => {
      if (!rewardsPlays(r)) memesPickFor(r);
      else if (!memesJobs.has(r.id)) rewardsEdit(r); // меняется файл: окно запомнило бы прежний
    },
  }, [face, memesNode('b', { textContent: r.title }), memesNode('span', { className: 'meme-note', textContent: [rewardsPoints(r.cost), r.enabled ? '' : 'выключена', r.paused ? 'на паузе' : '', isMoving ? 'переносится' : ''].filter(Boolean).join(' · ') })]);
  if (r.face) face.append(memesNode('span', { className: 'meme-badge', title: rewardsHasText(r), textContent: REWARDS_FACES[r.face.look] }));
  else if (r.meme) face.append(rewardsBadge(r.meme));
  if (r.speak) face.append(memesNode('span', { className: 'meme-has is-top', title: REWARDS_ALOUD }, [memesIcon('voice')]));
  if (!rewardsPlays(r)) face.append(memesNode('span', { className: 'meme-plus' }, [memesIcon('plus')]));
  const corner = r.meme && !r.face
    ? memesIconButton('play', () => memesPlay(face, memesSources(r.meme.files), r.meme.ms, corner, rewardsVolumeOf(r.id)()), 'meme-corner', { 'data-act': 'play', 'aria-label': `Проверить: ${r.title}`, title: 'Проверить' })
    : !rewardsPlays(r) && memesIconButton('pen', () => rewardsEdit(r), 'meme-corner is-top', { 'data-act': 'edit', 'aria-label': `Изменить: ${r.title}`, title: 'Изменить' });
  return memesNode('div', { className: `meme-tile${r.enabled ? '' : ' is-off'}`, 'data-reward': r.id }, [
    open, corner,
    ...troubles.map((f) => memesNode('span', { className: `meme-note ${f.error ? 'is-bad' : 'is-warn'}`, textContent: f.error || `Файл «${f.name}» — точно сюда?` })),
    troubles.some((f) => f.check && !f.error) && memesButton('Да, сюда', () => memesPost('assign', { files: troubles.filter((f) => f.check).map((f) => f.id), reward: r.id }), '', { 'data-act': 'right', 'data-job': troubles.find((f) => f.check).id }),
    rewardsNoText(r) && memesNode('span', { className: 'meme-note is-warn', textContent: 'Читать нечего: зрителя не просят написать текст' }),
    rewardsNoText(r) && (r.managed
      ? memesButton('Просить', () => rewardsRun(r.id, () => rewardsPost('update', { id: r.id, input: true })), '', { 'data-act': 'text', 'data-job': r.id, 'data-twitch': '' })
      : memesNode('span', { className: 'meme-note' }, [rewardsSiteLink('Включить на\u00a0Twitch\u00a0↗')])),
    rewardsNote(error),
  ]);
}

// --- Новая награда и правка ---

const rewardsUrl = (file) => (file instanceof File ? URL.createObjectURL(file) : `/api/memes/files/${encodeURIComponent(file.id)}/source`);
const rewardsIsVideo = (file) => (file instanceof File ? file.type.startsWith('video/') : file.look === 'video');

// Маленькая картинка файла. Браузер её не показывает — значок.
function rewardsThumb(file) {
  const onerror = (e) => e.target.replaceWith(memesIcon('image'));
  return rewardsIsVideo(file)
    ? memesNode('video', { src: `${rewardsUrl(file)}#t=0.5`, muted: true, playsInline: true, preload: 'metadata', tabIndex: -1, onerror })
    : memesNode('img', { src: rewardsUrl(file), alt: '', onerror });
}

// Место для одного файла: что лежит сейчас, что выбрали взамен. Нажали на само место — выбор файла, крестик — убрать.
function rewardsSlot(label, now, accept, redraw) {
  const isSound = accept === MEMES_SOUNDS;
  const slot = { now, picked: null, removed: false, empty: 'Выбрать файл' };
  const face = memesNode('span', { className: 'meme-thumb' });
  const name = memesNode('b', {});
  const cut = memesNode('span', { className: 'meme-note is-warn', textContent: 'Обрезан до 15 секунд' });
  const pick = memesNode('button', { type: 'button', className: 'meme-pick', 'data-job': 'editor', onclick: () => memesPickOne(accept, (file) => slot.take(file)) }, [
    face, memesNode('span', { className: 'meme-name' }, [memesNode('span', { className: 'meme-note', textContent: label }), name, cut]),
  ]);
  const remove = memesIconButton('x', () => { slot.removed = !slot.picked; slot.picked = null; slot.draw(); pick.focus(); }, 'meme-x', { 'data-job': 'editor', 'aria-label': `Убрать: ${label}`, title: 'Убрать' });
  slot.take = (file) => { slot.picked = file; slot.removed = false; slot.draw(); };
  slot.file = () => slot.picked || (slot.removed ? null : slot.now);
  slot.show = () => { const file = slot.file(); name.textContent = file ? file.name : slot.empty; cut.hidden = !(file && file.cut); };
  slot.draw = () => {
    const file = slot.file();
    slot.show();
    face.replaceChildren(file && !isSound ? rewardsThumb(file) : memesIcon(file ? 'note' : 'plus'));
    pick.title = file ? 'Заменить' : '';
    slot.node.classList.toggle('is-empty', !file);
    remove.hidden = !file;
    redraw(slot);
  };
  slot.node = memesNode('div', { className: 'meme-slot' }, [pick, remove]);
  return slot;
}

const rewardsField = (id, label, input) => { input.id = id; return memesNode('div', { className: 'meme-field' }, [memesNode('label', { htmlFor: id, textContent: label }), input]); };

// r — награда для правки, null — новая.
function rewardsEdit(r) {
  const box = memesEl('rewardsEditor');
  if (rewardsEditing) return;
  const isOurs = !r || Boolean(r.managed);
  if (memesPlaying) memesPlaying.stop();
  memesSay('');
  if (!r && rewardsView && rewardsView.used >= rewardsView.max) {
    rewardsEditing = { id: null, refresh() {}, drop() {} };
    box.replaceChildren(
      memesNode('h3', { className: 'meme-head', textContent: `Все ${rewardsView.max} мест заняты` }),
      memesNode('div', { className: 'meme-text', textContent: `Больше Twitch не разрешает. ${REWARDS_BIN} справа от ненужной, и можно будет создать новую.` }),
      memesNode('div', { className: 'meme-actions' }, [rewardsSiteLink('Удалить на Twitch ↗', 'btn primary'), memesButton('Закрыть', () => rewardsClose(), 'btn-ghost')]),
    );
    box.showModal();
    return;
  }
  const files = r && r.meme ? r.meme.files : [];
  const startVolume = r && r.meme ? Math.round(rewardsVolumeOf(r.id)() * 100) : 100;
  const e = { id: r ? r.id : null, before: r ? { title: r.title, cost: r.cost, cooldownSec: r.cooldownSec || 0, prompt: r.prompt || '', color: (r.color || '').toUpperCase(), enabled: r.enabled, input: Boolean(r.input) } : REWARDS_NEW };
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

  const redraw = (slot) => { if (slot === picture) spotFaces.forEach((node) => node.replaceChildren(...(picture.file() ? [rewardsThumb(picture.file())] : []))); if (memesPlaying && memesPlaying.row === body) memesPlaying.stop(); if (e.refresh) e.refresh(); };
  const sound = rewardsSlot('Звук', files.find((f) => f.look === 'audio') || null, MEMES_SOUNDS, redraw);
  const picture = rewardsSlot('Картинка, гифка или видео', files.find((f) => f.look !== 'audio') || null, MEMES_PICTURES, redraw);
  const slots = [sound, picture];

  // Выключенную награду зрители на Twitch не видят.
  const shown = memesNode('button', { type: 'button', className: 'switch sm', role: 'switch', 'aria-checked': String(!r || r.enabled), 'aria-label': 'Награда включена', onclick: () => {
    shown.setAttribute('aria-checked', String(shown.getAttribute('aria-checked') !== 'true'));
    e.refresh();
  } });

  const volume = memesNode('input', { type: 'range', min: String(MEMES_MIN_PERCENT), max: '100', step: '5', value: String(startVolume), id: 'rewardsVolume' });
  const percent = memesNode('output', { textContent: `${volume.value}%` });
  volume.oninput = () => { percent.textContent = `${volume.value}%`; if (memesPlaying && memesPlaying.row === body) memesPlaying.setVolume(volume.value / 100); };

  const body = memesNode('div'); // сюда встаёт проба мема
  const play = memesButton('Проверить', () => {
    const [s, p] = slots.map((slot) => (chosen.look && slot === picture ? null : slot.file()));
    memesPlay(body, { sound: s && rewardsUrl(s), picture: p && rewardsUrl(p), isVideo: Boolean(p) && rewardsIsVideo(p) }, REWARDS_MAX_MS, play, volume.value / 100);
  });

  const loud = memesNode('div', { className: 'meme-line' }, [memesNode('label', { className: 'meme-volume meme-editor-volume' }, ['Громкость', volume, percent]), play]);

  // Общее место мемов выбирают на телефоне, здесь — только исключение из него.
  const spotFaces = [memesNode('i'), memesNode('i')];
  let startFull = Boolean(((memesView && r && memesView.rewards.find((x) => x.id === r.id)) || {}).full);
  let onWhole = startFull;
  const spots = [[false, 'Как все мемы'], [true, 'Во весь кадр']].map(([full, name]) => memesNode('button', { type: 'button', className: 'meme-spot', 'aria-pressed': String(full === onWhole), onclick: () => {
    onWhole = full;
    spots.forEach((node, i) => node.setAttribute('aria-pressed', String(Boolean(i) === onWhole)));
  } }, [memesNode('span', { className: full ? 'is-full' : '' }, [spotFaces[Number(full)]]), name]));
  const where = memesNode('div', { className: 'meme-field', role: 'group', 'aria-label': 'Где показывать' }, [
    memesNode('span', { className: 'meme-label', textContent: 'Где показывать' }),
    memesNode('div', { className: 'meme-line' }, spots),
    memesNode('span', { className: 'meme-note', textContent: 'Место для всех мемов — на телефоне: «На кадре» → «Место на кадре».' }),
  ]);

  let startSpeak = Boolean(r && r.speak);
  const flip = (label, isOn) => {
    const node = memesNode('button', { type: 'button', className: 'switch sm', role: 'switch', 'aria-checked': String(isOn), 'aria-label': label, onclick: () => {
      node.setAttribute('aria-checked', String(node.getAttribute('aria-checked') !== 'true'));
      e.refresh();
    } });
    return node;
  };
  const isOn = (node) => node.getAttribute('aria-checked') === 'true';
  const speak = flip('Читать сообщение вслух', startSpeak);
  const isAloud = () => isOn(speak);
  // Чтению текст нужен всегда, поэтому строка видна только без него. Просили ради чтения — вместе с ним и перестанем.
  const asks = flip('Просить у зрителя текст', Boolean(e.before.input) && !startSpeak);
  const asking = memesNode('label', { className: 'switch-row' }, ['Просить у зрителя текст', asks]);
  // Чужой награде запрос текста отсюда не включить.
  const noText = memesNode('div', { className: 'meme-text' }, ['Включите у этой награды запрос текста у зрителя ', rewardsSiteLink('на Twitch\u00a0↗'), '.']);
  const aloud = memesNode('div', { className: 'stack-s' }, [memesNode('label', { className: 'switch-row' }, ['Читать сообщение вслух', speak]), asking, noText]);
  // Что увидят зрители: свой файл или эффект на лицах.
  let startFace = JSON.stringify(((memesView && r && memesView.rewards.find((x) => x.id === r.id)) || {}).face || null);
  const chosen = { look: null, everyone: true, ...JSON.parse(startFace) };
  const faceNow = () => (chosen.look ? { look: chosen.look, everyone: chosen.everyone } : null);
  const choice = (label, key, all) => {
    const buttons = all.map(([value, name]) => memesNode('button', { type: 'button', textContent: name, onclick: () => { chosen[key] = value; if (memesPlaying) memesPlaying.stop(); e.refresh(); } }));
    const show = () => buttons.forEach((node, i) => { const isIt = all[i][0] === chosen[key]; node.classList.toggle('active', isIt); node.setAttribute('aria-pressed', String(isIt)); });
    return { show, node: memesNode('div', { className: 'meme-field', role: 'group', 'aria-label': label }, [memesNode('span', { className: 'meme-label', textContent: label }), memesNode('div', { className: 'seg' }, buttons)]) };
  };
  const looks = choice('Что увидят зрители', 'look', [[null, 'Свой файл'], ...Object.entries(REWARDS_FACES)]);
  const whose = choice('У кого', 'everyone', [[true, 'У всех в кадре'], [false, 'У одного']]);

  const note = memesNode('div', { className: 'meme-ask' });
  const failed = memesNode('div', { className: 'flow-warn', role: 'alert' });
  const progress = memesNode('div', { className: 'status-line', role: 'status' });
  const step = (text) => progress.replaceChildren(...(text ? [memesNode('span', { className: 'spinner' }), memesNode('span', { textContent: text })] : []));
  const save = memesButton('', () => run(store), 'primary', { 'data-job': 'editor' });
  const cancel = memesButton('Отмена', () => rewardsCancel(), 'btn-ghost', { 'data-job': 'editor' });
  const ask = memesButton('Удалить награду', () => { sure.hidden = false; ask.hidden = true; keep.focus(); }, 'meme-danger', { 'data-job': 'editor', 'data-twitch': '' });
  const keep = memesButton('Оставить', () => { sure.hidden = true; ask.hidden = false; ask.focus(); }, '', { 'data-job': 'editor' });
  const sure = memesNode('div', { className: 'meme-sure', hidden: true }, [
    memesNode('span', { className: 'meme-name', textContent: `Удалить «${e.before.title}» с Twitch? Баллы за заказы, которые ещё не сыграли, вернутся зрителям.` }),
    memesButton('Да, удалить', () => run(drop), 'meme-danger', { 'data-job': 'editor', 'data-twitch': '' }), keep,
  ]);

  const wantsText = () => isAloud() || isOn(asks);
  const fields = () => ({ title: title.value.trim(), cost: Number(cost.value), cooldownSec: Number(pause.value), prompt: prompt.value.trim(), color, ...(e.id || wantsText() ? { input: wantsText() } : {}), ...(e.id ? { enabled: shown.getAttribute('aria-checked') === 'true' } : {}) });
  // У старой награды здесь меняется только мем: остальное Twitch разрешает менять на своём сайте.
  const changes = () => (!isOurs ? {} : e.id ? rewardsChanged(e.before, fields()) : fields());

  // Опрос зовёт это каждые пару секунд: меняем только слова и доступность, поля не трогаем.
  e.refresh = () => {
    const isFull = !e.id && Boolean(rewardsView) && rewardsView.used >= rewardsView.max;
    const needsTwitch = !rewardsReady() && Object.keys(changes()).length > 0;
    heading.textContent = isOurs ? (e.id ? 'Изменить награду' : 'Новая награда') : r.title;
    save.textContent = e.id ? 'Сохранить' : 'Создать на Twitch';
    save.disabled = isFull || needsTwitch;
    ask.hidden = !isOurs || !e.id || !sure.hidden;
    const isFace = Boolean(chosen.look);
    looks.show();
    whose.show();
    whose.node.hidden = !isFace;
    picture.node.hidden = isFace;
    // эффект рисует телефон — здесь его не сыграть, а звук послушать можно
    loud.hidden = isFace ? !sound.file() : slots.every((slot) => !slot.file());
    const shot = isFace ? null : picture.file();
    where.hidden = !shot;
    asking.hidden = !isOurs || isAloud() || !e.before.input;
    // Из свежего списка: запрос текста могли включить на Twitch, пока окно открыто.
    noText.hidden = isOurs || !rewardsNoText({ ...((rewardsView && rewardsView.rewards) || []).find((x) => x.id === r.id), speak: isAloud() });
    const isVideo = Boolean(shot) && (shot instanceof File ? shot.type.startsWith('video/') : shot.look === 'video' && r.meme.hasSound);
    sound.empty = isVideo ? 'Из видео' : isFace ? 'Можно без звука' : 'Выбрать файл';
    sound.show();
    // Кнопка входа под окном не нажимается, поэтому та же просьба — и в нём.
    const [say, button] = isFull ? [`Все ${rewardsView.max} мест для наград уже заняты. Удалите ненужную награду на Twitch.`, ''] : (needsTwitch && rewardsTodo()) || ['', ''];
    const text = button === 'login' && !rewardsView.panel.why ? 'Чтобы сохранить, войдите в Twitch. Написанное не пропадёт' : say;
    memesSync(note, text ? [{ key: 'ask', data: { text, button, uri: rewardsView && rewardsView.panel.uri } }] : [], (data) => rewardsAskRow(data, (problem) => { failed.textContent = problem; }));
    note.hidden = !text;
  };

  // after — что сделать, когда всё сохранилось и окно закрылось.
  async function run(work, after) {
    if (memesJobs.has('editor')) return;
    failed.textContent = '';
    const problem = work === store && isOurs ? rewardsProblem(fields()) : '';
    if (problem) { failed.textContent = problem; (fields().title ? cost : title).focus(); return; }
    if (memesPlaying) memesPlaying.stop();
    let done = null;
    await memesRun('editor', async () => { done = await work(); }, (text) => { failed.textContent = text; });
    step('');
    if (!done) return;
    memesSay(after ? '' : done);
    rewardsClose();
    if (after) after();
  }

  async function drop() {
    step('Удаляю с Twitch…');
    await rewardsPost('delete', { id: e.id });
    return `Награда «${e.before.title}» удалена с Twitch.${files.length ? ' Её мем остался в «Файлах без награды».' : ''}`;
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
    e.before = { ...e.before, ...sent };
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
    // Раньше файлов: чтению они не нужны, а не загрузиться могут.
    if (isAloud() !== startSpeak) {
      await memesSendJson('/api/memes/speak', { reward: e.id, speak: isAloud() });
      startSpeak = isAloud();
    }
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
    const face = JSON.stringify(faceNow());
    if (face !== startFace) {
      await memesSendJson('/api/memes/face', { reward: e.id, look: null, ...faceNow() });
      startFace = face;
    }
    if (onWhole !== startFull) {
      await memesSendJson('/api/memes/full', { reward: e.id, full: onWhole });
      startFull = onWhole;
    }
  }

  for (const input of [title, cost, pause, prompt]) input.addEventListener('input', () => { failed.textContent = ''; e.refresh(); });
  for (const input of [title, cost, prompt]) input.onkeydown = (ev) => { if (ev.key === 'Enter' && !ev.isComposing) save.click(); };
  // Файл бросили на открытое окно: звук — к звуку, остальное — к картинке.
  e.drop = (list) => {
    if (memesJobs.has('editor')) return;
    failed.textContent = list.length ? '' : 'Сюда можно один звук и одну картинку или видео';
    for (const file of list) (memesIsSound(file.name) ? sound : picture).take(file);
  };
  slots.forEach((s) => s.draw());
  e.refresh();
  const meme = [
    looks.node, whose.node,
    memesNode('div', { className: 'meme-fields is-wide' }, slots.map((s) => s.node)),
    loud, body, where, aloud,
  ];
  const move = !isOurs && !rewardsMovingIds().has(r.id) && memesNode('div', { className: 'meme-more' }, [
    memesNode('div', { className: 'meme-line' }, [
      memesNode('div', { className: 'meme-name meme-text' }, ['Название, цена и возврат баллов — ', rewardsSiteLink('на Twitch ↗'), '. Перенесите награду, и всё это будет здесь.']),
      memesButton('Перенести сюда', () => run(store, () => rewardsMove([r.id], r.id)), '', { 'data-job': 'editor', 'data-twitch': '' }),
    ]),
  ]);
  box.replaceChildren(...[
    memesNode('div', { className: 'meme-top' }, [heading, memesIconButton('x', () => rewardsCancel(), 'meme-x', { 'data-job': 'editor', 'aria-label': 'Закрыть', title: 'Закрыть' })]),
    isOurs && memesNode('div', { className: 'meme-fields' }, [rewardsField('rewardsTitle', 'Название на Twitch', title), rewardsField('rewardsCost', 'Цена, баллов', cost)]),
    ...meme,
    isOurs && e.id && memesNode('label', { className: 'switch-row' }, ['Зрители могут купить эту награду', shown]),
    isOurs && memesNode('details', { className: 'nested' }, [
      memesNode('summary', { textContent: 'Описание, пауза и цвет' }),
      memesNode('div', { className: 'stack' }, [
        memesNode('div', { className: 'meme-fields' }, [rewardsField('rewardsPrompt', 'Описание для зрителей', prompt), rewardsField('rewardsPause', 'Пауза между покупками', pause)]),
        memesNode('div', { className: 'meme-colors', role: 'group', 'aria-label': 'Цвет награды' }, ['Цвет', ...swatches]),
        memesNode('div', { className: 'meme-text' }, ['Иконку Twitch разрешает менять только на ', rewardsSiteLink('своём сайте'), '.']),
      ]),
    ]),
    move, sure, note, failed, progress,
    memesNode('div', { className: 'meme-actions' }, [save, cancel, ask]),
  ].filter(Boolean));
  box.showModal();
  rewardsLock();
  (r ? heading : title).focus({ preventScroll: true });
}

function rewardsCancel() {
  if (rewardsEditing && !memesJobs.has('editor')) rewardsClose();
}

// Возвращаем человека туда, откуда он открыл правку: плитку за это время могли перерисовать.
function rewardsClose() {
  const { id } = rewardsEditing;
  if (memesPlaying) memesPlaying.stop();
  rewardsEditing = null;
  memesEl('rewardsEditor').close();
  memesEl('rewardsEditor').replaceChildren();
  if (!id || !rewardsFocus(id)) memesEl('rewardsNew').focus();
}

function rewardsFocus(id) {
  const tile = document.querySelector(`.meme-tile[data-reward="${CSS.escape(id)}"] .meme-open`);
  if (tile) tile.focus({ preventScroll: true });
  return Boolean(tile);
}

// Сразу на страницу наград этого канала: в браузере может быть открыт и другой.
function rewardsSiteLink(text, className = '') {
  const channel = rewardsView && rewardsView.channel;
  const href = `https://dashboard.twitch.tv/${channel ? `u/${encodeURIComponent(channel)}/` : ''}viewer-rewards/channel-points/rewards`;
  return memesNode('a', { href, target: '_blank', rel: 'noopener', className, textContent: text });
}

// --- Перенос ---

const rewardsHidden = () => { try { return JSON.parse(localStorage.getItem(REWARDS_HIDDEN_KEY)) || []; } catch (e) { return []; } };
const rewardsMovingIds = () => new Set((rewardsView ? rewardsView.transfers : []).filter((t) => t.step !== 'done').map((t) => t.id));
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

const REWARDS_STEPS = { creating: 'Старая удалена, создаю такую же…', done: 'Готово, теперь это награда Bondcast' };

const rewardsMoveCancel = (t) => memesButton('Не переносить', () => rewardsRun(t.id, () => rewardsPost('transfer/cancel', { id: t.id })), 'btn-ghost', { 'data-act': 'cancel', 'data-job': t.id, 'data-twitch': '', 'aria-label': `Не переносить: ${t.title}` });

// one — переносится одна награда: её название уже в заголовке, а «Не переносить» — рядом с «Удалить на Twitch».
function rewardsMoveRow({ t, one, error }) {
  const isStuck = t.step === 'needs_help';
  const title = isStuck && memesNode('input', { type: 'text', maxLength: REWARDS_MAX_TITLE, value: rewardsTitles.get(t.id) || t.title, autocomplete: 'off', 'aria-label': `Новое название для «${t.title}»`, 'data-act': 'title' });
  const retry = isStuck && memesButton('Повторить', () => rewardsRun(t.id, async () => {
    const name = title.value.trim();
    await rewardsPost('transfer/retry', name && name !== t.title ? { id: t.id, title: name } : { id: t.id });
    rewardsTitles.delete(t.id);
  }), 'primary btn-lg', { 'data-act': 'retry', 'data-job': t.id, 'data-twitch': '' });
  if (isStuck) title.oninput = () => rewardsTitles.set(t.id, title.value);
  if (isStuck) title.onkeydown = (e) => { if (e.key === 'Enter' && !e.isComposing) retry.click(); };
  return memesNode('div', { className: `meme-row${isStuck ? ' is-wide' : ''}` }, [
    memesNode('div', { className: 'meme-line' }, [
      memesNode('div', { className: 'meme-name' }, [
        !one && memesNode('b', { textContent: t.title }),
        !isStuck && t.step !== 'waiting_delete' && memesNode('span', { className: t.step === 'done' ? 'meme-good' : 'meme-text', textContent: REWARDS_STEPS[t.step] || 'Переношу…' }),
        t.why && rewardsNote(t.why, isStuck ? 'is-bad' : 'is-warn'),
        rewardsNote(error),
      ]),
      t.step === 'creating' && memesNode('span', { className: 'spinner' }),
      t.step === 'done' && t.hasImage && memesNode('a', { className: 'btn', href: `/api/rewards/transfer/${encodeURIComponent(t.id)}/image`, download: `${t.title}.png`, textContent: 'Скачать иконку', 'aria-label': `Скачать иконку: ${t.title}`, 'data-act': 'image' }),
      t.left && t.step !== 'done' && !(one && t.step === 'waiting_delete') && rewardsMoveCancel(t),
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

  const cancel = one && waiting && all[0].left ? { id: all[0].id, title: all[0].title } : null;
  // Зависит только от этих чисел: пока они те же, не перерисовываем — фокус может стоять на ссылке.
  memesSync(memesEl('rewardsMoveSteps'), [{ key: 'steps', data: { waiting, isDone, one, channel: rewardsView.channel, hasImage: done.some((t) => t.hasImage), cancel } }], ({ hasImage }) => memesNode('div', { className: 'stack-s' }, isDone ? [
    hasImage && memesNode('div', { className: 'meme-text' }, ['Осталась иконка: скачайте её здесь и поставьте ', rewardsSiteLink('на сайте Twitch', ''), '. Сами мы её поставить не можем.']),
  ] : waiting ? [
    memesNode('div', { className: 'meme-text', textContent: `${REWARDS_BIN} ${one ? 'справа от неё. Здесь сразу появится такая же с тем же мемом.' : 'справа от каждой. Здесь сразу появятся такие же с теми же мемами.'}` }),
    memesNode('div', { className: 'meme-actions' }, [rewardsSiteLink(one ? 'Удалить на Twitch ↗' : `Удалить на Twitch, осталось ${waiting} ↗`, 'btn primary btn-lg'), cancel && rewardsMoveCancel(cancel)]),
    memesNode('span', { className: 'meme-note', textContent: 'Если за неё надо вернуть кому-то баллы, верните до удаления.'.replace('неё', one ? 'неё' : 'них') }),
  ] : []));

  // «Телефон не на связи» уже сказано наверху раздела — не повторяем в каждой строке.
  const why = (t) => (t.step === 'needs_help' || rewardsReady() ? t.why : null);
  // Готовое видно плиткой; строка нужна, только если к нему осталась иконка.
  const isSaid = (t) => one && t.step === 'waiting_delete' && !why(t) && !rewardsErrors.get(t.id);
  memesSync(memesEl('rewardsMoveList'), all.filter((t) => (t.step !== 'done' || t.hasImage) && !isSaid(t)).map((t) => ({ key: t.id, data: { t: { ...t, why: why(t) }, one, error: rewardsErrors.get(t.id) } })), rewardsMoveRow);

  memesSync(memesEl('rewardsMoveActions'), done.length ? [{ key: 'seen', data: { isDone } }] : [], () => memesButton(isDone ? 'Понятно' : 'Скрыть готовые', () => {
    // Убираем из памяти те, о которых панель уже забыла.
    localStorage.setItem(REWARDS_HIDDEN_KEY, JSON.stringify(rewardsView.transfers.filter((t) => t.step === 'done').map((t) => t.id)));
    memesDraw();
  }, 'btn-ghost', { 'data-act': 'seen' }));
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
    queue && memesNode('a', { className: 'btn btn-ghost', href: queue, target: '_blank', rel: 'noopener', textContent: 'Вернуть на Twitch ↗', 'data-act': 'queue' }),
  ])]);
}

function rewardsDrawHistory() {
  const orders = rewardsView ? rewardsView.orders : [];
  const channel = rewardsView && rewardsView.channel;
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
  const held = document.activeElement && document.activeElement.closest('.meme-tile');
  const { on, off } = rewardsSort(told, memesView ? memesView.rewards : []);
  const moving = rewardsMovingIds();
  const tiles = (list) => list.map((r) => ({ key: r.id, data: { r, error: rewardsErrors.get(r.id), isMoving: moving.has(r.id) } }));

  memesSync(memesEl('rewardsOnList'), tiles(on), rewardsTile);
  memesEl('rewardsOn').hidden = !on.length;
  memesSync(memesEl('rewardsOffList'), tiles(off), rewardsTile);
  memesEl('rewardsOff').hidden = !off.length;
  const old = told ? on.filter((r) => !r.managed && !moving.has(r.id)) : [];
  memesEl('rewardsMoveAll').hidden = old.length < 2;
  memesEl('rewardsMoveAll').textContent = 'Перенести их сюда';
  memesEl('rewardsMoveNote').textContent = old.length < 2 ? '' : `${old.length} ${memesPlural(old.length, 'награда меняется', 'награды меняются', 'наград меняются')} только на Twitch`;
  memesEl('rewardsMoveAll').onclick = () => rewardsMove(old.map((r) => r.id));
  // Плитка с фокусом переехала в другую группу.
  if (held && !held.isConnected && document.activeElement === document.body) rewardsFocus(held.dataset.reward);

  rewardsDrawMove();
  rewardsDrawHistory();
}

const REWARDS_TABS = { memesTabList: 'memesList', memesTabHistory: 'memesHistory', memesTabVotes: 'votesCard' };
function rewardsShowTab(open) {
  if (memesPlaying && open !== 'memesTabList') memesPlaying.stop();
  for (const [id, box] of Object.entries(REWARDS_TABS)) {
    memesEl(id).classList.toggle('active', id === open);
    memesEl(id).setAttribute('aria-pressed', String(id === open));
    memesEl(box).classList.toggle('is-other-tab', id !== open);
  }
  // наградам — их кнопки
  memesEl('rewardsNew').hidden = memesEl('memesPickFiles').hidden = open !== 'memesTabList';
}

function rewardsStart() {
  memesEl('rewardsNew').onclick = () => rewardsEdit(null);
  // Esc закрывает само окно: пока идёт сохранение, не даём. Второй Esc подряд Chrome отменить не разрешает — открываем снова.
  const box = memesEl('rewardsEditor');
  box.addEventListener('cancel', (e) => { e.preventDefault(); rewardsCancel(); });
  box.addEventListener('close', () => {
    if (!rewardsEditing || box.open) return;
    if (memesJobs.has('editor')) box.showModal();
    else rewardsClose();
  });
  for (const id of Object.keys(REWARDS_TABS)) memesEl(id).onclick = () => rewardsShowTab(id);
}
