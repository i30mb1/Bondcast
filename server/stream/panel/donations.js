// Донаты (docs/donations.md, «Панель»): играет и хранит их телефон, здесь — его последний рассказ и просьбы к нему. Рассказ
// живёт только в памяти: имён, сумм и сообщений нет ни на диске, ни в журнале.
const { createPhoneLine, TIMES: LINE_TIMES } = require('./phone-line');
const { mountPhoneRemote } = require('./phone-remote');
const { problem } = require('./rewards-rules');

const TIMES = { ...LINE_TIMES, fresh: 3 * 1000, command: 10 * 1000, page: 5 * 1000, tick: 1000 };
const LABEL = 'v1-panel-donations';
const MAX_PHONES = 10;
const NO_PHONE = 'Телефон не на связи. Открой на нём Bondcast';
const NO_ANSWER = 'Не дошло до телефона. Попробуй ещё раз';
const NO_RESULT = 'Телефон не ответил, но мог успеть. Проверь, прежде чем повторять';
const REFUSALS = { gone: 'Этого доната на телефоне уже нет' };
const NOT_DONE = 'На телефоне не получилось. Попробуй ещё раз';
const WORDS = { replay: 'повторить', skip: 'пропустить', set: 'настройки' };

const isFlag = (b) => typeof b === 'boolean';
const isShare = (n) => Number.isFinite(n) && n >= 0 && n <= 1;
// Где на кадре карточка: доли свободного места, одно на донаты и сообщения за баллы.
const isPlace = (p) => p !== null && typeof p === 'object' && Object.keys(p).sort().join() === 'x,y' && isShare(p.x) && isShare(p.y);
const FIELDS = { enabled: isFlag, voice: isFlag, volume: (n) => Number.isInteger(n) && n >= 0 && n <= 100, place: isPlace };

function createDonations({ logger, now = Date.now, times: given = {} }) {
  const times = { ...TIMES, ...given };
  const phones = new Map(); // телефон -> { device, air, at, version, snapshot, wanted, knowsOpen }
  let mainId = null;
  let pageAt = -Infinity; // когда страница спрашивала последний раз

  // Раздел открыт — телефон рассказывает сразу, иначе в эфире бережёт сеть.
  const isOpen = () => now() - pageAt < times.page;

  // wanted — версия, о которой телефон сказал последней: снимка нет или он старый — ответим сразу, и телефон пришлёт свой.
  const line = createPhoneLine({
    now, times, owner: (c) => c.device,
    hasNews(device) {
      const p = phones.get(device);
      return p.version !== p.wanted || (isOpen() && !p.knowsOpen);
    },
    answer(device, commands) {
      const p = phones.get(device);
      p.knowsOpen = isOpen();
      return { state: 'ready', known: p.version, isOpen: p.knowsOpen, commands };
    },
    left: (device) => { phones.get(device).at = now(); },
  });
  const timer = setInterval(line.wake, times.tick);
  timer.unref();

  const isSeen = (p, ms) => line.isWaiting(p.device) || now() - p.at < ms;
  const isAlive = (p) => isSeen(p, times.alive);

  // Кто на связи, лучше — тот, что в эфире. Прежнего без причины не меняем: два телефона спрашивают по очереди. Но приложение,
  // открытое заново, для нас другой телефон, а прежний ещё числится на связи — поэтому важнее, кто спрашивал только что.
  function main() {
    const all = [...phones.values()].filter((p) => p.snapshot).sort((a, b) => b.at - a.at);
    const alive = all.filter(isAlive);
    const onAir = alive.filter((p) => p.air);
    const list = [onAir, alive.filter((p) => isSeen(p, times.fresh)), alive, all].find((some) => some.length) || [];
    const chosen = list.find((p) => p.device === mainId) || list[0] || null;
    mainId = chosen && chosen.device;
    return chosen;
  }

  function poll({ device, air, version, snapshot, results }) {
    line.drop(device);
    const old = phones.get(device);
    phones.set(device, { ...(snapshot ? { snapshot, version } : { snapshot: old && old.snapshot, version: old ? old.version : null }), device, air, at: now(), wanted: version, knowsOpen: Boolean(old && old.knowsOpen) });
    if (phones.size > MAX_PHONES) {
      const oldest = [...phones.values()].filter((p) => !line.isWaiting(p.device) && p.device !== device).sort((a, b) => a.at - b.at)[0];
      if (oldest) phones.delete(oldest.device);
    }
    line.finish(results);
    return line.wait(device);
  }

  function ask(body) {
    const phone = main();
    if (!phone || !isAlive(phone)) throw problem(NO_PHONE, 409);
    return new Promise((resolve, reject) => {
      line.add({ body, device: phone.device, ms: times.command, done(result, _, wasSent) {
        const isDone = Boolean(result && result.ok);
        logger.log('panel', isDone ? 'info' : 'warn', `донаты: ${WORDS[body.do]} — ${isDone ? 'готово' : result ? `отказ: ${result.code}` : 'телефон не ответил'}`);
        if (isDone) resolve({ ok: true });
        else reject(result ? problem(REFUSALS[result.code] || NOT_DONE, 422) : problem(wasSent ? NO_RESULT : NO_ANSWER, 504));
      } });
    });
  }

  const about = (what) => ({ id }) => {
    if (!Number.isSafeInteger(id)) throw problem('Непонятно, какой донат');
    return ask({ do: what, donation: id });
  };

  function set(raw) {
    const fields = Object.fromEntries(Object.keys(FIELDS).filter((name) => raw[name] !== undefined).map((name) => [name, raw[name]]));
    const names = Object.keys(fields);
    if (!names.length || !names.every((name) => FIELDS[name](fields[name]))) throw problem('Непонятно, что поменять');
    return ask({ do: 'set', ...fields });
  }

  function view() {
    pageAt = now();
    const phone = main();
    if (!phone) return { phone: { isOnline: false, at: null }, login: null, donations: [] };
    return { phone: { isOnline: isAlive(phone), at: phone.at }, ...phone.snapshot };
  }

  return {
    poll, view, replay: about('replay'), skip: about('skip'), set,
    close() { clearInterval(timer); line.close(); },
  };
}

const isTold = (b) => b && typeof b.device === 'string' && typeof b.version === 'string' && Array.isArray(b.results)
  && (b.snapshot === null || (b.snapshot && Array.isArray(b.snapshot.donations)));

// До авторизации панели: рассказ телефона приносит контейнер telemetry.
const mountDonationsRemote = (app, { donations, getPassword }) => mountPhoneRemote(app, {
  path: '/api/donations/remote', label: LABEL, isTold, getPassword, poll: donations.poll,
});

// Маршруты страницы: после авторизации панели и own-page.js.
function mountDonations(app, donations) {
  app.get('/api/donations', (req, res) => res.set('Cache-Control', 'no-store').json(donations.view()));
  for (const what of ['replay', 'skip', 'set']) {
    app.post(`/api/donations/${what}`, async (req, res) => {
      if (!req.is('application/json')) return res.status(415).json({ error: 'Непонятный запрос — обнови страницу панели' });
      try {
        return res.json(await donations[what](req.body));
      } catch (e) {
        return res.status(e.status || 500).json({ error: e.status ? e.message : NOT_DONE });
      }
    });
  }
}

module.exports = { createDonations, mountDonations, mountDonationsRemote, LABEL };
