// Карточка «Сейчас»: что происходит с эфиром и что сделать. nowState() — чистая функция: факты → одно состояние, самое
// важное первым. createNow() собирает факты. Правила текста: коротко, без терминов, и не обещать того, чего панель не
// видит, — например, что картинку смотрят зрители: известно лишь, что OBS её отправляет.
const { outsideVerdict } = require('./public/outside-verdict');
const { obsTrouble, cameraTrouble, obsNote, createAway } = require('./now-obs');
const { createSoon, within } = require('./soon');

// Обрыв: до двух минут телефон обычно возвращается сам.
const SILENT_MS = 2 * 60 * 1000;
// Дольше — уже не обрыв, показываем обычное «жду телефон».
const GONE_MS = 10 * 60 * 1000;
const ENDED_MS = 30 * 60 * 1000;
// Конец эфира телефон присылает на пару секунд позже, чем пропадает поток. Пока не ясно, обрыв это или конец, не пугаем.
const SETTLE_MS = 8 * 1000;

const VIA = { WIFI: 'Wi-Fi', CELLULAR: 'сотовую', ETHERNET: 'кабель', RELAY: 'Bondlink' };
const GONE = { WIFI: 'Wi-Fi пропал', CELLULAR: 'Сотовая пропала', ETHERNET: 'Кабель отключился', RELAY: 'Bondlink пропал' };

const BUTTONS = {
  code: { action: 'show-code', label: 'Показать код' },
  install: { action: 'install', label: 'Нет приложения?' },
  start: { action: 'start-stream', label: 'Начать трансляцию' },
  stop: { action: 'stop-stream', label: 'Завершить трансляцию' },
  server: { action: 'start-server', label: 'Запустить' },
  outside: { action: 'show-outside', label: 'Показать, как' },
  result: { action: 'show-result', label: 'Как прошло' },
  logs: { action: 'show-logs', label: 'Открыть логи' },
};

// «1 ч 12 мин», «меньше минуты».
function duration(ms) {
  const min = Math.floor(ms / 60000);
  if (min < 1) return 'меньше минуты';
  return min < 60 ? `${min} мин` : `${Math.floor(min / 60)} ч ${min % 60} мин`;
}

const PORT_BUSY = /already allocated|address already in use|bind for|forbidden by its access permissions|excluded port/i;

function serverTrouble(f) {
  if (!f.docker) {
    return { id: 'docker', tone: 'bad', title: 'Docker не отвечает', text: 'Открой Docker Desktop, потом запусти ярлык «Запустить трансляцию»' };
  }
  const { down } = f;
  if (down.length) {
    const details = down.map((d) => `${d.name}: ${d.found ? (d.looping ? 'падает после запуска' : 'остановлен') : 'удалён'}${d.error ? ` — ${String(d.error).slice(0, 300)}` : ''}`);
    const base = { id: 'server', tone: 'bad', title: 'Сервер остановился', text: 'Телефон не сможет выйти в эфир', button: BUTTONS.server, details };
    if (down.some((d) => d.looping)) return { ...base, id: 'server-loop', text: 'Он падает сразу после запуска. Скачай логи и пришли их нам', button: BUTTONS.logs };
    if (down.some((d) => PORT_BUSY.test(d.error))) return { ...base, id: 'server-port', text: 'Его порт занят другой программой. Закрой её и нажми «Запустить»' };
    if (down.some((d) => d.starting || d.willTry)) return { ...base, id: 'server-starting', tone: 'wait', text: 'Запускаю сам, подожди немного', button: null };
    if (down.every((d) => d.human)) return { ...base, id: 'server-human', title: 'Сервер остановлен', text: 'Его остановили кнопкой. Телефон не сможет выйти в эфир' };
    return base;
  }
  if (f.serverSilent) {
    return { id: 'server-silent', tone: 'bad', title: 'Сервер не отвечает', text: 'Запусти ярлык «Запустить трансляцию» ещё раз' };
  }
  return null;
}

// «OBS отправляет на Twitch» — название берём из настроек OBS, а если его там нет, не выдумываем.
const sends = (obs) => (obs.service ? `OBS отправляет на ${obs.service}` : 'OBS отправляет трансляцию');

function liveState(f) {
  const { obs, camera, phone } = f;
  const cam = camera ? camera.state : 'unknown';
  if (!obs || obs.link === 'wait') return { id: 'live-wait', tone: 'wait', title: 'Телефон в эфире', text: 'Смотрю, что с OBS' };
  if (obs.link !== 'ok') return obsTrouble(f);
  if (obs.streaming && obs.reconnecting) {
    return { id: 'obs-reconnecting', tone: 'bad', title: `OBS потерял связь${obs.service ? ` с ${obs.service}` : ''}`, text: 'Он подключается сам. Проверь интернет на компьютере' };
  }
  const camTrouble = cameraTrouble(f, sends(obs));
  if (camTrouble) return camTrouble;
  if (!obs.streaming) {
    if (cam === 'ready' && camera.away && camera.scene) {
      return { id: 'not-streaming', tone: 'wait', title: 'Камера в OBS есть', text: `Она в сцене «${camera.scene}». Открой её и начинай`, button: BUTTONS.start };
    }
    return cam === 'ready'
      ? { id: 'not-streaming', tone: 'wait', title: 'Картинка в OBS есть', text: 'Зрители увидят её, когда начнёшь трансляцию', button: BUTTONS.start }
      : { id: 'not-streaming', tone: 'wait', title: 'Телефон в эфире, трансляция не начата', text: 'Проверь, что в OBS видно камеру, и начинай', button: BUTTONS.start };
  }
  const running = { text: `${sends(obs)} · {t}`, clock: { ms: obs.ms, as: 'min' } };
  if (phone && phone.fresh && phone.weak) return { id: 'weak', tone: 'wait', title: 'Связь слабая', text: 'Телефон сам снизил качество, делать ничего не надо' };
  if (phone && phone.fresh && phone.lost) {
    return { id: 'net-lost', tone: 'wait', title: `${GONE[phone.lost.gone]}, эфир идёт через ${VIA[phone.lost.via]}`, text: 'Делать ничего не надо' };
  }
  // На плохой связи телефон придерживает и свой рассказ о ней — тогда верим тому, что видит сервер.
  if (!(phone && phone.fresh) && f.srt) {
    return phone ? { id: 'weak', tone: 'wait', title: 'Связь слабая', text: 'Телефон сам подбирает качество, делать ничего не надо' } : {
      id: 'weak-app', tone: 'wait', title: 'Связь слабая',
      text: f.srt.suggestKbps ? `Поставь в приложении битрейт не выше ${(f.srt.suggestKbps / 1000).toFixed(1).replace('.', ',')}\u00a0Мбит/с` : 'Попробуй снизить битрейт в приложении',
    };
  }
  // VPN мешает только сотовой. Если телефон говорит, что она работает, тревожить незачем.
  const cellular = phone && phone.nets.find((n) => n.id === 'CELLULAR');
  if (f.outside && f.outside.vpnLater && !f.outside.behindVpn && !(cellular && cellular.up)) {
    return { id: 'live-vpn', tone: 'wait', title: 'Включился VPN', text: 'Сотовая может не доходить. Выключи VPN на время эфира' };
  }
  return { id: 'live', tone: 'ok', title: cam === 'ready' ? 'Ты в эфире' : 'Телефон в эфире, OBS отправляет', ...running };
}

function goneState(f) {
  const { gone, obs } = f;
  const sending = Boolean(obs && obs.link === 'ok' && obs.streaming);
  if (gone.finished) {
    if (gone.ms > ENDED_MS && !sending) return null;
    // Панель включили посреди эфира — сколько обрывов было до неё, не знаем и не выдумываем.
    const total = duration(gone.airMs) + (gone.breaks ? ` · обрывов: ${gone.breaks}` : gone.joined ? '' : ' · без обрывов');
    return sending
      ? { id: 'ended-sending', tone: 'wait', title: 'Эфир закончен, а OBS всё ещё в эфире', text: `${sends(obs)} · {t}`, clock: { ms: obs.ms, as: 'min' }, button: BUTTONS.stop }
      : { id: 'ended', tone: 'idle', title: 'Эфир закончен', text: total[0].toUpperCase() + total.slice(1), button: BUTTONS.result };
  }
  if (gone.ms > GONE_MS) return null;
  const cover = sending && f.placeholder ? '. OBS показывает заглушку' : '';
  // Приложение без рассказа о себе могло просто закончить: зрители не ждут — не пугаем.
  if (gone.ms >= SILENT_MS && (f.phone || sending)) {
    return { id: 'silent', tone: 'bad', title: 'Телефон молчит {t}', clock: { ms: gone.ms, as: 'min' }, text: `Проверь, есть ли на нём интернет${cover}`, button: BUTTONS.code };
  }
  // Телефон ничего о себе не рассказывает (Moblin, Larix) — обрыв от «сам выключил» не отличить.
  if (!f.phone || gone.ms < SETTLE_MS) {
    return { id: 'gone', tone: 'wait', title: 'Телефон отключился', text: `Если это обрыв, он вернётся сам, {t}${cover}`, clock: { ms: gone.ms, as: 'sec' } };
  }
  return { id: 'lost', tone: 'bad', title: 'Связь с телефоном пропала', text: `Он подключается сам, {t}${cover}`, clock: { ms: gone.ms, as: 'sec' } };
}

function idleState(f) {
  const { obs, outside, verdict } = f;
  // SRS только что замолчал: секунд десять ещё не ясно, перезапуск это или поломка.
  if (f.stale) return { id: 'checking', tone: 'wait', title: 'Проверяю связь с сервером', text: 'Пара секунд' };
  if (f.receiver === false) {
    return { id: 'receiver', tone: 'bad', title: 'Телефон не узнает этот сервер', text: 'Не отвечает приёмник данных. Запусти ярлык «Запустить трансляцию» ещё раз' };
  }
  if (f.address === 'none') return { id: 'no-address', tone: 'bad', title: 'Адрес компьютера неизвестен', text: 'Запусти ярлык «Запустить трансляцию» ещё раз' };
  if (obs && obs.link === 'ok' && obs.streaming) {
    return { id: 'obs-alone', tone: 'wait', title: 'OBS в эфире, а телефона нет', text: `${sends(obs)}. Чтобы добавить телефон, нажми в приложении «В эфир»`, button: BUTTONS.code };
  }
  if (!f.everPhone) return { id: 'first', tone: 'idle', title: 'Подключи телефон', text: 'Открой Bondcast и наведи на код', button: BUTTONS.install };
  if (outside) {
    if (outside.changed && !outside.phoneKnows) return { id: 'address-changed', tone: 'wait', title: 'Адрес дома сменился', text: 'Код уже новый, наведи телефон ещё раз', button: BUTTONS.code };
    if (outside.vpn && !outside.behindVpn) {
      return { id: 'vpn', tone: 'wait', title: 'Включён VPN', text: outside.vpnLater ? 'С улицы телефон может не дойти. Запусти ярлык «Запустить трансляцию» ещё раз' : 'С улицы телефон может не дойти. Выключи VPN и запусти ярлык «Запустить трансляцию»' };
    }
    if (outside.mobile && verdict.id !== 'proved') return { id: 'mobile', tone: 'wait', title: 'С улицы так не получится', text: 'Компьютер на мобильном интернете. Дома всё работает', button: BUTTONS.outside };
  }
  if (f.address === 'lan') return { id: 'home-only', tone: 'idle', title: 'Дома всё готово', text: 'Внешний адрес не нашёлся, с улицы пока нельзя', button: BUTTONS.code };
  if (verdict.id === 'tcp-only') return { id: 'tcp-only', tone: 'wait', title: 'Дома работает, на улице пока нет', text: verdict.text, button: BUTTONS.outside };
  if (verdict.id === 'closed') return { id: 'closed', tone: 'wait', title: 'Дома работает, на улице пока нет', text: 'Нужно один раз открыть дорогу на роутере', button: BUTTONS.outside };
  if (verdict.id === 'unsure') return { id: 'unsure', tone: 'idle', title: 'Дома всё готово', text: 'На улице — не уверен. Выйди в эфир без Wi-Fi, станет ясно', button: BUTTONS.code };
  if (verdict.id === 'unknown' || verdict.id === 'no-answer') return { id: 'unknown', tone: 'idle', title: 'Дома всё готово', text: 'С улицы ещё не проверено. Выйди в эфир без Wi-Fi, станет ясно', button: BUTTONS.code };
  return { id: 'ready', tone: 'ok', title: 'Готово, жду телефон', text: 'Нажми в приложении «В эфир»', button: BUTTONS.code };
}

// Цепочка «Телефон → Компьютер → OBS → Twitch»: ok, wait, bad или off (серая). note — то же словом, не одним цветом.
function chainOf(f, state) {
  const { obs, live, gone } = f;
  const mark = (value, note) => ({ state: value, note });
  const phone = live ? mark('ok', 'в эфире')
    : gone && gone.finished ? mark('off', 'закончил')
      : state.id === 'gone' ? mark('wait', 'отключился')
        : ['lost', 'silent'].includes(state.id) ? mark('bad', 'пропал') : mark('off', 'ждём');
  const serverBad = state.id === 'docker' || state.id === 'receiver' || state.id.startsWith('server');
  const computer = state.id === 'checking' ? mark('wait', 'проверяю') : !serverBad ? mark('ok', 'работает') : state.id === 'server-starting' ? mark('wait', 'запускаю') : mark('bad', 'не работает');
  const studio = mark(...obsNote(f, state.id));
  const on = obs && obs.link === 'ok';
  const site = on && obs.streaming ? (obs.reconnecting ? mark('bad', 'связь пропала') : mark('ok', 'OBS отправляет')) : mark(live && on ? 'wait' : 'off', on ? (live ? 'не начато' : 'не идёт') : '—');
  return [
    { id: 'phone', label: 'Телефон', ...phone },
    { id: 'computer', label: 'Компьютер', ...computer },
    { id: 'obs', label: 'OBS', ...studio },
    { id: 'site', label: (obs && obs.label) || 'Twitch', ...site },
  ];
}

function nowState(f) {
  const state = (f.live && liveState(f)) || serverTrouble(f) || (f.gone && goneState(f)) || idleState(f);
  return {
    button: null, details: [], clock: null, ...state,
    chain: chainOf(f, state),
    nets: f.live && f.phone && f.phone.fresh ? f.phone.nets : [],
  };
}

// --- OBS ------------------------------------------------------------------------------

// Из настроек трансляции берём только название. Рядом лежит ключ, поэтому сам ответ OBS дальше этой функции не идёт.
function serviceName(answer) {
  const settings = (answer && answer.streamServiceSettings) || {};
  const text = `${settings.service || ''} ${settings.server || ''}`.toLowerCase();
  for (const [part, name] of [['twitch', 'Twitch'], ['youtube', 'YouTube'], ['kick', 'Kick'], ['vk', 'VK Видео'], ['trovo', 'Trovo'], ['restream', 'Restream'], ['facebook', 'Facebook']]) {
    if (text.includes(part)) return name;
  }
  return null;
}

const OBS_POLL_MS = 4500;
// OBS не ответил — переспрашиваем скорее: «закрыт» говорим только после двух неудач подряд, но не позже десяти секунд.
const OBS_RETRY_MS = 1500;
const OBS_TIMEOUT_MS = 4000;
const SERVICE_MS = 60 * 1000;

function createObsWatch({ obsCall, lost = () => false, now = Date.now, timeoutMs = OBS_TIMEOUT_MS }) {
  let view = { link: 'wait' };
  let polledAt = 0;
  let fails = 0;
  let inFlight = null;
  let service = { name: null, at: 0 };

  async function poll() {
    try {
      const status = await within(obsCall('GetStreamStatus'), timeoutMs, 'OBS не ответил');
      if (now() - service.at > SERVICE_MS || !service.at) {
        const name = await within(obsCall('GetStreamServiceSettings'), timeoutMs, 'OBS не ответил').then(serviceName, () => service.name);
        service = { name, at: now() };
      }
      fails = 0;
      view = {
        link: 'ok', streaming: Boolean(status.outputActive), reconnecting: Boolean(status.outputReconnecting),
        ms: Number(status.outputDuration) || 0, service: service.name, label: service.name || 'Трансляция', at: now(),
      };
    } catch (e) {
      fails += 1;
      if (e && e.obsState === 'password') view = { link: 'password', label: view.label };
      else if (fails >= 2 || view.link === 'wait') view = fails >= 2 ? { link: 'none', label: view.label } : view;
    } finally {
      polledAt = now();
      inFlight = null;
    }
  }

  // Опрашиваем, только пока кто-то смотрит на карточку. force — сразу после нажатия.
  async function get({ force = false } = {}) {
    // Связь уже оборвалась, а мы ещё помним «открыт» — переспрашиваем сразу.
    const wait = fails ? OBS_RETRY_MS : view.link === 'ok' && lost() ? 0 : OBS_POLL_MS;
    if (!inFlight && (force || !polledAt || now() - polledAt >= wait)) inFlight = poll();
    if (inFlight) await Promise.race([inFlight, new Promise((r) => { setTimeout(r, 1000); })]);
    // Время трансляции идёт и между опросами.
    return view.link === 'ok' ? { ...view, ms: view.streaming ? view.ms + (now() - view.at) : 0 } : view;
  }

  return { get };
}

// --- Сбор фактов ------------------------------------------------------------------------

const CAMERA_POLL_MS = 4000;
const CAMERA_FAST_MS = 1500; // OBS подключается — человек смотрит на экран и ждёт
const START_CHECK_MS = 8 * 1000;
const JUST_UP_MS = 20 * 1000;

function createNow({
  air, keeper, feed, outside, memory, obsCall, startServer,
  receiver = async () => null, camera = async () => null, link = () => null, probes = () => ({}), srtHealth = () => null, placeholder = () => false,
  addresses = () => 'both', logger, now = Date.now, wait = (ms) => new Promise((r) => { setTimeout(r, ms); }),
}) {
  const obs = createObsWatch({ obsCall, now, lost: () => { const l = link(); return Boolean(l) && l.state !== 'ready'; } });
  let cam = { name: null }; // про какой эфир спрашиваем
  const outsideSoon = createSoon({ ask: () => outside.facts(), now, keepMs: 10 * 60 * 1000 });
  const receiverSoon = createSoon({ ask: () => receiver(), now });
  let starting = false;
  let downAt = -Infinity; // когда последний раз что-то из сервера лежало

  // Имя у эфиров одно и то же, поэтому вчерашний рассказ телефона за сегодняшний не принимаем.
  function saidOf(one) {
    const said = feed.view(one.name);
    return said && said.end > one.startedAt - 30000 ? said : null;
  }

  // Раз в пять секунд, смотрит кто-то на страницу или нет: части сервера и доказательство «с улицы» её не ждут.
  async function tick() {
    await keeper.tick();
    if (keeper.view().down.length) downAt = now();
    await feed.tick(air.names());
    for (const one of air.list()) {
      const said = saidOf(one);
      if (said && said.ended) air.finish(one.name);
    }
    if (air.names().length || feed.known()) memory.set('hadPhone', true);
  }

  // «OBS закрыт» и «не отвечает» скажет сама связь. Для карточки это не ответ про камеру — помним прошлый.
  const askCamera = async (name) => {
    const seen = await camera(name);
    return seen && ['none', 'ready'].includes(seen.state) ? seen : null;
  };

  async function cameraOf(name) {
    // Один пропущенный ответ не должен переключать карточку туда и обратно, поэтому прошлый живёт четыре опроса.
    if (cam.name !== name) cam = { name, ask: createSoon({ ask: () => askCamera(name), now, keepMs: 4 * CAMERA_POLL_MS }), away: createAway({ now }), at: -Infinity };
    const linkNow = link();
    const force = now() - cam.at >= (linkNow && linkNow.state !== 'ready' ? CAMERA_FAST_MS : CAMERA_POLL_MS);
    if (force) cam.at = now();
    return cam.away(await cam.ask({ force }), placeholder());
  }

  async function facts({ name, friend } = {}) {
    const current = air.pick({ name, friend });
    const live = current && !current.goneAt && air.fresh() ? { name: current.name } : null;
    const [obsView, outsideFacts, receiverOk] = await Promise.all([obs.get(), outsideSoon(), receiverSoon()]);
    // Лежащий контейнер — забота keeper: он пробует поднять его сам.
    const silentReceiver = Boolean(receiverOk && receiverOk.ok === false && receiverOk.local && receiverOk.local.running && receiverOk.local.published !== false);
    const said = current ? saidOf(current) : null;
    const gone = current && current.goneAt ? {
      name: current.name, ms: now() - current.goneAt, breaks: current.breaks, finished: current.finished, joined: current.joined,
      // Панель включили посреди эфира — начало знает сам телефон.
      airMs: current.goneAt - (current.joined && said ? Math.min(said.start, current.startedAt) : current.startedAt),
    } : null;
    const { udp = null, tcp = null } = probes();
    const service = keeper.view();
    if (service.down.length) downAt = now();
    // Только что подняли — видеосерверу нужно несколько секунд, пугать рано.
    const justUp = now() - downAt < JUST_UP_MS;
    return {
      ...service,
      serverSilent: service.docker && !service.down.length && !air.fresh() && (air.silentMs() === null || air.silentMs() > 15000) && uptime() > 20000 && !justUp,
      receiver: silentReceiver ? false : null,
      // Панель только включили — эфир, может, и идёт, но она о нём ещё не спросила.
      stale: !air.fresh() && (justUp || air.silentMs() === null || Boolean(current && !current.goneAt)),
      live,
      gone,
      phone: said,
      obs: obsView,
      link: link(),
      // Состояние камеры важно, только пока эфир идёт: до него добавлять нечего торопиться.
      camera: live ? await cameraOf(live.name) : null,
      placeholder: placeholder(),
      srt: live ? srtHealth(live.name) : null,
      everPhone: Boolean(memory.get('hadPhone')),
      outside: outsideFacts,
      address: addresses(outsideFacts),
      verdict: outsideVerdict({ udp, tcp, proof: outsideFacts && outsideFacts.proof }),
    };
  }

  const bornAt = now();
  const uptime = () => now() - bornAt;

  async function view(query) {
    const f = await facts(query);
    const name = (f.live && f.live.name) || (f.gone && f.gone.name) || null;
    return { ...nowState(f), stream: name };
  }

  const fail = (status, message) => Object.assign(new Error(message), { status });

  // Начать или закончить трансляцию — только по нажатию человека. Отвечаем, когда OBS и правда переключился.
  async function setStreaming(on) {
    if (starting) throw fail(409, 'Уже выполняю, подожди');
    starting = true;
    try {
      let status;
      try {
        status = await obsCall('GetStreamStatus');
      } catch (e) {
        throw fail(502, 'OBS не отвечает');
      }
      if (Boolean(status.outputActive) === on) return { ok: true, message: on ? 'Трансляция уже идёт' : 'Трансляция уже закончена' };
      try {
        await obsCall(on ? 'StartStream' : 'StopStream');
      } catch (e) {
        throw fail(502, on ? 'OBS не начал трансляцию' : 'OBS не закончил трансляцию');
      }
      logger.log('panel', 'info', on ? 'трансляция в OBS: начата кнопкой в панели' : 'трансляция в OBS: закончена кнопкой в панели');
      for (let spent = 0; spent < START_CHECK_MS; spent += 1000) {
        await wait(1000);
        status = await obsCall('GetStreamStatus').catch(() => status);
        if (Boolean(status.outputActive) === on) {
          await obs.get({ force: true });
          return { ok: true, message: on ? 'Трансляция началась' : 'Трансляция закончена' };
        }
      }
      // OBS принимает команду и без аккаунта, а ошибку показывает своим окном.
      throw fail(502, on ? 'OBS не начал трансляцию. Посмотри в нём: возможно, не подключён аккаунт' : 'OBS ещё не закончил. Посмотри в нём');
    } finally {
      starting = false;
    }
  }

  // Слова самого Docker — в логах и под «Подробнее», человеку они ничего не скажут.
  const sayStart = (message) => (PORT_BUSY.test(message) ? 'Порт занят другой программой. Закрой её и нажми ещё раз'
    : /[a-z]{4,}/i.test(message) ? 'Не запустилось. Перезапусти Docker Desktop и нажми ещё раз' : message);

  async function startDown() {
    const errors = [];
    for (const part of keeper.view().down) {
      try {
        await startServer(part.name, part.found);
      } catch (e) {
        logger.log('panel', 'error', `запуск ${part.name}: ${e.message}`);
        errors.push(e.message);
      }
    }
    await keeper.tick();
    if (errors.length) throw fail(500, sayStart(errors[0]));
    return { ok: true, message: 'Запускаю' };
  }

  // Человек открыл код — значит, сейчас телефон узнает новый адрес.
  async function codeShown() {
    outside.notePhoneKnows((await outside.address()).address);
    return { ok: true };
  }

  function mount(app) {
    const reply = (run) => async (req, res) => {
      try {
        res.set('Cache-Control', 'no-store');
        res.json(await run(req));
      } catch (e) {
        res.status(e.status || 500).json({ ok: false, message: e.message });
      }
    };
    app.get('/api/now', reply((req) => view({ name: String(req.query.name || ''), friend: String(req.query.friend || '') })));
    app.get('/api/outside', reply(async () => {
      const { changed, vpn, vpnLater, behindVpn, mobile, isp, proof, phoneKnows } = await outside.facts();
      return { changed, vpn, vpnLater, behindVpn, mobile, isp, proof, phoneKnows };
    }));
    app.post('/api/now/stream', reply((req) => {
      const { on } = req.body || {};
      if (typeof on !== 'boolean') throw fail(400, 'Непонятный запрос — обнови страницу панели');
      return setStreaming(on);
    }));
    app.post('/api/now/start-server', reply(startDown));
    app.post('/api/now/code-shown', reply(codeShown));
  }

  return { tick, facts, view, setStreaming, startDown, codeShown, mount };
}

module.exports = { PORT_BUSY, nowState, createNow, createObsWatch, serviceName, duration };
