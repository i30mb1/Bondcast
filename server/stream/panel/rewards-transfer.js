// Перенос старой награды в Bondcast (docs/memes.md, «Перенос старой награды»): старую удаляет стример на сайте Twitch, такую же
// создаёт телефон, мем переезжает на неё. Каждый шаг сначала пишется на диск, потом делается: после перезапуска панель
// выдаёт ту же команду с тем же id, и второй награды не появляется.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { MAX_REWARDS, NO_PHONE, FIELDS, readFields, refusal, problem } = require('./rewards-rules');
const { imageType } = require('./rewards-image');

const TIMES = {
  reload: 5 * 1000,
  reloadLimit: 20 * 1000,
  opened: 12 * 1000, // страница спрашивала недавно — раздел открыт
  pause: 5 * 1000,
  help: 60 * 1000,
  keep: 7 * 24 * 60 * 60 * 1000, // законченный перенос держим ради картинки: её на Twitch ставят руками
};
const ID_RE = /^[\w-]{1,64}$/; // id становится именем файла картинки
const FINAL = ['rejected', 'bad', 'not_ours', 'gone']; // повтор ничего не изменит, нужен человек

function createTransfers({ dir, files, log, now, times, phones, memes, fetchImage }) {
  // { id: он же id старой награды, channel, old: награда целиком, fields, phase: waiting | creating | enabling | done,
  //   from: id наград, с которых едет мем,
  //   newId, command: { id, body } | null, help: код | null, hasImage, doneAt }
  let transfers = [];
  const pauses = new Map(); // перенос -> { failedAt, nextAt, tries }; после перезапуска пробуем сразу
  let openedAt = -Infinity;
  let reloadedAt = -Infinity;
  let isReloading = false;

  const imagePath = (id) => path.join(dir, 'images', `${id}.png`);
  const active = () => transfers.filter((t) => t.phase !== 'done');
  const byId = (id) => transfers.find((t) => t.id === id);

  // Диск — первым: не записалось — шага не было.
  function store(next) {
    files.write('transfers.json', next);
    transfers = next;
    memes.hold(active().flatMap((t) => [...t.from, t.newId]).filter(Boolean));
  }
  const change = (id, patch) => store(transfers.map((t) => (t.id === id ? { ...t, ...patch } : t)));

  function open() {
    fs.mkdirSync(path.join(dir, 'images'), { recursive: true });
    store(files.read('transfers.json') || []);
    if (fs.existsSync(path.join(dir, 'transfers.json.broken'))) return; // список испорчен — картинки ещё пригодятся человеку
    for (const name of fs.readdirSync(path.join(dir, 'images'))) if (!byId(name.replace(/\.png$/, ''))) fs.rmSync(path.join(dir, 'images', name), { force: true });
  }

  // Повторять можно сколько угодно.
  function settle(t) {
    memes.addReward({ id: t.newId, title: t.fields.title, cost: t.fields.cost, enabled: false });
    memes.moveReward(t.from, t.newId);
  }

  // --- Шаги ---

  function step() {
    const old = transfers.filter((t) => t.phase === 'done' && now() - t.doneAt > times.keep);
    if (old.length) {
      store(transfers.filter((t) => !old.includes(t)));
      for (const t of old) fs.rmSync(imagePath(t.id), { force: true });
    }
    for (const t of active()) if (t.phase !== 'waiting' && !t.help && !t.command) guard(() => go(t));
    for (const t of active()) {
      if (t.command && !phones.has(t.command.id)) phones.add({ ...t.command, channel: t.channel, done: (result) => take(t.id, t.command.id, result) });
    }
    reload();
  }

  function go(t) {
    const pause = pauses.get(t.id);
    if (pause && pause.nextAt > now()) return;
    if (t.phase === 'enabling') settle(t);
    if (t.phase === 'enabling' && !t.old.enabled) {
      finish(t, null);
      return;
    }
    // читать вслух без текста нечего, а у старой его могли и не просить
    const input = t.fields.input || t.from.some(memes.isSpoken);
    const body = t.phase === 'creating' ? { do: 'create', ...t.fields, input, enabled: false } : { do: 'update', reward: t.newId, enabled: true };
    change(t.id, { command: { id: crypto.randomBytes(16).toString('hex'), body } });
  }

  // Список, который телефон перечитал по нашей просьбе; null — не вышло. Прежнему верить нельзя: он мог быть давним, и
  // пропавшая из него награда ещё не удалена, а оставшаяся — уже удалена.
  const freshList = (channel) => new Promise((resolve) => {
    phones.add({ body: { do: 'reload' }, channel, ms: times.reloadLimit, done: (result, list) => resolve(result && result.ok ? list : null) });
  });

  function reload() {
    const phone = phones.main();
    const waiting = phone && phones.isAlive(phone) && phone.access === 'ready' && phone.channel
      ? active().filter((t) => t.phase === 'waiting' && t.channel === phone.channel.id) : [];
    if (!waiting.length || isReloading || now() - reloadedAt < times.reload) return;
    const isMissing = (t) => phone.list && phone.list.channel === t.channel && !phone.list.rewards.some((r) => r.id === t.id);
    if (now() - openedAt > times.opened && !waiting.some(isMissing)) return;
    isReloading = true;
    reloadedAt = now();
    freshList(phone.channel.id).then((list) => {
      isReloading = false;
      if (!list) return;
      // только переносы, начатые до просьбы
      const gone = active().filter((t) => t.phase === 'waiting' && waiting.some((w) => w.id === t.id) && t.channel === list.channel && !list.rewards.some((r) => r.id === t.id));
      if (gone.length) guard(() => { for (const t of gone) begin(t); step(); });
    });
  }

  function begin(t) {
    change(t.id, { phase: 'creating' });
    log('info', 'перенос: старой награды больше нет, создаю новую');
  }

  // Полный диск не должен ронять панель: шаг не записан, значит, следующий тик его повторит.
  function guard(run) {
    try {
      run();
    } catch (e) {
      log('error', `перенос: ${e.message}`);
    }
  }

  function take(id, command, result) {
    guard(() => {
      const t = byId(id);
      if (!t || !t.command || t.command.id !== command) return;
      if (!result.ok) fail(t, result.code);
      else if (t.phase === 'enabling') finish(t, result.reward);
      else if (result.reward) created(t, result.reward);
      else fail(t, 'twitch');
      step();
    });
  }

  function created(t, reward) {
    pauses.delete(t.id);
    change(t.id, { phase: 'enabling', newId: reward.id, command: null });
    phones.putReward(t.channel, reward);
  }

  function finish(t, reward) {
    pauses.delete(t.id);
    change(t.id, { phase: 'done', command: null, doneAt: now() });
    if (reward) {
      phones.putReward(t.channel, reward);
      memes.addReward(reward);
    }
    log('info', 'перенос закончен');
  }

  function fail(t, code) {
    const pause = pauses.get(t.id) || { failedAt: now(), tries: 0 };
    log('warn', `перенос: ${t.phase === 'creating' ? 'награда не создалась' : 'награда не включилась'}: ${code}`);
    // Новую успели удалить: мем поедет с неё на следующую.
    const lost = t.phase === 'enabling' && code === 'gone' ? { phase: 'creating', from: [...t.from, t.newId], newId: null } : {};
    if (FINAL.includes(code) || now() - pause.failedAt >= times.help) {
      pauses.delete(t.id);
      change(t.id, { ...lost, command: null, help: code });
      return;
    }
    change(t.id, { command: null });
    pauses.set(t.id, { failedAt: pause.failedAt, tries: pause.tries + 1, nextAt: now() + times.pause * Math.min(4, 2 ** pause.tries) });
  }

  // --- Действия человека ---

  function pick(ids) {
    if (!Array.isArray(ids) || !ids.length || ids.length > MAX_REWARDS || new Set(ids).size !== ids.length) throw problem('Выберите награды для переноса');
    const { list } = phones.need();
    return ids.map((id) => {
      const old = list.rewards.find((r) => r.id === id);
      if (!old || !ID_RE.test(id)) throw problem(refusal('gone'), 422);
      if (old.managed) throw problem(`«${old.title}» уже создана в Bondcast`, 422);
      const fields = readFields(old);
      if (Object.keys(FIELDS).some((name) => fields[name] === undefined)) throw problem(`Не получилось сохранить настройки «${old.title}» — перенос не начат`, 422);
      return { id, channel: list.channel, old, fields, phase: 'waiting', from: [id], newId: null, command: null, help: null, hasImage: false, doneAt: null };
    });
  }

  async function start(ids) {
    const images = new Map(await Promise.all(pick(ids).map(async ({ id, old }) => [id, old.image ? await fetchImage(old.image) : null])));
    // Пока качали картинки, награду могли поменять, а кнопку — нажать второй раз.
    const fresh = pick(ids).filter(({ id }) => !active().some((t) => t.id === id));
    if (!fresh.length) return;
    for (const t of fresh) {
      try {
        const data = images.get(t.id);
        if (data) fs.writeFileSync(imagePath(t.id), data);
        t.hasImage = Boolean(data);
      } catch (e) {
        log('warn', `картинка награды не сохранилась: ${e.message}`);
      }
    }
    store([...transfers.filter((t) => !fresh.some((f) => f.id === t.id)), ...fresh]);
    log('info', `перенос начат, наград: ${fresh.length}`);
    guard(step);
  }

  function need(id) {
    const t = byId(id);
    if (!t) throw problem('Такого переноса уже нет — обновите страницу', 404);
    return t;
  }

  // Список — от последнего телефона этого канала; может быть и давним, если телефон выключен.
  function isOldThere(t) {
    const phone = phones.main();
    return !t.newId && Boolean(phone && phone.list && phone.list.channel === t.channel && phone.list.rewards.some((r) => r.id === t.id));
  }

  async function cancel(id) {
    const asked = need(id);
    if (asked.phase === 'done') throw problem('Перенос уже закончен', 422);
    phones.need();
    const list = isOldThere(asked) ? await freshList(asked.channel) : { rewards: [] };
    if (!list) throw problem('Twitch не ответил вовремя — попробуйте ещё раз', 504);
    if (!list.rewards.some((r) => r.id === id)) throw problem('Старой награды уже нет: без переноса пропадут её настройки', 422);
    const t = need(id); // пока ждали, перенос мог сделать шаг
    store(transfers.filter((x) => x !== t));
    if (t.command) phones.drop(t.command.id);
    pauses.delete(id);
    fs.rmSync(imagePath(id), { force: true });
  }

  function retry(id, title) {
    const t = need(id);
    const fields = title === undefined ? {} : readFields({ title });
    if (!t.help) return;
    pauses.delete(id);
    change(id, { help: null, ...(t.phase === 'creating' ? { fields: { ...t.fields, ...fields } } : {}) });
    guard(step);
  }

  function image(id) {
    const t = byId(id);
    if (!t || !t.hasImage) return null;
    try {
      const data = fs.readFileSync(imagePath(id));
      return { data, type: imageType(data) };
    } catch (e) {
      return null;
    }
  }

  // --- Страница ---

  function why(t, phone) {
    if (t.phase === 'done') return null;
    if (t.help) return t.help === 'gone' ? 'Новую награду удалили на Twitch — нажмите «Повторить», и она появится снова' : refusal(t.help);
    if (!phone || !phones.isAlive(phone)) return NO_PHONE;
    if (phone.access !== 'ready' || !phone.channel) return refusal('login');
    return phone.channel.id === t.channel ? null : 'Сейчас подключён другой канал Twitch — вернитесь в прежний';
  }

  function view() {
    const phone = phones.main();
    return transfers.map((t) => ({
      id: t.id,
      title: t.fields.title,
      step: t.help ? 'needs_help' : { waiting: 'waiting_delete', creating: 'creating', enabling: 'creating', done: 'done' }[t.phase],
      why: why(t, phone),
      hasImage: t.hasImage,
      left: isOldThere(t),
    }));
  }

  return {
    open, step: () => guard(step), start, cancel, retry, image, view, opened: () => { openedAt = now(); },
  };
}

module.exports = { createTransfers, TIMES };
