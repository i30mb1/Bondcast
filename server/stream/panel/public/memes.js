// --- Мемы за баллы Twitch ----------------------------------------------------------------
// Что к чему привязано и готово ли, решает сервер (panel/memes.js), здесь — показать и нажать. Имена файлов и наград
// пришли от людей, поэтому строки собираем узлами с textContent, а не разметкой.
const MEMES_POLL_MS = 4000;
const MEMES_BUSY_MS = 1000; // файлы готовятся — человек смотрит и ждёт
const MEMES_MAX_FILE = 100 * 1024 * 1024;
const MEMES_MIN_PERCENT = 10;
const MEMES_JUNK_RE = /^(\.|Thumbs\.db$|desktop\.ini$)/i;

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
let memesQueue = [];     // { file, name, target }
let memesRejected = [];  // { name, error }
let memesSending = null; // { name, done, total }
let memesPolling = false;
let memesPolledAt = 0;
let memesPlaying = null; // { stop }
let memesTarget = null;  // куда пойдёт файл из окна «Выбрать файл»

function memesNode(tag, props = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key in node) node[key] = value;
    else node.setAttribute(key, value);
  }
  node.append(...children.filter(Boolean));
  return node;
}
const memesButton = (text, onclick, className = '') => memesNode('button', { type: 'button', className, textContent: text, onclick });

// Строку, в которой ничего не изменилось, не трогаем: в ней может играть звук или ехать ползунок.
const memesRows = new WeakMap();
function memesSync(box, items, build) {
  const old = memesRows.get(box) || new Map();
  const next = new Map();
  for (const { key, data } of items) {
    const json = JSON.stringify(data, (k, v) => (k === 'gainDb' ? undefined : v)); // громкость двигают, пока мем играет
    const known = old.get(key);
    next.set(key, known && known.json === json ? known : { json, node: build(data) });
  }
  const keep = new Set([...next.values()].map((r) => r.node));
  for (const node of [...box.children]) {
    if (keep.has(node)) continue;
    if (memesPlaying && memesPlaying.row === node) memesPlaying.stop();
    node.remove();
  }
  [...next.values()].forEach(({ node }, i) => { if (box.children[i] !== node) box.insertBefore(node, box.children[i] || null); });
  memesRows.set(box, next);
}

// --- Загрузка: по одному файлу ---

function memesUpload(list, target = {}) {
  memesRejected = [];
  const added = memesNames(list).map((item) => ({ ...item, target }));
  memesQueue.push(...added);
  if (memesSending) memesSending.total += added.length;
  else memesSend();
}

async function memesSend() {
  memesSending = { name: '', done: 0, total: memesQueue.length };
  while (memesQueue.length) {
    const { file, name, target } = memesQueue.shift();
    memesSending.name = name;
    memesRenderUploads();
    try {
      if (file.size > MEMES_MAX_FILE) throw new Error('Файл больше 100 МБ');
      const res = await fetch(`/api/memes/files?${new URLSearchParams({ name, ...target })}`, { method: 'POST', headers: { 'content-type': 'application/octet-stream' }, body: file });
      if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error || 'Панель не приняла файл');
    } catch (e) {
      memesRejected.push({ name, error: e instanceof TypeError ? 'Панель не ответила — попробуйте ещё раз' : e.message });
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

function memesPickOne(target) {
  memesTarget = target;
  memesEl('memesOne').click();
}

// --- Действия ---

async function memesPost(what, body) {
  try {
    const res = await fetch(`/api/memes/${what}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || 'Панель не ответила');
    memesRender(data);
  } catch (e) {
    memesRejected = [{ name: 'Не получилось', error: e instanceof TypeError ? 'Панель не ответила — попробуйте ещё раз' : e.message }];
    memesRenderUploads();
    memesPoll(true);
  }
}

function memesPlay(row, meme, button, volume) {
  const was = memesPlaying;
  if (was) was.stop();
  if (was && was.row === row) return;
  const title = button.textContent;
  const box = memesNode('div', { className: 'meme-view' });
  const url = (f) => `/api/memes/files/${encodeURIComponent(f.id)}/source`;
  const sound = meme.files.find((f) => f.look === 'audio');
  const picture = meme.files.find((f) => f.look !== 'audio');
  const failed = () => { if (!box.querySelector('.meme-note')) box.append(memesNode('span', { className: 'meme-note', textContent: 'Браузер не умеет показать этот файл' })); };
  const media = [
    picture && (picture.look === 'video'
      ? memesNode('video', { src: url(picture), muted: Boolean(sound), loop: Boolean(sound), playsInline: true, controls: !sound, onerror: failed })
      : memesNode('img', { src: url(picture), alt: '', onerror: failed })),
    sound && memesNode('audio', { src: url(sound), controls: true, onerror: failed }),
  ].filter(Boolean);
  const stop = () => {
    clearTimeout(timer);
    media.forEach((m) => { if (m.pause) m.pause(); });
    box.remove();
    button.textContent = title;
    memesPlaying = null;
  };
  // Дольше, чем на телефоне, мем не играет и здесь.
  const timer = meme.ms ? setTimeout(stop, meme.ms + 500) : 0;
  memesPlaying = { stop, row, setVolume: (v) => media.forEach((m) => { if ('volume' in m) m.volume = v; }) };
  box.append(...media);
  row.append(box);
  button.textContent = 'Остановить';
  memesPlaying.setVolume(volume);
  media.forEach((m) => { if (m.play) m.play().catch(() => {}); });
}

// --- Строки ---

function memesFileLine(f, loose) {
  const notes = [];
  if (f.status === 'queued') notes.push(['', 'Готовлю…']);
  if (f.error) notes.push(['is-bad', f.error]);
  if (f.cut) notes.push(['is-warn', 'Обрезан до 15 секунд']);
  if (f.check) notes.push(['is-warn', 'Имя похоже, но не такое же — проверьте']);
  return memesNode('div', { className: 'meme-line meme-file' }, [
    memesNode('div', { className: 'meme-name' }, [memesNode('span', { textContent: f.name }), ...notes.map(([tone, textContent]) => memesNode('span', { className: `meme-note ${tone}`, textContent }))]),
    memesNode('div', { className: 'meme-actions' }, [
      f.check && memesButton('Всё верно', () => memesPost('assign', { files: [f.id], reward: f.reward })),
      memesButton('Заменить', () => memesPickOne({ replace: f.id }), 'btn-ghost'),
      loose ? memesButton('Удалить', () => memesPost('remove', { files: [f.id] }), 'btn-ghost')
        : memesButton('Убрать', () => memesPost('assign', { files: [f.id], reward: null }), 'btn-ghost'),
    ]),
  ]);
}

function memesRow({ title, meta, meme, choices, loose }) {
  const row = memesNode('div', { className: 'meme-row' });
  const ids = meme.files.map((f) => f.id);
  const play = memesButton(meme.files.every((f) => f.look === 'audio') ? 'Послушать' : 'Посмотреть', () => memesPlay(row, meme, play, volume.value / 100));
  const volume = memesNode('input', { type: 'range', min: String(MEMES_MIN_PERCENT), max: '100', step: '5', 'aria-label': `Громкость: ${title}` });
  volume.value = String(memesPercent(meme.gainDb));
  volume.oninput = () => { if (memesPlaying && memesPlaying.row === row) memesPlaying.setVolume(volume.value / 100); };
  volume.onchange = () => memesPost('gain', { files: ids, gainDb: memesGain(Number(volume.value)) });
  let choose = null;
  if (choices && choices.length) {
    choose = memesNode('select', { 'aria-label': `Награда для «${title}»` }, [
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
    ].filter(Boolean)),
    ...meme.files.map((f) => memesFileLine(f, loose)),
  );
  return row;
}

const memesRewardMeta = (r) => [`${r.cost} ${memesPlural(r.cost, 'балл', 'балла', 'баллов')}`, r.meme && r.meme.ms ? memesSeconds(r.meme.ms) : '', r.enabled ? '' : 'выключена в Twitch'].filter(Boolean).join(' · ');

function memesRender(view) {
  memesView = view;
  const { status } = view;
  const line = memesEl('memesStatus');
  line.replaceChildren(memesNode('span', { className: status.tone === 'busy' ? 'spinner' : `dot ${status.tone}` }), memesNode('span', { textContent: status.text }));

  const bound = view.rewards.filter((r) => r.meme);
  memesSync(memesEl('memesBoundList'), bound.map((r) => ({
    key: r.id,
    data: { title: r.title, meta: memesRewardMeta(r), meme: { ...r.meme, files: r.meme.files.map((f) => ({ ...f, reward: r.id })) } },
  })), memesRow);
  memesEl('memesBound').hidden = !bound.length;

  const choices = view.rewards.map((r) => ({ id: r.id, title: r.title, taken: Boolean(r.meme) })).sort((a, b) => a.taken - b.taken);
  memesSync(memesEl('memesLooseList'), view.loose.map((g) => ({
    key: g.files[0].id, data: { title: g.title, meta: [g.why, g.ms ? memesSeconds(g.ms) : ''].filter(Boolean).join(' · '), meme: g, choices, loose: true },
  })), memesRow);
  memesEl('memesLoose').hidden = !view.loose.length;

  const rest = view.rewards.filter((r) => !r.meme);
  memesEl('memesRestTitle').textContent = `Награды без мема: ${rest.length}`;
  memesSync(memesEl('memesRestList'), rest.map((r) => ({ key: r.id, data: r })), (r) => memesNode('div', { className: 'meme-row' }, [
    memesNode('div', { className: 'meme-line' }, [
      memesNode('div', { className: 'meme-name' }, [memesNode('b', { textContent: r.title }), memesNode('span', { className: 'row-meta', textContent: memesRewardMeta(r) })]),
      memesButton('Выбрать файл', () => memesPickOne({ reward: r.id })),
    ]),
  ]));
  memesEl('memesRest').hidden = !rest.length;
}

// --- Опрос ---

const memesOpen = () => uiState.section === 'memes' && !document.hidden;

async function memesPoll(force = false) {
  const wait = memesView && memesView.busy ? MEMES_BUSY_MS : MEMES_POLL_MS;
  if (!memesOpen() || memesPolling || (!force && Date.now() - memesPolledAt < wait)) return;
  memesPolling = true;
  memesPolledAt = Date.now();
  try {
    const res = await fetch('/api/memes');
    if (res.ok) memesRender(await res.json());
  } catch (e) { /* панель не ответила — об этом страница говорит сама */ } finally {
    memesPolling = false;
  }
}

{
  const drop = memesEl('memesDrop');
  // Мимо зоны браузер открыл бы сам файл вместо панели, поэтому в этом разделе ловим всю страницу.
  const over = (on) => (e) => {
    if (!memesOpen() || !e.dataTransfer || ![...e.dataTransfer.types].includes('Files')) return;
    e.preventDefault();
    drop.classList.toggle('is-over', on);
  };
  document.addEventListener('dragover', over(true));
  document.addEventListener('dragleave', (e) => { if (!e.relatedTarget) drop.classList.remove('is-over'); });
  document.addEventListener('drop', (e) => { over(false)(e); if (e.defaultPrevented) memesDropped(e.dataTransfer); });

  const picked = (input, target) => {
    memesUpload([...input.files].map((file) => ({ file, folder: (file.webkitRelativePath || '').split('/').slice(-2, -1)[0] || '' })), target);
    input.value = ''; // тот же файл можно выбрать ещё раз
  };
  memesEl('memesPickFiles').onclick = () => memesEl('memesFiles').click();
  memesEl('memesPickFolder').onclick = () => memesEl('memesFolder').click();
  memesEl('memesFiles').onchange = (e) => picked(e.target);
  memesEl('memesFolder').onchange = (e) => picked(e.target);
  memesEl('memesOne').onchange = (e) => { if (memesTarget) picked(e.target, memesTarget); };

  document.addEventListener('sectionchange', () => { if (memesOpen()) memesPoll(true); else if (memesPlaying) memesPlaying.stop(); });
  document.addEventListener('visibilitychange', () => memesPoll(true));
  setInterval(memesPoll, 500);
  memesPoll(true);
}
