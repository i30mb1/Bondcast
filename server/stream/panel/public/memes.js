// --- Мемы за баллы Twitch ----------------------------------------------------------------
// Что к чему привязано и готово ли, решает сервер (panel/memes.js), здесь — показать и нажать. Имена файлов и наград
// пришли от людей, поэтому строки собираем узлами с textContent, а не разметкой. Сами награды — в rewards.js.
const MEMES_POLL_MS = 2500;
const MEMES_BUSY_MS = 1000; // файлы готовятся — человек смотрит и ждёт
const MEMES_MAX_FILE = 100 * 1024 * 1024;
const MEMES_MIN_PERCENT = 10;
const MEMES_JUNK_RE = /^(\.|Thumbs\.db$|desktop\.ini$)/i;
const MEMES_SOUNDS = '.mp3,.wav,.ogg,.oga,.opus,.m4a';
const MEMES_PICTURES = '.png,.jpg,.jpeg,.webp,.gif,.mp4,.m4v,.mov,.webm';
const MEMES_SILENT = 'Панель не ответила — попробуйте ещё раз';

const memesIsSound = (name) => MEMES_SOUNDS.split(',').some((end) => name.toLowerCase().endsWith(end));

const memesEl = (id) => document.getElementById(id);
const memesPlural = (n, one, few, many) => {
  const tens = n % 100;
  const last = n % 10;
  if (tens > 10 && tens < 20) return many;
  if (last === 1) return one;
  return last > 1 && last < 5 ? few : many;
};
const memesSeconds = (ms) => `${(ms / 1000).toFixed(1).replace('.', ',').replace(',0', '')} с`;
const memesPercent = (gainDb) => Math.round(100 * 10 ** (gainDb / 20));
const memesGain = (percent) => Math.round(200 * Math.log10(percent / 100)) / 10;

// В папке бывает по «звук.mp3» в каждой подпапке: одинаковые имена заменили бы друг друга.
function memesNames(list) {
  const seen = new Set();
  return list.filter(({ file }) => !MEMES_JUNK_RE.test(file.name)).map(({ file, folder }) => {
    let name = file.name;
    if (seen.has(name.toLowerCase()) && folder) name = `${folder} ${name}`;
    seen.add(name.toLowerCase());
    return { file, name };
  });
}

let memesView = null;
let memesQueue = [];     // { file, name }
let memesRejected = [];  // { name, error }
let memesSending = null; // { name, done, total }
let memesPolling = null; // идущий запрос
let memesPolledAt = 0;
let memesChanges = 0;    // ответ, спрошенный до нажатия, уже устарел
let memesPlaying = null; // { stop }
let memesPicked = null;  // кому отдать файл из окна «Выбрать файл»
const memesJobs = new Set(); // что сейчас выполняется: второе нажатие ничего не делает

function memesNode(tag, props = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key in node) node[key] = value;
    else node.setAttribute(key, value);
  }
  node.append(...children.filter(Boolean));
  return node;
}
const memesButton = (text, onclick, className = '', attrs = {}) => memesNode('button', { type: 'button', className, textContent: text, onclick, ...attrs });

// Строку, в которой ничего не изменилось, не трогаем: в ней может играть звук или ехать ползунок.
// Изменилась — фокус переходит на ту же кнопку (data-act) новой строки.
const memesRows = new WeakMap();
function memesSync(box, items, build) {
  const old = memesRows.get(box) || new Map();
  const next = new Map();
  for (const { key, data } of items) {
    const json = JSON.stringify(data, (k, v) => (k === 'gainDb' ? undefined : v)); // громкость двигают, пока мем играет
    const known = old.get(key);
    next.set(key, known && known.json === json ? known : { json, node: build(data) });
  }
  const held = box.contains(document.activeElement) ? document.activeElement : null;
  const caret = held && held.type === 'text' ? [held.selectionStart, held.selectionEnd] : null;
  const heldKey = held && [...old.keys()].find((key) => old.get(key).node.contains(held));
  const keep = new Set([...next.values()].map((r) => r.node));
  for (const node of [...box.children]) {
    if (keep.has(node)) continue;
    if (memesPlaying && node.contains(memesPlaying.row)) memesPlaying.stop();
    node.remove();
  }
  [...next.values()].forEach(({ node }, i) => { if (box.children[i] !== node) box.insertBefore(node, box.children[i] || null); });
  memesRows.set(box, next);
  if (!held || document.activeElement === held) return;
  const row = next.get(heldKey);
  const again = held.isConnected ? held : row && ([...row.node.querySelectorAll('[data-act]')].find((n) => n.dataset.act === held.dataset.act) || row.node.querySelector('button'));
  if (!again) return;
  again.focus({ preventScroll: true });
  if (caret && again.type === 'text') again.setSelectionRange(...caret);
}

function memesSay(text, bad = false) {
  memesEl('memesSay').classList.toggle('is-bad', bad);
  memesEl('memesSay').hidden = !text;
  memesEl('memesSayText').textContent = text;
}

async function memesAsk(url, options) {
  try {
    const res = await fetch(url, options);
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || MEMES_SILENT);
    return data;
  } catch (e) {
    throw e instanceof TypeError ? new Error(MEMES_SILENT) : e;
  }
}
const memesSendJson = (url, body) => memesAsk(url, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });

// Пока дело key не кончилось и страница не узнала, что вышло, его кнопки не нажимаются.
async function memesRun(key, work, failed = (text) => memesSay(text, true)) {
  if (memesJobs.has(key)) return;
  memesJobs.add(key);
  memesChanges += 1;
  rewardsLock();
  try {
    await work();
  } catch (e) {
    failed(e.message);
  }
  memesChanges += 1;
  await memesPoll(true);
  memesJobs.delete(key);
  memesDraw();
}

// --- Загрузка: по одному файлу ---

function memesUpload(list) {
  memesRejected = [];
  const added = memesNames(list);
  memesQueue.push(...added);
  if (memesSending) memesSending.total += added.length;
  else memesSend();
}

// target — { reward } или { replace }; пусто — награду найдёт имя.
async function memesPut(file, name, target) {
  if (file.size > MEMES_MAX_FILE) throw new Error('Файл больше 100 МБ');
  const { id } = await memesAsk(`/api/memes/files?${new URLSearchParams({ name, ...target })}`, { method: 'POST', headers: { 'content-type': 'application/octet-stream' }, body: file });
  return id;
}

async function memesSend() {
  memesSending = { name: '', done: 0, total: memesQueue.length };
  while (memesQueue.length) {
    const { file, name } = memesQueue.shift();
    memesSending.name = name;
    memesRenderUploads();
    try {
      await memesPut(file, name);
    } catch (e) {
      memesRejected.push({ name, error: e.message });
    }
    memesSending.done += 1;
    memesPoll(true);
  }
  memesSending = null;
  memesRenderUploads();
  memesPoll(true);
}

function memesRenderUploads() {
  const box = memesEl('memesUploads');
  const s = memesSending;
  box.replaceChildren(...[
    s && memesNode('div', { className: 'status-line' }, [memesNode('span', { className: 'spinner' }), memesNode('span', { textContent: `Загружаю ${Math.min(s.done + 1, s.total)} из ${s.total}: ${s.name}` })]),
    ...memesRejected.map((r) => memesNode('div', { className: 'meme-line meme-file' }, [
      memesNode('div', { className: 'meme-name' }, [memesNode('span', { textContent: r.name }), memesNode('span', { className: 'meme-note is-bad', textContent: r.error })]),
      memesButton('Понятно', () => { memesRejected = memesRejected.filter((x) => x !== r); memesRenderUploads(); }, 'btn-ghost'),
    ])),
  ].filter(Boolean));
  box.hidden = !box.children.length;
}

// Папку браузер отдаёт деревом и порциями по сто.
async function memesWalk(entry, folder = '') {
  if (entry.isFile) return [{ folder, file: await new Promise((resolve, reject) => { entry.file(resolve, reject); }) }];
  const reader = entry.createReader();
  const found = [];
  for (;;) {
    const part = await new Promise((resolve, reject) => { reader.readEntries(resolve, reject); });
    if (!part.length) return found;
    for (const child of part) found.push(...await memesWalk(child, entry.name));
  }
}

async function memesDropped(transfer) {
  // Список записей живёт только до первого ожидания — забираем сразу.
  const entries = [...transfer.items].map((i) => i.webkitGetAsEntry && i.webkitGetAsEntry()).filter(Boolean);
  const files = [...transfer.files].map((file) => ({ file, folder: '' }));
  try {
    memesUpload(entries.length ? (await Promise.all(entries.map((e) => memesWalk(e)))).flat() : files);
  } catch (e) {
    memesRejected.push({ name: 'Папка', error: 'Не получилось прочитать — выберите файлы кнопкой' });
    memesRenderUploads();
  }
}

// Окно выбора одного файла; что с ним делать, решает take.
function memesPickOne(accept, take) {
  memesPicked = take;
  memesEl('memesOne').accept = accept;
  memesEl('memesOne').click();
}
// Ход — в плашке: награда может стоять внизу длинного списка, далеко от верха раздела. Файлы для одного места идут по
// очереди: пока грузится картинка, на ту же плитку могут бросить и звук. done() — что сказать в конце.
async function memesPutTo(key, list, targetOf, done, failed = () => {}) {
  while (memesJobs.has(key)) await new Promise((resolve) => { setTimeout(resolve, 100); });
  const errors = [];
  await memesRun(key, async () => {
    for (const file of list) {
      memesSay(`Загружаю «${file.name}»…`);
      try {
        await memesPut(file, file.name, targetOf(file));
      } catch (e) {
        errors.push(`«${file.name}» не загрузился: ${e.message}`);
      }
    }
    failed(errors.join('. '));
    memesSay(errors.length ? errors.join('. ') : done(), errors.length > 0);
  });
}
// Файлы на награду. Такой же у неё уже есть — новый встаёт на его место. Ошибка остаётся и под плиткой: плашка на всех одна.
const memesPutOn = (r, list) => memesPutTo(r.id, list, (file) => {
  const now = (memesView && memesView.rewards && memesView.rewards.find((x) => x.id === r.id)) || r;
  const old = now.meme && now.meme.files.find((f) => (f.look === 'audio') === memesIsSound(file.name));
  return old ? { replace: old.id } : { reward: r.id };
}, () => `Мем теперь на награде «${r.title}»`, (text) => { if (text) rewardsErrors.set(r.id, text); else rewardsErrors.delete(r.id); });
const memesPickFor = (r) => memesPickOne(`${MEMES_SOUNDS},${MEMES_PICTURES}`, (file) => memesPutOn(r, [file]));
const memesPickInstead = (f) => memesPickOne(`${MEMES_SOUNDS},${MEMES_PICTURES}`, (file) => memesPutTo(f.id, [file], () => ({ replace: f.id }), () => ''));

// --- Действия ---

const memesPost = (what, body) => memesRun(body.files[0], () => memesSendJson(`/api/memes/${what}`, body));

function memesSources(files) {
  const url = (f) => f && `/api/memes/files/${encodeURIComponent(f.id)}/source`;
  const picture = files.find((f) => f.look !== 'audio');
  return { sound: url(files.find((f) => f.look === 'audio')), picture: url(picture), isVideo: Boolean(picture) && picture.look === 'video' };
}

// row — где показать, sources — { sound, picture, isVideo }.
function memesPlay(row, sources, ms, button, volume) {
  const was = memesPlaying;
  if (was) was.stop();
  if (was && was.row === row) return;
  const title = button.textContent;
  const box = memesNode('div', { className: 'meme-view' });
  const { sound, picture, isVideo } = sources;
  const failed = (e) => { e.target.remove(); if (!box.querySelector('.meme-note')) box.append(memesNode('span', { className: 'meme-note', textContent: 'Браузер не умеет показать этот файл' })); };
  const media = [
    picture && (isVideo
      ? memesNode('video', { src: picture, muted: Boolean(sound), loop: Boolean(sound), playsInline: true, controls: !sound && !row.classList.contains('meme-face'), onerror: failed })
      : memesNode('img', { src: picture, alt: '', onerror: failed })),
    sound && memesNode('audio', { src: sound, controls: true, onerror: failed }),
  ].filter(Boolean);
  const stop = () => {
    clearTimeout(timer);
    media.forEach((m) => { if (m.pause) m.pause(); });
    box.remove();
    button.textContent = title;
    memesPlaying = null;
  };
  // Дольше, чем на телефоне, мем не играет и здесь.
  const timer = ms ? setTimeout(stop, ms + 500) : 0;
  memesPlaying = { stop, row, setVolume: (v) => media.forEach((m) => { if ('volume' in m) m.volume = v; }) };
  box.append(...media);
  row.append(box);
  button.textContent = button.dataset.stop || 'Остановить';
  memesPlaying.setVolume(volume);
  media.forEach((m) => { if (m.play) m.play().catch(() => {}); });
}

// --- Строки ---

function memesFileNotes(f) {
  return [
    f.status === 'queued' && ['', 'Готовлю…'],
    f.error && ['is-bad', f.error],
    f.cut && ['is-warn', 'Обрезан до 15 секунд'],
  ].filter(Boolean).map(([tone, textContent]) => memesNode('span', { className: `meme-note ${tone}`, textContent }));
}

// Файл, который ни на какой награде.
function memesFileLine(f) {
  const button = (text, act, onclick) => memesButton(text, onclick, 'btn-ghost', { 'data-act': `${act} ${f.id}`, 'data-job': f.id, 'aria-label': `${text}: ${f.name}` });
  return memesNode('div', { className: 'meme-line meme-file' }, [
    memesNode('div', { className: 'meme-name' }, [memesNode('span', { textContent: f.name }), ...memesFileNotes(f)]),
    memesNode('div', { className: 'meme-actions' }, [button('Заменить', 'replace', () => memesPickInstead(f)), button('Удалить', 'remove', () => memesPost('remove', { files: [f.id] }))]),
  ]);
}

// Ползунок «Громкость» мема, который уже в библиотеке: слышно сразу, запоминается, когда отпустили.
function memesVolume(row, title, meme) {
  const input = memesNode('input', { type: 'range', min: String(MEMES_MIN_PERCENT), max: '100', step: '5', 'aria-label': `Громкость: ${title}`, 'data-act': 'volume' });
  input.value = String(memesPercent(meme.gainDb));
  input.oninput = () => { if (memesPlaying && memesPlaying.row === row) memesPlaying.setVolume(input.value / 100); };
  input.onchange = async () => {
    memesChanges += 1;
    try {
      await memesSendJson('/api/memes/gain', { files: meme.files.map((f) => f.id), gainDb: memesGain(Number(input.value)) });
    } catch (e) {
      memesSay(e.message, true);
    }
    memesChanges += 1;
    memesPoll(true);
  };
  return input;
}

function memesLooseRow({ title, meta, meme, choices }) {
  const row = memesNode('div', { className: 'meme-row' });
  const ids = meme.files.map((f) => f.id);
  const volume = memesVolume(row, title, meme);
  const play = memesButton(meme.files.every((f) => f.look === 'audio') ? 'Послушать' : 'Посмотреть', () => memesPlay(row, memesSources(meme.files), meme.ms, play, volume.value / 100), '', { 'data-act': 'play' });
  let choose = null;
  if (choices.length) {
    choose = memesNode('select', { 'aria-label': `Награда для «${title}»`, 'data-act': 'choose' }, [
      memesNode('option', { value: '', textContent: 'Выбрать награду…' }), ...choices.map((r) => memesNode('option', { value: r.id, textContent: r.taken ? `${r.title} (заменить)` : r.title })),
    ]);
    choose.onchange = () => { if (choose.value) memesPost('assign', { files: ids, reward: choose.value }); };
  }
  row.append(
    memesNode('div', { className: 'meme-line' }, [
      memesNode('div', { className: 'meme-name' }, [memesNode('b', { textContent: title }), meta && memesNode('span', { className: 'row-meta', textContent: meta })]),
      choose,
      meme.hasSound && memesNode('label', { className: 'meme-volume' }, ['Громкость', volume]),
      play,
    ]),
    ...meme.files.map(memesFileLine),
  );
  return row;
}

function memesDrawLoose() {
  const { rewards, loose } = memesView;
  const choices = rewards.map((r) => ({ id: r.id, title: r.title, taken: Boolean(r.meme) })).sort((a, b) => a.taken - b.taken);
  memesSync(memesEl('memesLooseList'), loose.map((g) => ({
    key: g.files[0].id, data: { title: g.title, meta: [g.why, g.ms ? memesSeconds(g.ms) : ''].filter(Boolean).join(' · '), meme: g, choices },
  })), memesLooseRow);
  memesEl('memesLoose').hidden = !loose.length;
}

function memesDraw() {
  if (memesView) memesDrawLoose();
  rewardsDraw();
  rewardsLock();
}

// --- Опрос ---

const memesOpen = () => uiState.section === 'memes' && !document.hidden;

// force — нужен ответ, спрошенный после этой минуты: идущий запрос мог уйти раньше.
async function memesPoll(force = false) {
  const wait = memesView && memesView.busy ? MEMES_BUSY_MS : MEMES_POLL_MS;
  if (!memesOpen() || (!force && (memesPolling || Date.now() - memesPolledAt < wait))) return undefined;
  if (memesPolling) await memesPolling;
  if (!memesPolling) memesPolling = memesFetch();
  return memesPolling;
}

async function memesFetch() {
  memesPolledAt = Date.now();
  const asked = memesChanges;
  const [memes, rewards] = await Promise.all(['/api/memes', '/api/rewards'].map((url) => memesAsk(url).catch(() => null)));
  memesPolling = null;
  if (asked !== memesChanges) return;
  if (memes) memesView = memes;
  rewardsTake(rewards);
  memesDraw();
}

{
  // Мимо плитки браузер открыл бы сам файл вместо панели, поэтому в этом разделе ловим всю страницу.
  const isOurs = (e) => memesOpen() && e.dataTransfer && [...e.dataTransfer.types].includes('Files');
  const tileOf = (e) => (e.target.closest && e.target.closest('.meme-tile')) || null;
  let over = null;
  const mark = (tile) => {
    if (over === tile) return;
    if (over) over.classList.remove('is-over');
    if (tile) tile.classList.add('is-over');
    over = tile;
  };
  document.addEventListener('dragover', (e) => { if (isOurs(e)) { e.preventDefault(); mark(tileOf(e)); } });
  document.addEventListener('dragleave', (e) => { if (!e.relatedTarget) mark(null); });
  document.addEventListener('drop', (e) => {
    if (!isOurs(e)) return;
    e.preventDefault();
    mark(null);
    const list = [...e.dataTransfer.files];
    const isFolder = [...e.dataTransfer.items].some((i) => { const entry = i.webkitGetAsEntry && i.webkitGetAsEntry(); return entry && entry.isDirectory; });
    const tile = tileOf(e);
    // У награды одно место под звук и одно под картинку.
    const isMany = isFolder || list.filter((f) => memesIsSound(f.name)).length > 1 || list.filter((f) => !memesIsSound(f.name)).length > 1;
    if (rewardsEditing) { rewardsEditing.drop(isMany ? [] : list); return; }
    // На плитку — к этой награде. Мимо или целой пачкой — награды найдут имена файлов.
    const r = tile && !isMany && memesView && memesView.rewards.find((x) => x.id === tile.dataset.reward);
    if (r) memesPutOn(r, list);
    else memesDropped(e.dataTransfer);
  });

  memesEl('memesPickFiles').onclick = () => memesEl('memesFiles').click();
  memesEl('memesFiles').onchange = (e) => {
    memesUpload([...e.target.files].map((file) => ({ file, folder: '' })));
    e.target.value = ''; // тот же файл можно выбрать ещё раз
  };
  memesEl('memesOne').onchange = (e) => {
    const [file] = e.target.files;
    e.target.value = '';
    if (file) memesPicked(file);
  };
  memesEl('memesSayOk').onclick = () => memesSay('');
  rewardsStart();

  document.addEventListener('sectionchange', () => { if (memesOpen()) memesPoll(true); else if (memesPlaying) memesPlaying.stop(); });
  document.addEventListener('visibilitychange', () => memesPoll(true));
  setInterval(memesPoll, 500);
  memesPoll(true);
}
