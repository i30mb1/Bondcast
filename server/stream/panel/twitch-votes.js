// Голосование за баллы («Прогнозы» Twitch) из панели — своим входом, мимо телефона: начать, закончить приём, отдать баллы
// победителям или вернуть всем. Помнит всё Twitch: начатое на телефоне или на сайте видно и здесь.
const { createHelix } = require('./twitch-helix');
const { problem } = require('./rewards-rules');

const FRESH_MS = 3 * 1000; // пока страница открыта
const RESULT_MS = 8 * 1000; // итог видно столько же, сколько на телефоне
const MAX_TITLE = 45;
const MAX_OPTION = 25;
const MIN_OPTIONS = 2;
const MAX_OPTIONS = 10;
const MAX_SECONDS = 1800;
const SCOPE = 'channel:manage:predictions';
const LIVE = ['ACTIVE', 'LOCKED'];

const WORDS = {
  login: 'Войдите в Twitch заново',
  no_points: 'Баллы канала на Twitch выключены',
  busy: 'На Twitch уже идёт другое голосование',
  rejected: 'Twitch не пропустил текст — поменяйте слова',
  gone: 'Это голосование уже закончилось',
  offline: 'Twitch не отвечает — попробуйте ещё раз',
  bad: 'Twitch не принял голосование',
};

function whyRefused({ helix, words = '' }) {
  if (helix === 401) return 'login';
  if (helix === 404) return 'gone';
  if (helix !== 400 && helix !== 403) return 'offline';
  if (/partner|affiliate|points enabled/.test(words)) return 'no_points';
  if (/automod|moderation/.test(words)) return 'rejected';
  return /already/.test(words) ? 'busy' : 'bad';
}

const read = (v) => v && {
  id: v.id, title: v.title, status: v.status, winner: v.winning_outcome_id || null, startedAt: Date.parse(v.created_at), endsAt: Date.parse(v.created_at) + v.prediction_window * 1000,
  options: v.outcomes.map((o) => ({ id: o.id, title: o.title, points: o.channel_points || 0 })),
};

const length = (s) => [...s].length;
const text = (s) => (typeof s === 'string' ? s.trim() : '');

function readForm({ title, options, seconds }) {
  const question = text(title);
  const answers = (Array.isArray(options) ? options : []).map(text).filter(Boolean);
  if (!question || length(question) > MAX_TITLE) throw problem(`Вопрос — от 1 до ${MAX_TITLE} знаков`);
  if (answers.length < MIN_OPTIONS || answers.length > MAX_OPTIONS) throw problem(`Ответов — от ${MIN_OPTIONS} до ${MAX_OPTIONS}`);
  if (answers.some((a) => length(a) > MAX_OPTION)) throw problem(`Ответ — не длиннее ${MAX_OPTION} знаков`);
  if (new Set(answers.map((a) => a.toLowerCase())).size < answers.length) throw problem('Ответы должны отличаться');
  if (!Number.isInteger(seconds) || seconds < 1 || seconds > MAX_SECONDS) throw problem('Непонятно, сколько принимать баллы');
  return { title: question, options: answers, seconds };
}

function createVotes({ login, fetch, log, now = Date.now }) {
  const helix = createHelix({ login, fetch });
  let vote = null; // последнее у Twitch, даже законченное
  let owner = null; // чей канал
  let endedAt = -Infinity; // когда увидели, что закончилось
  let askedAt = -Infinity;
  let trouble = null;
  let loading = null;
  let edits = 0;
  let isBusy = false;

  const isLive = () => Boolean(vote && LIVE.includes(vote.status));

  function put(fresh) {
    if (isLive() && fresh && fresh.id === vote.id && !LIVE.includes(fresh.status)) endedAt = now();
    vote = fresh;
  }

  async function load() {
    const channel = login.channel();
    const before = edits;
    askedAt = now();
    try {
      const { data } = await helix('GET', 'predictions', [['first', '1']]);
      // пока ждали, нажали кнопку или вошли другим — ответ уже старый
      if (before !== edits || login.channel()?.id !== channel?.id) return;
      put(read(data[0]) || null);
      trouble = null;
    } catch (e) {
      trouble = whyRefused(e);
    }
  }
  const reload = () => { loading ||= load().finally(() => { loading = null; }); return loading; };

  function sameOwner() {
    const id = login.channel()?.id || null;
    if (id === owner) return;
    owner = id;
    vote = null;
    trouble = null;
    askedAt = endedAt = -Infinity;
    edits += 1;
  }

  // Страница спрашивает раз в пару секунд; сама панель без неё к Twitch не ходит.
  async function view() {
    sameOwner();
    const canVote = login.can(SCOPE);
    if (canVote && !isBusy && Math.abs(now() - askedAt) >= FRESH_MS) await reload();
    const isShown = isLive() || now() - endedAt < RESULT_MS;
    return { access: canVote ? 'ready' : login.channel() ? 'again' : 'out', vote: canVote && isShown ? vote : null, why: trouble && WORDS[trouble] };
  }

  // done(fresh) — дошла ли просьба, если Twitch не ответил или отказал.
  async function send(what, method, body, done) {
    sameOwner();
    if (!login.can(SCOPE)) throw problem(WORDS.login, 409);
    if (isBusy) throw problem('Подождите: Twitch ещё отвечает на прошлое нажатие', 409);
    isBusy = true;
    edits += 1;
    const mine = owner;
    try {
      const { data } = await helix(method, 'predictions', [], (id) => ({ broadcaster_id: id, ...body }));
      if (owner === mine) put(read(data[0]));
      log('info', `голосование: ${what} — готово`);
    } catch (e) {
      const why = whyRefused(e);
      edits += 1;
      if (loading) await loading; // ушёл раньше нас и ничего нового не скажет
      await reload();
      if (done()) return { ok: true };
      log('warn', `голосование: ${what} — ${why}`);
      throw problem(WORDS[why], 422);
    } finally {
      isBusy = false;
      edits += 1;
    }
    return { ok: true };
  }

  function open(form) {
    const { title, options, seconds } = readForm(form || {});
    return send('начать', 'POST', { title, outcomes: options.map((o) => ({ title: o })), prediction_window: seconds }, () => isLive() && vote.title === title);
  }

  async function end(status, id, winner) {
    sameOwner();
    if (!login.can(SCOPE)) throw problem(WORDS.login, 409);
    // панель только что запустили: о голосовании знает пока только Twitch
    if (!isLive() || vote.id !== id) await reload();
    if (!isLive() || vote.id !== id) throw problem(WORDS[trouble || 'gone'], 422);
    if (winner !== undefined && !vote.options.some((o) => o.id === winner)) throw problem(WORDS.bad);
    return send({ LOCKED: 'закончить приём', RESOLVED: 'отдать баллы', CANCELED: 'вернуть всем' }[status], 'PATCH', { id, status, ...(winner ? { winning_outcome_id: winner } : {}) },
      () => Boolean(vote) && (vote.id !== id || !isLive() || vote.status === status));
  }

  return { view, open, lock: ({ id }) => end('LOCKED', id), finish: ({ id, winner }) => end('RESOLVED', id, String(winner)), cancel: ({ id }) => end('CANCELED', id) };
}

// Маршруты страницы: после авторизации панели и проверки «своя ли страница» (own-page.js).
function mountVotes(app, votes) {
  app.get('/api/votes', async (req, res) => res.set('Cache-Control', 'no-store').json(await votes.view()));
  for (const name of ['open', 'lock', 'finish', 'cancel']) {
    app.post(`/api/votes/${name}`, async (req, res) => {
      if (!req.is('application/json')) return res.status(415).json({ error: 'непонятный запрос — обновите страницу панели' });
      try {
        return res.json(await votes[name](req.body));
      } catch (e) {
        return res.status(e.status || 500).json({ error: e.status ? e.message : 'Не получилось — обновите страницу' });
      }
    });
  }
}

module.exports = { createVotes, mountVotes, SCOPE };
