// --- Награды канала Twitch: создать, изменить, перенести, вернуть баллы ---------------------
// Менять награды может телефон с Bondcast или сама панель, если в ней вошли в Twitch. Нет ни того ни другого — показываем
// последнее известное, а кнопки, которым нужен Twitch (data-twitch), не нажимаются. Файлы мемов и опрос — в memes.js.
const REWARDS_MAX_TITLE = 45;
const REWARDS_MAX_TEXT = 200;
const REWARDS_MAX_MS = 15000; // длиннее телефон не играет
const REWARDS_STILL_MS = 5000; // столько стоит картинка без звука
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
const REWARDS_FACES = {
  vomit: 'Рвота', rainbow: 'Радуга', hole: 'Чёрная дыра', gum: 'Жвачка', midas: 'Золотая маска',
  crazy: 'Безумные глаза', rage: 'Злость', cry: 'Рыдания', tipsy: 'Хмельное лицо',
};
// Из чего эффект собирают сами: [часть, название, есть ли, пока не выбирали].
const REWARDS_PARTS = { rage: [['steam', 'Пар', true], ['fire', 'Огонь', true], ['horns', 'Рога', false]] };
const rewardsUsual = (look) => (REWARDS_PARTS[look] || []).filter(([, , isUsual]) => isUsual).map(([part]) => part);
const rewardsPartsOf = (face) => face.parts || rewardsUsual(face.look);
// Дыру глотает одно лицо, даже если в кадре их несколько.
const rewardsIsAlone = (look) => look === 'hole';

function rewardsHasText(r) {
  if (!r.face) return rewardsMemeText(r.meme);
  const name = REWARDS_FACES[r.face.look];
  const where = name.includes('лицо') ? '' : rewardsIsAlone(r.face.look) ? ' на лице' : ' на лицах';
  return `${name}${where}, ${r.meme && r.meme.hasSound ? 'есть звук' : 'звука нет'}`;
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

// --- Место мема на кадре: расчёт тот же, что на телефоне (MemePlacing.kt) ---

const REWARDS_WIDE = 16 / 9; // предел ширины растёт вместе с высотой, пока не займёт весь кадр
const REWARDS_MIN_SIZE = 0.1;
const REWARDS_COMMON = { x: 0.5, y: 1 / 11, size: 0.45 }; // пока телефон не сказал, где у него стоят мемы
const REWARDS_WHOLE = { x: 0.5, y: 0.5, size: 1 };
const REWARDS_CARD = { x: 0.5, y: 0.9 }; // то же для карточки с сообщением: размер у неё всегда свой
const REWARDS_FRAME = { width: 1920, height: 1080 };
const REWARDS_CARD_MS = 2000; // как часто спрашивать, где карточка и на связи ли телефон
const REWARDS_HANDLE = 44; // точек на экране: картинку меньше берут за столько же, как у .meme-hold::before
const REWARDS_SPARE = 16; // за полоску уже этой не взяться
const REWARDS_SNAP = 0.02;
const REWARDS_SAME = 0.002;
const REWARDS_STEP = 0.02;
const REWARDS_ZOOM = 1.08;
const REWARDS_KEYS = { ArrowLeft: [-1, 0, 1], ArrowRight: [1, 0, 1], ArrowUp: [0, -1, 1], ArrowDown: [0, 1, 1], '+': [0, 0, REWARDS_ZOOM], '=': [0, 0, REWARDS_ZOOM], '-': [0, 0, 1 / REWARDS_ZOOM] };

const rewardsClamp = (n, min, max) => Math.min(Math.max(n, min), max);

// Где в кадре окажется картинка. x и y — доли свободного места, size — высота самого высокого мема в долях кадра.
function rewardsRect({ x, y, size }, picture, frame) {
  const scale = Math.min((frame.height * size) / picture.height, (frame.width * Math.min(size * REWARDS_WIDE, 1)) / picture.width);
  const left = (frame.width - picture.width * scale) * x;
  const top = (frame.height - picture.height * scale) * y;
  return { left, top, right: left + picture.width * scale, bottom: top + picture.height * scale };
}

// Размер, после которого картинка уже не растёт: упёрлась в край кадра.
const rewardsLargest = (picture, frame) => Math.min(Math.max(1 / REWARDS_WIDE, (frame.width * picture.height) / (frame.height * picture.width)), 1);

// Доля свободного места, при которой середина — в этой точке кадра. У края останавливаемся.
const rewardsShare = (center, length, whole) => (whole - length < 1 ? 0.5 : rewardsClamp((center - length / 2) / (whole - length), 0, 1));

// Место, при котором середина картинки — в этой точке кадра.
function rewardsPlaceAt(centerX, centerY, size, picture, frame) {
  const place = { x: 0.5, y: 0.5, size: rewardsClamp(size, REWARDS_MIN_SIZE, 1) };
  const rect = rewardsRect(place, picture, frame);
  return { ...place, x: rewardsShare(centerX, rect.right - rect.left, frame.width), y: rewardsShare(centerY, rect.bottom - rect.top, frame.height) };
}

const rewardsSnapped = (center, whole) => (Math.abs(center / whole - 0.5) < REWARDS_SNAP ? whole / 2 : center);
const rewardsRounded = (place) => Object.fromEntries(Object.entries(place).map(([key, n]) => [key, Math.round(n * 1e4) / 1e4]));
const rewardsSamePlace = (a, b) => Boolean(a && b) && Object.keys(a).every((key) => Math.abs(a[key] - b[key]) < 1e-4);

// Что отправить: своё место и «во весь кадр» на сервере сами стирают друг друга, поэтому хватает одного запроса.
function rewardsSpotSends(was, now) {
  if (now.mode === 'own') return was.mode === 'own' && rewardsSamePlace(was.place, now.place) ? [] : [['place', { place: now.place }]];
  if (now.mode === was.mode) return [];
  if (now.mode === 'full') return [['full', { full: true }]];
  return was.mode === 'own' ? [['place', { place: null }]] : [['full', { full: false }]];
}

// Самая широкая полоска box, которую over не закрывает.
const rewardsSpare = (box, over) => Math.max(over.left - box.left, box.right - over.right, over.top - box.top, box.bottom - over.bottom);

// Карточка накрыла картинку почти целиком — нажатие отдаём картинке. Но карточке должно остаться своё место, иначе не взять уже её.
const rewardsIsCovered = (picture, card) => rewardsSpare(picture, card) < REWARDS_SPARE && rewardsSpare(card, picture) >= REWARDS_SPARE;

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

// Плитка. Нажали на неё — окно со всем про награду: файлы, эффекты, чтение вслух. Файл можно и бросить сверху.
function rewardsTile({ r, error, isMoving }) {
  const face = rewardsFace(r);
  const troubles = r.meme ? r.meme.files.filter((f) => f.error || f.check) : [];
  const open = memesNode('button', {
    type: 'button', className: 'meme-open', 'data-act': 'open', 'data-job': r.id, 'aria-label': rewardsPlays(r) ? `Изменить: ${r.title}. ${rewardsPlaysText(r)}` : `Настроить: ${r.title}`, onclick: () => {
      if (!memesJobs.has(r.id)) rewardsEdit(r); // меняется файл: окно запомнило бы прежний
    },
  }, [face, memesNode('b', { textContent: r.title }), memesNode('span', { className: 'meme-note', textContent: [rewardsPoints(r.cost), r.enabled ? '' : 'выключена', r.paused ? 'на паузе' : '', isMoving ? 'переносится' : ''].filter(Boolean).join(' · ') })]);
  if (r.face) face.append(memesNode('span', { className: 'meme-badge', title: rewardsHasText(r), textContent: REWARDS_FACES[r.face.look] }));
  else if (r.meme) face.append(rewardsBadge(r.meme));
  if (r.speak) face.append(memesNode('span', { className: 'meme-has is-top', title: REWARDS_ALOUD }, [memesIcon('voice')]));
  if (!rewardsPlays(r)) face.append(memesNode('span', { className: 'meme-plus' }, [memesIcon('plus')]));
  const corner = r.meme && !r.face
    ? memesIconButton('play', () => memesPlay(face, memesSources(r.meme.files), r.meme.ms, corner, rewardsVolumeOf(r.id)()), 'meme-corner', { 'data-act': 'play', 'aria-label': `Проверить: ${r.title}`, title: 'Проверить' })
    : null;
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

const rewardsUrls = new Map(); // выбранные файлы живут в памяти, пока открыто окно
function rewardsUrl(file) {
  if (!(file instanceof File)) return `/api/memes/files/${encodeURIComponent(file.id)}/source`;
  if (!rewardsUrls.has(file)) rewardsUrls.set(file, URL.createObjectURL(file));
  return rewardsUrls.get(file);
}
const rewardsIsVideo = (file) => (file instanceof File ? file.type.startsWith('video/') : file.look === 'video');

// Картинка файла: маленькая у его имени и большая на кадре. Браузер её не показывает — failed решает, что вместо неё.
function rewardsPicture(file, failed) {
  const onerror = (e) => failed(e.target);
  return rewardsIsVideo(file)
    ? memesNode('video', { src: `${rewardsUrl(file)}#t=0.5`, muted: true, playsInline: true, preload: 'metadata', tabIndex: -1, onerror })
    : memesNode('img', { src: rewardsUrl(file), alt: '', draggable: false, onerror });
}

// Место для одного файла: что лежит сейчас, что выбрали взамен. Нажали на само место — выбор файла, крестик — убрать.
// Убранный файл (off) отвяжется при «Сохранить», до того его можно вернуть.
function rewardsSlot(label, now, accept, { redraw, taken, dropped }) {
  const isSound = accept === MEMES_SOUNDS;
  const slot = { now, picked: null, off: false };
  const face = memesNode('span', { className: 'meme-thumb' });
  const name = memesNode('b', {});
  const cut = memesNode('span', { className: 'meme-note is-warn', textContent: 'Обрезан до 15 секунд' });
  const odd = memesNode('span', { className: 'meme-note', textContent: 'Браузер не умеет показать этот файл' });
  slot.pick = () => memesPickOne(accept, (file) => slot.take(file));
  const pick = memesNode('button', { type: 'button', className: 'meme-pick', 'data-job': 'editor', onclick: slot.pick }, [
    face, memesNode('span', { className: 'meme-name' }, [memesNode('span', { className: 'meme-note', textContent: label }), name, cut, odd]),
  ]);
  const remove = memesIconButton('x', () => {
    // Выбрали взамен другой — крестик сначала возвращает прежний.
    if (slot.picked && slot.now) { slot.picked = null; slot.draw(); } else { slot.turn(false); dropped(); }
  }, 'meme-x', { 'data-job': 'editor', 'aria-label': `Убрать: ${label}`, title: 'Убрать' });
  slot.kept = () => slot.picked || slot.now;
  slot.file = () => (slot.off ? null : slot.kept());
  slot.take = (file) => { slot.picked = file; slot.off = false; taken(); slot.draw(); };
  slot.turn = (on) => { slot.off = !on; slot.draw(); };
  slot.draw = () => {
    const file = slot.file();
    name.textContent = file ? file.name : isSound ? 'Из видео' : '';
    cut.hidden = !(file && file.cut);
    odd.hidden = true;
    face.replaceChildren(file && !isSound ? rewardsPicture(file, (node) => { if (!node.isConnected) return; node.replaceWith(memesIcon('image')); odd.hidden = false; }) : memesIcon('note'));
    pick.title = file ? 'Заменить' : 'Выбрать файл';
    slot.node.classList.toggle('is-empty', !file);
    remove.hidden = !file;
    redraw(slot);
  };
  slot.node = memesNode('div', { className: 'meme-slot' }, [pick, remove]);
  return slot;
}

// Одно из нескольких: all — [значение, слово], now() — что выбрано.
function rewardsChoice(label, all, now, take, className = '') {
  const buttons = all.map(([value, name]) => memesButton(name, () => take(value), '', { 'data-job': 'editor' }));
  const show = () => buttons.forEach((node, i) => { const isIt = all[i][0] === now(); node.classList.toggle('active', isIt); node.setAttribute('aria-pressed', String(isIt)); });
  return { show, node: memesNode('div', { className: `seg ${className}`, role: 'group', 'aria-label': label }, buttons) };
}

// Включают сколько угодно, хоть ни одной; порядок — всегда как в списке.
function rewardsSwitches(label, all, now, take) {
  const flip = (value) => all.map(([part]) => part).filter((part) => now().includes(part) !== (part === value));
  const buttons = all.map(([value, name]) => memesButton(name, () => take(flip(value)), '', { 'data-job': 'editor' }));
  const show = () => buttons.forEach((node, i) => { const isOn = now().includes(all[i][0]); node.classList.toggle('active', isOn); node.setAttribute('aria-pressed', String(isOn)); });
  return { show, node: memesNode('div', { className: 'seg', role: 'group', 'aria-label': label }, buttons) };
}

// Эффект нарисован на примере: где лица на самом кадре, панель не знает. look: null — лицо без эффекта.
const REWARDS_RAINBOW = ['#ff4650', '#ffa028', '#ffe13c', '#50d764', '#3ca0ff', '#a05aff'];
function rewardsHead(x, y, size, look, parts = []) {
  const r = 40 * size;
  const from = y + r * 0.46;
  // Струя изо рта до низа кадра, края — от -1 до 1 поперёк неё.
  const band = (a, b, color) => `<path d="M${x + a * 15 * size} ${from}C${x + a * 15 * size} ${from + 60} ${x + a * 34 * size} ${from + 80} ${x + a * 34 * size} 364H${x + b * 34 * size}C${x + b * 34 * size} ${from + 80} ${x + b * 15 * size} ${from + 60} ${x + b * 15 * size} ${from}z" fill="${color}"/>`;
  const stream = {
    rainbow: () => REWARDS_RAINBOW.map((color, i) => band(-1 + i / 3, -1 + (i + 1.06) / 3, color)).join(''),
    vomit: () => band(-1, 1, '#7fae2c') + band(-0.55, 0.1, '#9cc93f') + [[-0.5, 46, 5], [0.3, 74, 6], [-0.2, 108, 7], [0.6, 130, 5], [-0.7, 150, 6]].map(([k, dy, d]) => `<circle cx="${x + k * 26 * size}" cy="${from + dy}" r="${d * size}" fill="#c3dc5a"/>`).join(''),
  }[look];
  // Что закрывает лицо или лежит на нём.
  const cover = {
    hole: () => `<g transform="rotate(-14 ${x} ${y})"><ellipse cx="${x}" cy="${y}" rx="${r * 1.35}" ry="${r * 0.42}" fill="none" stroke="#ff9a3c" stroke-width="${r * 0.16}"/><circle cx="${x}" cy="${y}" r="${r * 0.66}" fill="#0b0710" stroke="#ffe0a3" stroke-width="${r * 0.08}"/><path d="M${x - r * 1.35} ${y}a${r * 1.35} ${r * 0.42} 0 0 0 ${r * 2.7} 0" fill="none" stroke="#ffb75e" stroke-width="${r * 0.16}"/></g>`,
    gum: () => `<circle cx="${x}" cy="${y + r * 0.5}" r="${r * 0.62}" fill="#ff7eb6" stroke="#33201a" stroke-width="3"/><ellipse cx="${x - r * 0.22}" cy="${y + r * 0.24}" rx="${r * 0.17}" ry="${r * 0.11}" fill="#ffd9ea" transform="rotate(-35 ${x - r * 0.22} ${y + r * 0.24})"/>`,
    midas: () => `<path d="M${x - r * 0.72} ${y - r * 0.3}Q${x - r * 0.5} ${y - r * 0.8} ${x - r * 0.05} ${y - r * 0.82}" fill="none" stroke="#fff3c4" stroke-width="${r * 0.13}" stroke-linecap="round"/>${[[0.78, -0.78, 0.34], [-0.86, 0.62, 0.22]].map(([a, b, s]) => `<path d="M${x + r * a} ${y + r * (b - s)}q0 ${r * s} ${r * s} ${r * s}q${-r * s} 0 ${-r * s} ${r * s}q0 ${-r * s} ${-r * s} ${-r * s}q${r * s} 0 ${r * s} ${-r * s}z" fill="#fff3c4" stroke="#33201a" stroke-width="1.5"/>`).join('')}`,
    rage: () => (parts.includes('horns') ? [-1, 1].map((side) => `<path d="M${x + side * r * 0.3} ${y - r * 0.9}q${side * r * 0.55} ${-r * 0.1} ${side * r * 0.42} ${-r * 0.85}q${side * r * 0.62} ${r * 0.62} ${side * r * 0.04} ${r * 1.22}z" fill="#3a2a26" stroke="#33201a" stroke-width="3" stroke-linejoin="round"/>`).join('') : '')
      + (parts.includes('fire') ? `<path d="M${x - r * 0.26} ${y + r * 0.42}C${x - r * 0.2} ${y + r} ${x - r * 0.7} ${y + r * 1.5} ${x - r * 0.2} ${y + r * 2.3}C${x} ${y + r * 1.8} ${x + r * 0.2} ${y + r * 2} ${x + r * 0.3} ${y + r * 2.2}C${x + r * 0.7} ${y + r * 1.4} ${x + r * 0.2} ${y + r} ${x + r * 0.26} ${y + r * 0.42}z" fill="#ff8a1f" stroke="#33201a" stroke-width="2"/>` : '')
      + (parts.includes('steam') ? [-1, 1] : []).map((side) => `<path d="M${x + side * r * 0.98} ${y - r * 0.2}q${side * r * 0.5} ${-r * 0.05} ${side * r * 0.62} ${-r * 0.5}" fill="none" stroke="#fff" stroke-width="${r * 0.24}" stroke-linecap="round" opacity=".85"/>`).join(''),
    cry: () => [-1, 1].map((side) => `<path d="M${x + side * r * 0.4} ${y - r * 0.12}q${side * r * 0.95} ${-r * 0.75} ${side * r * 1.25} ${r * 0.7}" fill="none" stroke="#5fc3ff" stroke-width="${r * 0.17}" stroke-linecap="round"/>`).join(''),
    tipsy: () => `<g fill="#fff" stroke="#33201a" stroke-width="1.5">${[[-0.5, 0.2, 0.15], [0.5, 0.2, 0.15], [-0.26, 0.12, 0.2], [0.26, 0.12, 0.2], [0, 0.1, 0.19]].map(([a, b, s]) => `<circle cx="${x + r * a}" cy="${y + r * b}" r="${r * s}"/>`).join('')}</g>`,
  }[look];
  const skin = { vomit: '#b9cf55', midas: '#d3921a', rage: '#f0502d' }[look] || '#ffd23f';
  const lines = (d) => `<path d="${d}" fill="none" stroke="#33201a" stroke-width="4" stroke-linecap="round"/>`;
  const eye = (side) => {
    const [ex, ey] = [x + side * r * 0.36, y - r * 0.22];
    // Глаза смотрят в разные стороны.
    if (look === 'crazy') return `<circle cx="${ex}" cy="${ey}" r="${r * 0.34}" fill="#fff" stroke="#33201a" stroke-width="3"/><circle cx="${ex + r * 0.13}" cy="${ey - side * r * 0.14}" r="${r * 0.12}" fill="#33201a"/>`;
    if (look === 'cry') return lines(`M${ex - r * 0.16} ${ey}q${r * 0.16} ${-r * 0.2} ${r * 0.32} 0`);
    if (look === 'tipsy') return lines(`M${ex - r * 0.16} ${ey}h${r * 0.32}`) + `<path d="M${ex - r * 0.12} ${ey}a${r * 0.12} ${r * 0.13} 0 0 0 ${r * 0.24} 0z" fill="#33201a"/>`;
    const brow = look === 'rage' ? lines(`M${ex + side * r * 0.22} ${ey - r * 0.36}L${ex - side * r * 0.2} ${ey - r * 0.16}`) : '';
    return `<ellipse cx="${ex}" cy="${ey}" rx="${r * 0.11}" ry="${r * 0.17}" fill="#33201a"/>${brow}`;
  };
  const isSad = look === 'rage' || look === 'cry';
  return `<circle cx="${x}" cy="${y}" r="${r}" fill="${skin}" stroke="#33201a" stroke-width="3"/>${eye(-1)}${eye(1)}${stream
    ? `<ellipse cx="${x}" cy="${y + r * 0.42}" rx="${r * 0.44}" ry="${r * 0.32}" fill="#5a1f22" stroke="#33201a" stroke-width="3"/>${stream()}`
    : lines(`M${x - r * 0.42} ${y + r * (isSad ? 0.56 : 0.25)}q${r * 0.42} ${r * (isSad ? -0.44 : 0.5)} ${r * 0.84} 0`)}${cover ? cover() : ''}`;
}
function rewardsHeads(face, frame) {
  const { look, everyone } = face;
  const width = Math.round((360 * frame.width) / frame.height);
  const isEvery = everyone && !rewardsIsAlone(look);
  const heads = width > 440 ? [[0.235, 138, 0.9, isEvery], [0.765, 138, 0.9, isEvery], [0.5, 118, 1.1, true]] : [[0.27, 138, 0.55, isEvery], [0.7, 118, 0.7, true]];
  return `<svg viewBox="0 0 ${width} 360">${heads.map(([x, y, size, isSick]) => rewardsHead(x * width, y, size, isSick ? look : null, rewardsPartsOf(face))).join('')}</svg>`;
}

// Карточка как в эфире: кто написал и что. tag — значок рядом с ней, места он не занимает.
const rewardsCard = (who, text, tag) => memesNode('div', { className: 'meme-card', role: 'group', 'aria-label': 'Место сообщения: стрелки двигают' }, [tag, memesNode('div', {}, [memesNode('b', {}, who), text])]);

// Кадр эфира, картинка и карточка на нём: их тащат, картинке за уголок меняют размер, с клавиатуры — стрелки, плюс и минус.
// placed(place), cardPlaced(place) — человек выбрал место; inside — что ещё лежит поверх кадра.
function rewardsStage({ placed, isBusy, touched, inside = [], card, cardPlaced }) {
  const backImage = (src) => memesNode('img', { className: 'meme-back', alt: '', draggable: false, ...(src ? { src } : {}) });
  let back = backImage();
  const heads = memesNode('div', { className: 'meme-heads', 'aria-hidden': 'true' });
  const shot = memesNode('div', { className: 'meme-shot', hidden: true });
  const grip = memesNode('i', { className: 'meme-grip' });
  const hold = memesNode('div', { className: 'meme-hold', tabIndex: 0, hidden: true, role: 'group', 'aria-label': 'Место картинки: стрелки двигают, плюс и минус меняют размер' }, [grip]);
  const node = memesNode('div', { className: 'meme-frame', role: 'group', 'aria-label': 'Что увидят зрители' }, [back, heads, shot, memesNode('i', { className: 'meme-mid is-x' }), memesNode('i', { className: 'meme-mid is-y' }), ...inside, hold, card]);
  const stage = { node, media: null, isReal: false };
  let frame = REWARDS_FRAME;
  let at = null;      // какой кадр уже показан или грузится
  let picture = null; // размеры картинки; null — ещё не знаем или её нет
  let place = REWARDS_COMMON;
  let cardPlace = REWARDS_CARD;
  let isCardFree = false; // можно ли её двигать
  let held = null;    // что сейчас ведут
  let afterHold = null;
  let drawn = '';     // эффект, который уже нарисован

  // Что сверху, то и берут. Под рукой порядок не меняем.
  const drawOrder = () => {
    if (!card || held) return;
    let isCovered = false;
    if (picture && isCardFree && !card.hidden) {
      const [box, air] = [hold.getBoundingClientRect(), node.getBoundingClientRect()];
      const [dx, dy] = [box.width, box.height].map((length) => Math.max(0, REWARDS_HANDLE - length) / 2);
      isCovered = rewardsIsCovered({
        left: Math.max(box.left - dx, air.left), top: Math.max(box.top - dy, air.top),
        right: Math.min(box.right + dx, air.right), bottom: Math.min(box.bottom + dy, air.bottom),
      }, card.getBoundingClientRect());
    }
    node.classList.toggle('is-covered', isCovered);
  };
  // линии показывают, к чему прилипло то, что держат
  const drawLines = () => { for (const axis of ['x', 'y']) node.classList.toggle(`is-mid-${axis}`, Boolean(held) && Math.abs(held.now()[axis] - 0.5) < REWARDS_SAME); };
  const drawCard = () => {
    card.style.setProperty('--x', String(cardPlace.x));
    card.style.setProperty('--y', String(cardPlace.y));
    card.classList.toggle('is-high', cardPlace.y < 0.5); // значок — с той стороны, где больше места
    drawLines();
    drawOrder();
  };
  const draw = () => {
    if (!picture) return;
    const rect = rewardsRect(place, picture, frame);
    for (const box of [shot, hold]) {
      box.style.left = `${(100 * rect.left) / frame.width}%`;
      box.style.top = `${(100 * rect.top) / frame.height}%`;
      box.style.width = `${(100 * (rect.right - rect.left)) / frame.width}%`;
      box.style.height = `${(100 * (rect.bottom - rect.top)) / frame.height}%`;
    }
    // у края уголок отступает внутрь, иначе его обрежет
    node.classList.toggle('is-edge-x', rect.right > frame.width * 0.98);
    node.classList.toggle('is-edge-y', rect.bottom > frame.height * 0.98);
    drawLines();
    drawOrder();
  };
  const known = (size) => {
    picture = size;
    shot.hidden = hold.hidden = !size;
    draw();
  };
  const resize = (size) => {
    frame = size;
    node.style.setProperty('--aspect', String(size.width / size.height));
    drawn = '';
    draw();
  };
  const swap = (next) => { back.replaceWith(next); back = next; };
  const street = () => { swap(backImage('street.svg')); resize(REWARDS_FRAME); };
  street();

  // Кадр только новее показанного: ответ опроса мог уйти раньше, чем панель взяла свежий.
  stage.background = (next) => {
    if (!next || held || (at !== null && next.at <= at)) return;
    const isFirst = at === null;
    const fit = () => { if (frame.width !== next.width || frame.height !== next.height) resize({ width: next.width, height: next.height }); };
    at = next.at;
    if (isFirst) { stage.isReal = true; swap(backImage()); fit(); }
    const image = backImage(`/api/memes/frame?at=${next.at}`);
    image.onload = () => {
      if (at !== next.at) return;
      stage.isReal = true; // первый мог не загрузиться, а этот пришёл
      swap(image);
      const settle = () => { fit(); touched(); };
      if (held) afterHold = settle; else settle(); // под рукой пропорции не меняем
    };
    image.onerror = () => { if (isFirst && at === next.at) { stage.isReal = false; street(); touched(); } };
  };

  stage.effect = (effect) => {
    const next = effect ? JSON.stringify(effect) : '';
    if (next === drawn) return;
    drawn = next;
    heads.innerHTML = effect ? rewardsHeads(effect, frame) : ''; // только наши рисунки, чужого текста здесь нет
  };

  // Место до загрузки картинки не посчитать: пока её размеры не известны, на кадре её нет.
  stage.picture = (file) => {
    known(null);
    stage.media = file ? rewardsPicture(file, (broken) => {
      if (stage.media !== broken) return;
      shot.replaceChildren(memesNode('span', { className: 'meme-broken' }, [memesIcon('image')]));
      stage.media = null;
      known({ width: 16, height: 9 });
      touched();
    }) : null;
    shot.replaceChildren(...(stage.media ? [stage.media] : []));
    if (!stage.media) return;
    const media = stage.media;
    const loaded = () => {
      const size = { width: media.naturalWidth || media.videoWidth, height: media.naturalHeight || media.videoHeight };
      if (stage.media !== media) return;
      if (size.width && size.height) { known(size); touched(); } else media.onerror({ target: media });
    };
    media.onload = media.onloadedmetadata = loaded;
  };

  stage.show = (next) => { if (!held) { place = next; draw(); } };
  stage.card = (next, isFree) => {
    if (held) return;
    cardPlace = next;
    isCardFree = isFree;
    card.tabIndex = isFree ? 0 : -1;
    card.classList.toggle('is-free', isFree);
    drawCard();
  };
  stage.rect = () => (picture ? shot.getBoundingClientRect() : null);

  // Дальше предела картинка не растёт — и число держим у предела, иначе уголок сначала тянули бы впустую.
  const start = () => {
    const before = { ...place, size: Math.min(place.size, rewardsLargest(picture, frame)) };
    const { left, top, right, bottom } = rewardsRect(before, picture, frame);
    return { before, right, bottom, x: (left + right) / 2, y: (top + bottom) / 2 };
  };
  const moved = (x, y, size) => rewardsPlaceAt(x, y, Math.min(size, rewardsLargest(picture, frame)), picture, frame);

  // Карточку меряем на экране: сколько на ней строк, решает браузер.
  const cardSize = () => {
    const scale = frame.width / node.getBoundingClientRect().width;
    const { width, height } = card.getBoundingClientRect();
    return { width: width * scale, height: height * scale };
  };
  const startCard = () => {
    const { width, height } = cardSize();
    return { before: cardPlace, x: (frame.width - width) * cardPlace.x + width / 2, y: (frame.height - height) * cardPlace.y + height / 2 };
  };
  const movedCard = (x, y) => {
    const { width, height } = cardSize();
    return { x: rewardsShare(x, width, frame.width), y: rewardsShare(y, height, frame.height) };
  };

  // Ведут картинку и карточку одинаково. thing: now, show — место сейчас и новое; start() — откуда взяли; moved(x, y, size) — место
  // с серединой в этой точке; isFixed — двигать нельзя.
  const lead = (hold, thing) => {
    hold.onpointerdown = (down) => {
      if (down.button || held || thing.isFixed()) return;
      down.preventDefault();
      if (memesPlaying) memesPlaying.stop();
      hold.focus({ preventScroll: true });
      hold.setPointerCapture(down.pointerId);
      const box = node.getBoundingClientRect();
      const scale = frame.width / box.width;
      const point = (e) => ({ x: (e.clientX - box.left) * scale, y: (e.clientY - box.top) * scale });
      const far = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);
      const was = thing.now();
      const from = thing.start();
      const first = point(down);
      const fromCenter = far(first, from);
      const fromGrip = far(first, { x: from.right, y: from.bottom }); // у карточки уголка нет
      // у маленькой картинки уголок рядом с серединой, а взяли её за неё
      const isPulled = fromGrip < 28 * scale && fromGrip < fromCenter;
      let isMoved = false;
      held = thing;
      const move = (e) => {
        if (e.pointerId !== down.pointerId) return;
        const now = point(e);
        if (!isMoved && far(now, first) < 3 * scale) return; // дрогнула рука — это ещё не сдвиг
        isMoved = true;
        node.classList.add('is-held');
        hold.classList.add('is-led');
        thing.show(isPulled
          ? thing.moved(from.x, from.y, (from.before.size * far(now, from)) / fromCenter)
          : thing.moved(rewardsSnapped(from.x + now.x - first.x, frame.width), rewardsSnapped(from.y + now.y - first.y, frame.height), from.before.size));
      };
      const end = (e) => {
        if (e.pointerId !== down.pointerId) return;
        hold.onpointermove = hold.onpointerup = hold.onpointercancel = hold.onlostpointercapture = null;
        held = null;
        node.classList.remove('is-held');
        hold.classList.remove('is-led');
        const next = rewardsRounded(thing.now());
        const isNew = isMoved && e.type === 'pointerup' && !rewardsSamePlace(next, rewardsRounded(from.before));
        thing.show(isNew ? next : was);
        if (isNew) thing.placed(next);
        if (afterHold) afterHold();
        afterHold = null;
      };
      hold.onpointermove = move;
      hold.onpointerup = hold.onpointercancel = hold.onlostpointercapture = end;
    };

    hold.onkeydown = (e) => {
      const key = REWARDS_KEYS[e.key];
      if (!key || e.ctrlKey || e.metaKey || e.altKey) return;
      e.preventDefault();
      if (held || thing.isFixed()) return;
      const [dx, dy, zoom] = key;
      const from = thing.start();
      const next = rewardsRounded(thing.moved(from.x + dx * REWARDS_STEP * frame.width, from.y + dy * REWARDS_STEP * frame.height, from.before.size * zoom));
      if (!rewardsSamePlace(next, rewardsRounded(from.before))) thing.placed(next);
    };
  };
  lead(hold, { now: () => place, show: (next) => { place = next; draw(); }, start, moved, placed, isFixed: isBusy });
  if (card) lead(card, { now: () => cardPlace, show: (next) => { cardPlace = next; drawCard(); }, start: startCard, moved: movedCard, placed: cardPlaced, isFixed: () => !isCardFree || isBusy() });
  return stage;
}

// Середина окна — но так, чтобы и со всеми файлами оно росло вниз и кнопки не уезжали из-под пальца.
function rewardsCenter(box, hidden = []) {
  box.style.setProperty('--top', '12px');
  const height = box.offsetHeight;
  for (const node of hidden) node.hidden = false;
  const full = box.offsetHeight;
  box.style.setProperty('--top', `${Math.round(Math.max(12, Math.min((innerHeight - height) / 2, innerHeight - 12 - full)))}px`);
}

const rewardsField = (id, label, input) => { input.id = id; return memesNode('div', { className: 'meme-field' }, [memesNode('label', { htmlFor: id, textContent: label }), input]); };

// Что можно тащить по кадру: картинку, карточку с сообщением. phone: here — на связи и место карточки знает, old — на связи, но места
// не знает, away — не на связи.
function rewardsHint(hasPicture, hasCard, phone) {
  const isFree = phone === 'here';
  const what = [hasPicture && 'картинку', hasCard && isFree && 'сообщение'].filter(Boolean).join(' и ');
  const card = isFree ? 'Место одно для всех сообщений и донатов' : `Чтобы двигать сообщение, ${phone === 'old' ? 'обновите' : 'откройте'} Bondcast на телефоне`;
  return [what && `Тащите ${what} по кадру`, hasCard && card].filter(Boolean).join('. ');
}

// Сам телефон возвращает баллы только за награды Bondcast. Платят за эффект: не показался — вернёт, даже если сообщение прозвучало.
function rewardsFaceHint(look, isOurs, isAloud) {
  const lost = (isAloud ? 'сообщение всё равно прозвучит, а ' : '') + (isOurs ? 'баллы вернутся сами' : 'баллы можно вернуть на Twitch');
  // Рвоту и радугу Android умеет давно, остальное в новинку всем.
  const where = look === 'vomit' || look === 'rainbow' ? 'На iPhone и iPad эффекту' : 'Эффекту и на Android, и на iPhone с iPad';
  return `${where} нужна новая версия Bondcast. Не показался — ${lost}`;
}

// r — награда для правки, null — новая.
function rewardsEdit(r) {
  const box = memesEl('rewardsEditor');
  if (rewardsEditing) return;
  const isOurs = !r || Boolean(r.managed);
  if (memesPlaying) memesPlaying.stop();
  memesSay('');
  if (!r && rewardsView && rewardsView.used >= rewardsView.max) {
    rewardsEditing = { id: null, refresh() {}, drop() {}, center: () => rewardsCenter(box) };
    box.replaceChildren(
      memesNode('h3', { className: 'meme-head', textContent: `Все ${rewardsView.max} мест заняты` }),
      memesNode('div', { className: 'meme-text', textContent: `Больше Twitch не разрешает. ${REWARDS_BIN} справа от ненужной, и можно будет создать новую.` }),
      memesNode('div', { className: 'meme-actions' }, [rewardsSiteLink('Удалить на Twitch ↗', 'btn primary'), memesButton('Закрыть', () => rewardsClose(), 'btn-ghost')]),
    );
    box.showModal();
    rewardsEditing.center();
    return;
  }
  const files = r && r.meme ? r.meme.files : [];
  const startVolume = r && r.meme ? Math.round(rewardsVolumeOf(r.id)() * 100) : 100;
  const e = { id: r ? r.id : null, before: r ? { title: r.title, cost: r.cost, cooldownSec: r.cooldownSec || 0, prompt: r.prompt || '', color: (r.color || '').toUpperCase(), enabled: r.enabled, input: Boolean(r.input) } : REWARDS_NEW };
  rewardsEditing = e;

  const isBusy = () => memesJobs.has('editor');
  const mine = (memesView && r && memesView.rewards.find((x) => x.id === r.id)) || {};

  const name = memesNode('span');
  const heading = memesNode('h3', { className: 'meme-head', tabIndex: -1 }, [name, !isOurs && memesNode('span', { className: 'meme-cost', textContent: rewardsPoints(r.cost) })]);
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

  const redraw = (slot) => {
    if (slot === picture) stage.picture(picture.file());
    if (memesPlaying && memesPlaying.row === stage.node) memesPlaying.stop();
    e.refresh();
  };
  const sound = rewardsSlot('Звук', files.find((f) => f.look === 'audio') || null, MEMES_SOUNDS, { redraw, taken() {}, dropped: () => addSound.focus() });
  const picture = rewardsSlot('Картинка, гифка или видео', files.find((f) => f.look !== 'audio') || null, MEMES_PICTURES, { redraw, taken: () => { chosen.look = null; }, dropped: () => addPicture.focus() });
  const slots = [sound, picture];

  // Выключенную награду зрители на Twitch не видят.
  const shown = memesNode('button', { type: 'button', className: 'switch sm', role: 'switch', 'aria-checked': String(!r || r.enabled), 'aria-label': 'Награда включена', onclick: () => {
    shown.setAttribute('aria-checked', String(shown.getAttribute('aria-checked') !== 'true'));
    e.refresh();
  } });

  const volume = memesNode('input', { type: 'range', min: String(MEMES_MIN_PERCENT), max: '100', step: '5', value: String(startVolume), id: 'rewardsVolume' });
  const percent = memesNode('output', { textContent: `${volume.value}%` });
  volume.oninput = () => { percent.textContent = `${volume.value}%`; if (memesPlaying && memesPlaying.row === stage.node) memesPlaying.setVolume(volume.value / 100); };
  const loud = memesNode('label', { className: 'meme-volume meme-editor-volume' }, ['Громкость', volume, percent]);

  // Место: как у всех (общее выбирают на телефоне), своё или во весь кадр. Своё помним, пока окно открыто.
  let startSpot = { mode: mine.full ? 'full' : mine.place ? 'own' : 'all', place: mine.place || null };
  const spot = { ...startSpot };
  const common = () => (rewardsView && rewardsView.phone && rewardsView.phone.place) || REWARDS_COMMON;
  const spotNow = () => ({ all: common(), own: spot.place, full: REWARDS_WHOLE }[spot.mode]);
  const spots = rewardsChoice('Где показывать', [['all', 'Как все мемы'], ['own', 'Своё место'], ['full', 'Во весь кадр']], () => spot.mode, (mode) => {
    if (isBusy()) return;
    if (mode === 'own' && !spot.place) spot.place = rewardsRounded(common());
    spot.mode = mode;
    e.refresh();
  }, 'meme-where');
  const hint = memesNode('span', { className: 'meme-hint' });
  const where = memesNode('div', { className: 'stack-s' }, [hint, spots.node]);

  // Место карточки одно на все награды и донаты, знает его телефон.
  let startCard = null;
  let movedCard = null;
  let cardPhone = 'away';
  let cardAskedAt = -Infinity;
  // Bondcast могли открыть или закрыть уже при открытом окне, поэтому спрашиваем всё время.
  function askCard() {
    if (Date.now() - cardAskedAt < REWARDS_CARD_MS) return;
    cardAskedAt = Date.now();
    memesAsk('/api/donations').then(({ place, phone }) => {
      if (rewardsEditing !== e) return;
      startCard = place || null;
      cardPhone = !phone.isOnline ? 'away' : place ? 'here' : 'old';
      e.refresh();
    }).catch(() => {});
  }

  // Что увидят зрители: своя картинка или эффект на лицах.
  let startFace = JSON.stringify(mine.face || null);
  const chosen = { look: null, everyone: true, ...JSON.parse(startFace) };
  let parts = rewardsPartsOf(chosen);
  let lastLook = chosen.look || 'rainbow';
  const faceNow = () => {
    if (!chosen.look) return null;
    // собрано как обычно — ничего и не говорим: так поймёт и прежний телефон
    const own = String(parts) === String(rewardsUsual(chosen.look)) ? {} : { parts };
    return { look: chosen.look, everyone: chosen.everyone, ...own };
  };
  const change = (key, value) => { if (isBusy()) return; chosen[key] = value; if (chosen.look && chosen.look !== lastLook) parts = rewardsUsual(chosen.look); if (chosen.look) lastLook = chosen.look; if (memesPlaying) memesPlaying.stop(); e.refresh(); };
  const looks = rewardsChoice('Эффект', Object.entries(REWARDS_FACES), () => chosen.look, (value) => change('look', value), 'meme-looks');
  const whose = rewardsChoice('У кого', [[true, 'У всех в кадре'], [false, 'У одного']], () => chosen.everyone, (value) => change('everyone', value));
  const kits = Object.entries(REWARDS_PARTS).map(([look, all]) => {
    const kit = rewardsSwitches('Из чего собрать', all, () => parts, (now) => { if (isBusy()) return; parts = now; e.refresh(); });
    return { ...kit, look };
  });
  const faceHint = memesNode('span', { className: 'meme-hint' });
  const effect = memesNode('div', { className: 'stack-s' }, [memesNode('div', { className: 'meme-line' }, [looks.node, ...kits.map((kit) => kit.node), whose.node]), faceHint]);

  let startSpeak = Boolean(r && r.speak);
  let isAloud = startSpeak;
  // Чтению текст нужен всегда, поэтому строка видна только без него. Просили ради чтения — вместе с ним и перестанем.
  const asks = memesNode('button', { type: 'button', className: 'switch sm', role: 'switch', 'aria-checked': String(Boolean(e.before.input) && !startSpeak), 'aria-label': 'Просить у зрителя текст', onclick: () => {
    asks.setAttribute('aria-checked', String(asks.getAttribute('aria-checked') !== 'true'));
    e.refresh();
  } });
  const asking = memesNode('label', { className: 'switch-row' }, ['Просить у зрителя текст', asks]);
  // Чужой награде запрос текста отсюда не включить.
  const noText = memesNode('div', { className: 'meme-ask' }, ['Включите у этой награды запрос текста у зрителя ', rewardsSiteLink('на\u00a0Twitch\u00a0↗')]);

  // Главное: что произойдёт, когда зритель купит награду.
  const add = (icon, words, onclick, className = '') => memesNode('button', { type: 'button', className: `meme-add ${className}`, 'data-job': 'editor', onclick: () => { if (!isBusy()) onclick(); } }, [memesIcon(icon), words, memesNode('i', { className: 'mi meme-mark', 'aria-hidden': 'true' })]);
  const addVoice = add('voice', memesNode('span', {}, ['Голос', memesNode('small', { textContent: 'Читает сообщение вслух' })]), () => { isAloud = !isAloud; e.refresh(); }, 'meme-voice');
  const addSound = add('note', 'Звук', () => { if (sound.file()) sound.turn(false); else if (sound.kept()) sound.turn(true); else sound.pick(); });
  const addPicture = add('image', 'Картинка', () => {
    if (!chosen.look && picture.file()) { picture.turn(false); return; }
    if (!picture.kept()) { picture.pick(); return; }
    chosen.look = null;
    picture.turn(true);
  });
  const addFace = add('face', 'Эффект', () => change('look', chosen.look ? null : lastLook), 'is-or');

  // Звук из видео; пока оно готовится, есть ли он, не известно — считаем, что есть. С эффектом картинки не видно, но прежнее видео остаётся у награды, и звук у него телефон возьмёт.
  const video = () => {
    const file = chosen.look ? !picture.off && picture.now : picture.file();
    return file && (file instanceof File ? rewardsIsVideo(file) : file.look === 'video' && Boolean(r && r.meme && (r.meme.hasSound || rewardsIsQueued(r.meme)))) ? file : null;
  };

  // Поверх кадра: что звучит, проба и карточка с сообщением.
  const tag = memesNode('span', { className: 'meme-tag' }, [memesIcon('note'), 'Звук']);
  const voiceWord = memesNode('span');
  const card = rewardsCard(['Лена'], 'Привет! Так звучит сообщение зрителя', memesNode('span', { className: 'meme-tag' }, [memesIcon('voice'), voiceWord]));
  const nothing = memesNode('div', { className: 'meme-nothing', textContent: 'Пока ничего не произойдёт' });
  const playWord = memesNode('span', { textContent: 'Проверить' });
  const play = memesNode('button', { type: 'button', className: 'meme-try', onclick: () => tryOut() }, [memesIcon('play'), playWord]);
  const chips = memesNode('div', { className: 'meme-chips' }, [tag, play]);
  const stage = rewardsStage({
    placed: (place) => { Object.assign(spot, { mode: 'own', place }); e.refresh(); }, isBusy, touched: () => e.refresh(), inside: [nothing],
    card, cardPlaced: (place) => { movedCard = rewardsSamePlace(place, startCard) ? null : place; e.refresh(); },
  });
  const later = memesNode('div', { className: 'meme-later', textContent: 'Кадр появится после эфира' });
  const air = memesNode('div', { className: 'meme-air' }, [stage.node, chips]);

  // Маленькая картинка в углу целиком пряталась бы под кнопкой — кнопка со значком уходят в другой угол. От карточки — вниз.
  function clearCorner() {
    chips.classList.remove('is-low', 'is-left', 'is-right');
    const covers = (node, at, part) => {
      if (node.hidden) return false;
      const box = node.getBoundingClientRect();
      const [width, height] = [Math.min(at.right, box.right) - Math.max(at.left, box.left), Math.min(at.bottom, box.bottom) - Math.max(at.top, box.top)];
      return width > 0 && height > 0 && (width * height) / (at.width * at.height) > part;
    };
    if (!card.hidden && [play, tag].some((node) => covers(node, card.getBoundingClientRect(), 0))) chips.classList.add('is-low');
    const at = stage.rect();
    if (!at || !at.width) return;
    if (covers(play, at, 0.2)) chips.classList.add('is-left');
    else if (covers(tag, at, 0.2)) chips.classList.add('is-right');
  }

  // Проба — в самом кадре, на своём месте. Голос здесь не звучит: его готовит телефон.
  function tryOut() {
    if (memesPlaying) { memesPlaying.stop(); return; }
    const from = sound.file() || (chosen.look ? video() : null);
    const film = !chosen.look && stage.media && stage.media.tagName === 'VIDEO' ? stage.media : null;
    const audio = from ? memesNode('audio', { src: rewardsUrl(from), onerror: () => { stop(); failed.textContent = 'Браузер не умеет проиграть этот файл'; } }) : null;
    const media = [audio, film].filter(Boolean);
    const stop = () => {
      clearTimeout(timer);
      media.forEach((m) => { m.onended = null; m.pause(); });
      if (film) Object.assign(film, { muted: true, loop: false, currentTime: 0.5 });
      stage.node.classList.remove('is-on-air');
      play.classList.remove('is-playing');
      playWord.textContent = 'Проверить';
      memesPlaying = null;
    };
    const timer = setTimeout(stop, media.length ? REWARDS_MAX_MS + 500 : REWARDS_STILL_MS);
    memesPlaying = { stop, row: stage.node, setVolume: (v) => media.forEach((m) => { m.volume = v; }) };
    if (film) Object.assign(film, { muted: Boolean(audio), loop: Boolean(audio), currentTime: 0 });
    if (media.length) media[0].onended = stop;
    memesPlaying.setVolume(volume.value / 100);
    stage.node.classList.add('is-on-air');
    play.classList.add('is-playing');
    playWord.textContent = 'Стоп';
    media.forEach((m) => m.play().catch(() => {}));
  }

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

  const wantsText = () => isAloud || asks.getAttribute('aria-checked') === 'true';
  const fields = () => ({ title: title.value.trim(), cost: Number(cost.value), cooldownSec: Number(pause.value), prompt: prompt.value.trim(), color, ...(e.id || wantsText() ? { input: wantsText() } : {}), ...(e.id ? { enabled: shown.getAttribute('aria-checked') === 'true' } : {}) });
  // У старой награды здесь меняется только мем: остальное Twitch разрешает менять на своём сайте.
  const changes = () => (!isOurs ? {} : e.id ? rewardsChanged(e.before, fields()) : fields());

  // Опрос зовёт это каждые пару секунд: меняем только слова и доступность, поля не трогаем.
  e.refresh = () => {
    const isFull = !e.id && Boolean(rewardsView) && rewardsView.used >= rewardsView.max;
    const needsTwitch = !rewardsReady() && Object.keys(changes()).length > 0;
    name.textContent = isOurs ? (e.id ? 'Изменить награду' : 'Новая награда') : r.title;
    save.textContent = e.id ? 'Сохранить' : 'Создать на Twitch';
    save.disabled = isFull || needsTwitch;
    ask.hidden = !isOurs || !e.id || !sure.hidden;
    const isFace = Boolean(chosen.look);
    const shot = isFace ? null : picture.file();
    const isVideo = Boolean(video());
    const hasSound = Boolean(sound.file()) || isVideo;
    const isFile = hasSound || Boolean(shot);
    for (const one of [looks, whose, spots, ...kits]) one.show();
    for (const [node, isOn] of [[addVoice, isAloud], [addSound, sound.file()], [addPicture, shot], [addFace, isFace]]) node.setAttribute('aria-pressed', String(Boolean(isOn)));

    stage.background(memesView && memesView.frame);
    later.hidden = stage.isReal;
    stage.effect(isFace ? faceNow() : null);
    stage.node.classList.toggle('has-picture', Boolean(shot));
    stage.node.classList.toggle('is-whole', spot.mode === 'full');
    stage.node.classList.toggle('is-empty', !isAloud && !isFile && !isFace);
    stage.show(spotNow());
    nothing.hidden = isAloud || isFile || isFace;
    card.hidden = !isAloud;
    stage.card(movedCard || startCard || REWARDS_CARD, cardPhone === 'here');
    if (isAloud) askCard();
    voiceWord.textContent = isFile || isFace ? 'Потом голос' : 'Голос';
    tag.hidden = !hasSound;
    play.hidden = !isFile;
    clearCorner();

    effect.hidden = !isFace;
    for (const kit of kits) kit.node.hidden = kit.look !== chosen.look;
    whose.node.hidden = rewardsIsAlone(chosen.look);
    faceHint.textContent = isFace ? rewardsFaceHint(chosen.look, isOurs, isAloud) : '';
    hint.textContent = rewardsHint(Boolean(shot), isAloud, cardPhone);
    where.hidden = !hint.textContent;
    spots.node.hidden = !shot;
    sound.node.hidden = !hasSound;
    picture.node.hidden = !shot;
    fileSlots.hidden = !isFile;
    loud.hidden = !hasSound;
    setup.hidden = !isFile && !isFace && !isAloud;
    asking.hidden = !isOurs || isAloud || !e.before.input;
    // Из свежего списка: запрос текста могли включить на Twitch, пока окно открыто.
    noText.hidden = isOurs || !rewardsNoText({ ...((rewardsView && rewardsView.rewards) || []).find((x) => x.id === r.id), speak: isAloud });
    // Кнопка входа под окном не нажимается, поэтому та же просьба — и в нём.
    const [say, button] = isFull ? [`Все ${rewardsView.max} мест для наград уже заняты. Удалите ненужную награду на Twitch.`, ''] : (needsTwitch && rewardsTodo()) || ['', ''];
    const text = button === 'login' && !rewardsView.panel.why ? 'Чтобы сохранить, войдите в Twitch. Написанное не пропадёт' : say;
    memesSync(note, text ? [{ key: 'ask', data: { text, button, uri: rewardsView && rewardsView.panel.uri } }] : [], (data) => rewardsAskRow(data, (problem) => { failed.textContent = problem; }));
    note.hidden = !text;
  };

  let cardLost = ''; // награда сохранилась, а место карточки до телефона не дошло
  // after — что сделать, когда всё сохранилось и окно закрылось.
  async function run(work, after) {
    if (isBusy()) return;
    failed.textContent = '';
    const problem = work === store && isOurs ? rewardsProblem(fields()) : '';
    if (problem) { failed.textContent = problem; (fields().title ? cost : title).focus(); return; }
    if (memesPlaying) memesPlaying.stop();
    let done = null;
    await memesRun('editor', async () => { done = await work(); }, (text) => { failed.textContent = text; });
    step('');
    if (!done) return;
    memesSay(cardLost || (after ? '' : done), Boolean(cardLost));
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
    // Голос выключили — карточки не будет, и место не трогаем. Не дошло — окно всё равно закроется: награда уже сохранена.
    if (movedCard && isAloud) {
      step('Сохраняю место сообщения…');
      await memesSendJson('/api/donations/set', { place: movedCard }).catch((error) => {
        cardLost = `Награда «${isOurs ? sent.title : r.title}» ${isNew ? 'появилась на Twitch' : 'сохранена'}, а с местом сообщения не вышло: ${error.message}`;
      });
    }
    if (isNew) return `Награда «${sent.title}» появилась на Twitch.`;
    return Object.keys(changed).length ? 'Сохранено, зрители уже видят изменения.' : 'Сохранено.';
  }

  let isGainOld = false; // файл уже на сервере, а громкость ему ещё не сказали: после ошибки «Сохранить» нажмут ещё раз
  async function storeMeme() {
    // Раньше файлов: чтению они не нужны, а не загрузиться могут.
    if (isAloud !== startSpeak) {
      await memesSendJson('/api/memes/speak', { reward: e.id, speak: isAloud });
      startSpeak = isAloud;
    }
    if (Number(volume.value) !== startVolume) isGainOld = true;
    for (const slot of slots) {
      const { picked, now, off } = slot;
      if (off) {
        if (now) await memesSendJson('/api/memes/assign', { files: [now.id], reward: null });
        slot.now = null;
      } else if (picked && !(chosen.look && slot === picture)) { // картинку вместо эффекта зрители не увидят — не грузим
        step(`Загружаю «${picked.name}»…`);
        slot.now = { id: await memesPut(picked, picked.name, now ? { replace: now.id } : { reward: e.id }), name: picked.name, look: slot === sound ? 'audio' : picked.type.split('/')[0] };
        slot.picked = null;
        isGainOld = true;
      }
    }
    const ids = slots.filter((s) => s.now).map((s) => s.now.id);
    if (ids.length && isGainOld) await memesSendJson('/api/memes/gain', { files: ids, gainDb: memesGain(Number(volume.value)) });
    isGainOld = false;
    const face = JSON.stringify(faceNow());
    if (face !== startFace) {
      await memesSendJson('/api/memes/face', { reward: e.id, look: null, ...faceNow() });
      startFace = face;
    }
    if (chosen.look || !picture.file()) return; // место выбирали картинке
    for (const [what, body] of rewardsSpotSends(startSpot, spot)) await memesSendJson(`/api/memes/${what}`, { reward: e.id, ...body });
    startSpot = { ...spot };
  }

  for (const input of [title, cost, pause, prompt]) input.addEventListener('input', () => { failed.textContent = ''; e.refresh(); });
  for (const input of [title, cost, prompt]) input.onkeydown = (ev) => { if (ev.key === 'Enter' && !ev.isComposing) save.click(); };
  // Файл бросили на открытое окно: звук — к звуку, остальное — к картинке.
  e.drop = (list) => {
    if (isBusy()) return;
    failed.textContent = list.length ? '' : 'Сюда можно один звук и одну картинку или видео';
    for (const file of list) (memesIsSound(file.name) ? sound : picture).take(file);
  };
  const fileSlots = memesNode('div', { className: 'meme-fields is-wide' }, slots.map((s) => s.node));
  const setup = memesNode('div', { className: 'meme-set' }, [effect, where, fileSlots, loud]);
  const move = !isOurs && !rewardsMovingIds().has(r.id) && memesNode('div', { className: 'meme-more' }, [
    memesNode('div', { className: 'meme-line' }, [
      memesNode('div', { className: 'meme-name meme-text' }, ['Название, цена и возврат баллов — ', rewardsSiteLink('на Twitch ↗'), '. Перенесите награду, и всё это будет здесь.']),
      memesButton('Перенести сюда', () => run(store, () => rewardsMove([r.id], r.id)), '', { 'data-job': 'editor', 'data-twitch': '' }),
    ]),
  ]);
  box.replaceChildren(...[
    memesNode('div', { className: 'meme-top' }, [heading, memesIconButton('x', () => rewardsCancel(), 'meme-x', { 'data-job': 'editor', 'aria-label': 'Закрыть', title: 'Закрыть' })]),
    isOurs && memesNode('div', { className: 'meme-fields meme-own' }, [rewardsField('rewardsTitle', 'Название на Twitch', title), rewardsField('rewardsCost', 'Цена, баллов', cost)]),
    memesNode('div', {}, [air, later]),
    memesNode('div', { className: 'meme-adds', role: 'group', 'aria-label': 'Что произойдёт' }, [addVoice, addSound, addPicture, addFace]),
    noText, setup, asking,
    isOurs && e.id && memesNode('label', { className: 'switch-row' }, ['Зрители могут купить эту награду', shown]),
    isOurs && memesNode('details', { className: 'nested' }, [
      memesNode('summary', { textContent: 'Описание, пауза и цвет' }),
      memesNode('div', { className: 'stack' }, [
        memesNode('div', { className: 'meme-fields' }, [rewardsField('rewardsPrompt', 'Описание для зрителей', prompt), rewardsField('rewardsPause', 'Пауза между покупками', pause)]),
        memesNode('div', { className: 'meme-colors', role: 'group', 'aria-label': 'Цвет награды' }, ['Цвет', ...swatches]),
        memesNode('div', { className: 'meme-text' }, ['Иконку Twitch разрешает менять только на ', rewardsSiteLink('своём сайте'), '.']),
      ]),
    ]),
    move,
    memesNode('div', { className: 'meme-foot' }, [sure, note, failed, progress, memesNode('div', { className: 'meme-actions' }, [save, cancel, ask])]),
  ].filter(Boolean));
  box.showModal();
  slots.forEach((s) => s.draw());
  rewardsLock();
  e.center = () => { rewardsCenter(box, [where, spots.node, fileSlots, sound.node, picture.node, loud, setup]); e.refresh(); };
  e.center();
  box.scrollTop = 0;
  rewardsFresh();
  askCard();
  (r ? heading : title).focus({ preventScroll: true });
}

// Эфир идёт — просим панель взять кадр прямо сейчас. Не вышло — остаётся прежний, говорить об этом незачем.
async function rewardsFresh() {
  const frame = memesView && memesView.frame;
  if (frame && !frame.live && !(rewardsView && rewardsView.phone.air)) return;
  const taken = await memesSendJson('/api/memes/frame', {}).catch(() => null);
  if (!taken || !taken.frame || !memesView) return;
  memesView.frame = taken.frame;
  if (rewardsEditing) rewardsEditing.refresh();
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
  rewardsUrls.forEach((url) => URL.revokeObjectURL(url));
  rewardsUrls.clear();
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
  window.addEventListener('resize', () => { if (rewardsEditing) rewardsEditing.center(); });
  for (const id of Object.keys(REWARDS_TABS)) memesEl(id).onclick = () => rewardsShowTab(id);
}
