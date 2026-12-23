const { within } = require('./soon');

// Следит, чтобы части сервера работали. Остановленную запускает сама, но один раз: не помогло — решает человек.
// Остановленную человеком не трогает вовсе. Пересоздание по ярлыку выглядит так же, как остановка, поэтому сначала ждём.
const TICK_MS = 5 * 1000;
const WAIT_MS = 20 * 1000;
const PANEL_START_MS = 60 * 1000;
const RETRY_MS = 60 * 60 * 1000;
const STARTING_MS = 20 * 1000;
// Docker бывает и зависает: не ответил — это тоже ответ.
const INSPECT_MS = 5 * 1000;
const START_MS = 60 * 1000;

// inspect(name) — { found, running, state, startedAt, error } или { dockerError }.
function createKeeper({ names, inspect, start, memory, isUpdating = () => false, log = () => {}, now = Date.now }) {
  const bornAt = now();
  const parts = new Map(names.map((name) => [name, { name, info: null, downSince: 0, loopSince: 0, triedAt: 0, tryError: '' }]));
  let dockerFails = 0;
  let ticking = false;

  const humanStopped = (name) => Boolean((memory.get('stoppedByHuman') || {})[name]);
  function noteHuman(name, stopped) {
    const marks = { ...memory.get('stoppedByHuman') };
    delete marks[name];
    memory.set('stoppedByHuman', stopped ? { ...marks, [name]: now() } : marks);
  }

  async function check(part) {
    const info = await within(inspect(part.name), INSPECT_MS, 'Docker не ответил');
    const t = now();
    if (info.dockerError) return false;
    part.info = info;
    if (info.running && info.state !== 'restarting') {
      part.downSince = 0;
      part.loopSince = 0;
      // Запустили заново уже после остановки (ярлыком или иначе) — запрет снят.
      const mark = (memory.get('stoppedByHuman') || {})[part.name];
      if (mark && Date.parse(info.startedAt) > mark) noteHuman(part.name, false);
      return true;
    }
    if (info.state === 'restarting') {
      part.loopSince = part.loopSince || t;
      part.downSince = 0;
      return true;
    }
    part.loopSince = 0;
    part.downSince = part.downSince || t;
    const mayStart = info.found && !humanStopped(part.name) && !isUpdating()
      && t - part.downSince >= WAIT_MS && t - bornAt >= PANEL_START_MS
      && (!part.triedAt || t - part.triedAt > RETRY_MS);
    if (mayStart) {
      part.triedAt = t;
      part.tryError = '';
      log('info', `${part.name} остановлен — запускаю сам, один раз`);
      try {
        await within(start(part.name), START_MS, 'Docker не ответил');
      } catch (e) {
        part.tryError = e.message;
        log('warn', `${part.name} сам не запустился: ${e.message}`);
      }
    }
    return true;
  }

  async function tick() {
    if (ticking) return;
    ticking = true;
    try {
      const answers = await Promise.all([...parts.values()].map((part) => check(part).catch(() => false)));
      dockerFails = answers.some(Boolean) ? 0 : dockerFails + 1;
    } finally {
      ticking = false;
    }
  }

  // Что не работает прямо сейчас. Пара секунд простоя — ещё не поломка: так выглядит любой перезапуск.
  function view() {
    const t = now();
    const down = [...parts.values()].filter((p) => p.info && (p.downSince || (p.loopSince && t - p.loopSince > 30 * 1000)));
    return {
      docker: dockerFails < 2,
      down: down.filter((p) => !p.downSince || humanStopped(p.name) || t - p.downSince >= TICK_MS).map((p) => ({
        name: p.name,
        found: p.info.found,
        looping: Boolean(p.loopSince),
        human: humanStopped(p.name),
        starting: Boolean(p.triedAt && !p.tryError && t - p.triedAt < STARTING_MS),
        // Панель ещё выжидает перед своей попыткой: просить человека рано.
        willTry: p.info.found && !p.loopSince && !humanStopped(p.name) && !(p.triedAt && t - p.triedAt <= RETRY_MS),
        error: p.tryError || p.info.error || '',
      })),
    };
  }

  return { tick, view, noteHuman, TICK_MS };
}

module.exports = { createKeeper, TICK_MS, WAIT_MS, PANEL_START_MS, RETRY_MS };
