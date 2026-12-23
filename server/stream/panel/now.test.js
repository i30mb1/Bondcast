// Карточка «Сейчас»: каждое состояние, порядок важности, границы между ними и то, чего в ответе быть не должно.
const test = require('node:test');
const assert = require('node:assert/strict');
const { nowState, createNow, createObsWatch, serviceName, duration } = require('./now');
const { createAir } = require('./air');

const OBS = { link: 'ok', streaming: true, reconnecting: false, ms: 23 * 60000, service: 'Twitch', label: 'Twitch' };
const PHONE = { fresh: true, ended: false, weak: false, lost: null, nets: [{ id: 'WIFI', label: 'Wi-Fi', up: true, share: 70 }, { id: 'CELLULAR', label: 'Сотовая', up: true, share: 30 }] };
const OUTSIDE = { changed: false, phoneKnows: true, vpn: false, vpnLater: false, behindVpn: false, mobile: false };
const IDLE = {
  docker: true, down: [], serverSilent: false, stale: false, receiver: null, live: null, gone: null, phone: null, obs: { link: 'none' }, camera: null,
  placeholder: false, srt: null, everPhone: true, outside: OUTSIDE, address: 'both', verdict: { id: 'likely' },
};
const LIVE = { ...IDLE, live: { name: 'phone' }, phone: PHONE, obs: OBS, camera: { state: 'ready' } };
const GONE = { ...LIVE, live: null, camera: null, gone: { name: 'phone', ms: 12000, airMs: 72 * 60000, breaks: 2, finished: false } };
const down = (more) => [{ name: 'srs', found: true, looping: false, human: false, starting: false, willTry: false, error: '', ...more }];
const say = (base, more) => nowState({ ...base, ...more });
const links = (s) => s.chain.map((l) => l.state).join(' ');

// Имя состояния, заголовок, кнопка, цепочка.
const TABLE = [
  ['первый вход', say(IDLE, { everPhone: false }), 'first', 'Подключи телефон', 'install', 'off ok off off'],
  ['всё готово', say(IDLE), 'ready', 'Готово, жду телефон', 'show-code', 'off ok off off'],
  ['проверено эфиром', say(IDLE, { verdict: { id: 'proved' } }), 'ready', 'Готово, жду телефон', 'show-code', 'off ok off off'],
  ['с улицы не проверено', say(IDLE, { verdict: { id: 'unknown' } }), 'unknown', 'Дома всё готово', 'show-code', 'off ok off off'],
  ['проверочный сайт молчит', say(IDLE, { verdict: { id: 'no-answer' } }), 'unknown', 'Дома всё готово', 'show-code', 'off ok off off'],
  ['не уверен', say(IDLE, { verdict: { id: 'unsure' } }), 'unsure', 'Дома всё готово', 'show-code', 'off ok off off'],
  ['порт закрыт', say(IDLE, { verdict: { id: 'closed' } }), 'closed', 'Дома работает, на улице пока нет', 'show-outside', 'off ok off off'],
  ['открыт только TCP', say(IDLE, { verdict: { id: 'tcp-only', text: 'Поставь TCP и UDP' } }), 'tcp-only', 'Дома работает, на улице пока нет', 'show-outside', 'off ok off off'],
  ['внешнего адреса нет', say(IDLE, { address: 'lan' }), 'home-only', 'Дома всё готово', 'show-code', 'off ok off off'],
  ['адреса нет вовсе', say(IDLE, { address: 'none' }), 'no-address', 'Адрес компьютера неизвестен', null, 'off ok off off'],
  ['мобильный интернет', say(IDLE, { outside: { ...OUTSIDE, mobile: true } }), 'mobile', 'С улицы так не получится', 'show-outside', 'off ok off off'],
  ['адрес сменился', say(IDLE, { outside: { ...OUTSIDE, changed: true, phoneKnows: false } }), 'address-changed', 'Адрес дома сменился', 'show-code', 'off ok off off'],
  ['VPN', say(IDLE, { outside: { ...OUTSIDE, vpn: true, vpnLater: true } }), 'vpn', 'Включён VPN', null, 'off ok off off'],
  ['OBS без телефона', say(IDLE, { obs: OBS }), 'obs-alone', 'OBS в эфире, а телефона нет', 'show-code', 'off ok ok ok'],
  ['Docker молчит', say(IDLE, { docker: false }), 'docker', 'Docker не отвечает', null, 'off bad off off'],
  ['сервер поднимается сам', say(IDLE, { down: down({ willTry: true }) }), 'server-starting', 'Сервер остановился', null, 'off wait off off'],
  ['сервер не поднялся', say(IDLE, { down: down() }), 'server', 'Сервер остановился', 'start-server', 'off bad off off'],
  ['сервер остановил человек', say(IDLE, { down: down({ human: true }) }), 'server-human', 'Сервер остановлен', 'start-server', 'off bad off off'],
  ['сервер падает по кругу', say(IDLE, { down: down({ looping: true }) }), 'server-loop', 'Сервер остановился', 'show-logs', 'off bad off off'],
  ['порт занят', say(IDLE, { down: down({ error: 'Bind for 0.0.0.0:5000 failed: port is already allocated' }) }), 'server-port', 'Сервер остановился', 'start-server', 'off bad off off'],
  ['сервер запущен, но молчит', say(IDLE, { serverSilent: true }), 'server-silent', 'Сервер не отвечает', null, 'off bad off off'],
  ['приёмник молчит', say(IDLE, { receiver: false }), 'receiver', 'Телефон не узнает этот сервер', null, 'off bad off off'],
  ['сервер моргнул в эфире', say(IDLE, { stale: true }), 'checking', 'Проверяю связь с сервером', null, 'off wait off off'],
  ['OBS ещё не спросили', say(LIVE, { obs: { link: 'wait' } }), 'live-wait', 'Телефон в эфире', null, 'ok ok off off'],
  ['OBS закрыт', say(LIVE, { obs: { link: 'none' }, link: { state: 'closed', sure: true } }), 'obs-closed', 'Телефон в эфире, а OBS закрыт', 'launch-obs', 'ok ok bad off'],
  ['OBS молчит, почему — неизвестно', say(LIVE, { obs: { link: 'none' }, camera: null }), 'obs-silent', 'Телефон в эфире, а OBS не отвечает', 'launch-obs', 'ok ok bad off'],
  ['связь в OBS выключена', say(LIVE, { obs: { link: 'none' }, link: { state: 'disabled', sure: true } }), 'obs-refuses', 'OBS не пускает панель', 'launch-obs', 'ok ok bad off'],
  ['OBS просит пароль', say(LIVE, { obs: { link: 'password' }, camera: null }), 'obs-refuses', 'OBS не пускает панель', 'launch-obs', 'ok ok bad off'],
  ['OBS завис', say(LIVE, { obs: { link: 'none' }, link: { state: 'unknown', sure: false } }), 'obs-hung', 'Телефон в эфире, а OBS не отвечает', 'launch-obs', 'ok ok bad off'],
  ['OBS подключается', say(LIVE, { obs: { link: 'none' }, link: { state: 'closed', link: { step: 'opening', text: 'OBS запускается…' } } }), 'obs-linking', 'Подключаю OBS', null, 'ok ok wait off'],
  ['в камере старый адрес', say(LIVE, { camera: { state: 'none', reason: 'old_address' } }), 'camera-broken', 'Камера в OBS не покажет картинку', 'add-camera', 'ok ok wait ok'],
  ['камеры нет, открыта заставка', say(LIVE, { camera: { state: 'none', fallback: true } }), 'no-camera-cover', 'Осталось добавить камеру в OBS', null, 'ok ok wait ok'],
  ['камера скрыта', say(LIVE, { camera: { state: 'ready', here: true, hidden: true } }), 'camera-hidden', 'Камера в OBS скрыта', 'add-camera', 'ok ok wait ok'],
  ['открыта другая сцена', say(LIVE, { camera: { state: 'ready', away: true, scene: 'Прогулка' } }), 'camera-away', 'Камеры сейчас нет в кадре', null, 'ok ok wait ok'],
  ['камера в кадре, а картинки нет', say(LIVE, { camera: { state: 'ready', here: true, dark: true } }), 'camera-dark', 'Камера в OBS без картинки', null, 'ok ok wait ok'],
  ['вместо камеры заглушка', say(LIVE, { camera: { state: 'ready', cover: true }, placeholder: 'phone' }), 'camera-cover', 'Вместо камеры сейчас заглушка', null, 'ok ok wait ok'],
  ['заглушка ждёт чужой эфир', say(LIVE, { camera: { state: 'ready', cover: true }, placeholder: 'fr' }), 'camera-cover', 'Вместо камеры сейчас заглушка', null, 'ok ok wait ok'],
  ['камера в другой сцене, трансляции нет', say(LIVE, { obs: { ...OBS, streaming: false }, camera: { state: 'ready', away: true, scene: 'Прогулка' } }), 'not-streaming', 'Камера в OBS есть', 'start-stream', 'ok ok ok wait'],
  ['камеры нет', say(LIVE, { camera: { state: 'none' }, obs: { ...OBS, streaming: false } }), 'no-camera', 'Осталось добавить камеру в OBS', 'add-camera', 'ok ok wait wait'],
  ['трансляция не начата', say(LIVE, { obs: { ...OBS, streaming: false } }), 'not-streaming', 'Картинка в OBS есть', 'start-stream', 'ok ok ok wait'],
  ['то же, про камеру неизвестно', say(LIVE, { obs: { ...OBS, streaming: false }, camera: null }), 'not-streaming', 'Телефон в эфире, трансляция не начата', 'start-stream', 'ok ok ok wait'],
  ['OBS потерял Twitch', say(LIVE, { obs: { ...OBS, reconnecting: true } }), 'obs-reconnecting', 'OBS потерял связь с Twitch', null, 'ok ok ok bad'],
  ['всё идёт', say(LIVE), 'live', 'Ты в эфире', null, 'ok ok ok ok'],
  ['всё идёт, про камеру неизвестно', say(LIVE, { camera: null }), 'live', 'Телефон в эфире, OBS отправляет', null, 'ok ok ok ok'],
  ['связь слабая', say(LIVE, { phone: { ...PHONE, weak: true } }), 'weak', 'Связь слабая', null, 'ok ok ok ok'],
  ['слабая связь у Moblin', say(LIVE, { phone: null, srt: { state: 'limited', suggestKbps: 2200 } }), 'weak-app', 'Связь слабая', null, 'ok ok ok ok'],
  ['пропал Wi-Fi', say(LIVE, { phone: { ...PHONE, lost: { gone: 'WIFI', via: 'CELLULAR' } } }), 'net-lost', 'Wi-Fi пропал, эфир идёт через сотовую', null, 'ok ok ok ok'],
  ['VPN посреди эфира', say(LIVE, { phone: null, outside: { ...OUTSIDE, vpn: true, vpnLater: true } }), 'live-vpn', 'Включился VPN', null, 'ok ok ok ok'],
  ['обрыв', say(GONE), 'lost', 'Связь с телефоном пропала', null, 'bad ok ok ok'],
  ['отключился, о себе не рассказывал', say(GONE, { phone: null }), 'gone', 'Телефон отключился', null, 'wait ok ok ok'],
  ['молчит две минуты', say(GONE, { gone: { ...GONE.gone, ms: 120000 } }), 'silent', 'Телефон молчит {t}', 'show-code', 'bad ok ok ok'],
  ['эфир закончен', say(GONE, { gone: { ...GONE.gone, finished: true }, obs: { ...OBS, streaming: false } }), 'ended', 'Эфир закончен', 'show-result', 'off ok ok off'],
  ['закончен, а OBS в эфире', say(GONE, { gone: { ...GONE.gone, finished: true } }), 'ended-sending', 'Эфир закончен, а OBS всё ещё в эфире', 'stop-stream', 'off ok ok ok'],
];

for (const [name, state, id, title, action, chain] of TABLE) {
  test(`состояние: ${name}`, () => {
    assert.deepEqual([state.id, state.title, state.button && state.button.action, links(state)], [id, title, action, chain]);
    assert.ok(state.text && ['ok', 'wait', 'bad', 'idle'].includes(state.tone));
    // Простые слова: имён контейнеров, протоколов и номеров портов на виду быть не должно.
    assert.doesNotMatch(`${state.title} ${state.text} ${state.button ? state.button.label : ''}`, /srs|srtla|telemetry|(?<!TCP и )UDP|websocket|\b5000\b|контейнер|Новичок|Эксперт|undefined|null/i);
    assert.equal(state.text.includes('{t}') || state.title.includes('{t}'), Boolean(state.clock), 'часы и место под них — вместе');
  });
}

test('у каждого состояния свой текст', () => {
  const byId = new Map(TABLE.map(([, s]) => [`${s.id}|${s.title}|${s.text}`, s.id]));
  assert.equal(byId.size, TABLE.length - 2, 'совпадают только «готово» и «не проверено» — у них по две причины');
});

test('порядок: важное для зрителей раньше мелочей', () => {
  const messy = { phone: { ...PHONE, weak: true, lost: { gone: 'WIFI', via: 'CELLULAR' } }, outside: { ...OUTSIDE, vpn: true, vpnLater: true } };
  assert.equal(say(LIVE, { ...messy, obs: { link: 'none' } }).id, 'obs-silent');
  assert.equal(say(LIVE, { ...messy, camera: { state: 'none' } }).id, 'no-camera');
  assert.equal(say(LIVE, { ...messy, camera: { state: 'none' }, obs: { ...OBS, reconnecting: true } }).id, 'obs-reconnecting');
  assert.equal(say(LIVE, messy).id, 'weak');
  assert.equal(say(LIVE, { ...messy, phone: { ...PHONE, lost: messy.phone.lost } }).id, 'net-lost');
  // Эфир идёт — порт, адрес и приёмник подождут.
  assert.equal(say(LIVE, { verdict: { id: 'closed' }, receiver: false, down: down(), outside: { ...OUTSIDE, changed: true, phoneKnows: false } }).id, 'live');
  // Сервер лёг во время обрыва — причина в нём, а не в телефоне.
  assert.equal(say(GONE, { down: down() }).id, 'server');
  assert.equal(say(IDLE, { down: down(), everPhone: false, receiver: false }).id, 'server');
  assert.equal(say(IDLE, { everPhone: false, verdict: { id: 'closed' }, outside: { ...OUTSIDE, mobile: true } }).id, 'first');
  assert.equal(say(IDLE, { verdict: { id: 'closed' }, outside: { ...OUTSIDE, mobile: true } }).id, 'mobile');
  assert.equal(say(IDLE, { verdict: { id: 'proved' }, outside: { ...OUTSIDE, mobile: true } }).id, 'ready');
});

test('сотовая работает — включённый VPN не тревожит, приём мимо VPN — тоже', () => {
  const outside = { ...OUTSIDE, vpn: true, vpnLater: true };
  assert.equal(say(LIVE, { outside }).id, 'live');
  assert.equal(say(LIVE, { outside: { ...outside, behindVpn: true }, phone: null }).id, 'live');
  assert.equal(say(IDLE, { outside: { ...outside, behindVpn: true } }).id, 'ready');
});

test('про зрителей панель не выдумывает', () => {
  for (const [, state] of TABLE) {
    if (/зрител/i.test(state.text)) assert.ok(['obs-closed', 'not-streaming'].includes(state.id), state.id);
  }
  assert.equal(say(LIVE, { obs: { ...OBS, service: null, label: 'Трансляция' } }).text, 'OBS отправляет трансляцию · {t}');
  assert.match(say(LIVE, { camera: { state: 'none' } }).text, /без твоей камеры/);
  assert.match(say(GONE, { placeholder: true }).text, /OBS показывает заглушку/);
  assert.doesNotMatch(say(GONE, { placeholder: true, obs: { link: 'none' } }).text, /заглушк/);
});

test('границы обрыва: конец не пугает, две минуты, десять минут', () => {
  const at = (ms, more) => say(GONE, { gone: { ...GONE.gone, ms, ...more }, obs: { ...OBS, streaming: false } }).id;
  assert.equal(at(3000), 'gone', 'ещё не ясно, обрыв это или конец');
  assert.equal(at(8000), 'lost');
  assert.equal(at(119999), 'lost');
  assert.equal(at(120000), 'silent');
  assert.equal(at(600000), 'silent');
  assert.equal(at(600001), 'ready');
  assert.equal(at(29 * 60000, { finished: true }), 'ended');
  assert.equal(at(31 * 60000, { finished: true }), 'ready');
  assert.equal(say(GONE, { gone: { ...GONE.gone, finished: true }, obs: { link: 'none' } }).text, '1 ч 12 мин · обрывов: 2');
});

test('имена частей и ошибка Docker — только под «Подробнее»', () => {
  const state = say(IDLE, { down: down({ error: 'exec failed' }) });
  assert.deepEqual(state.details, ['srs: остановлен — exec failed']);
});

test('полоски сетей — только в живом эфире и по свежим данным', () => {
  assert.equal(say(LIVE).nets.length, 2);
  assert.equal(say(LIVE, { phone: { ...PHONE, fresh: false } }).nets.length, 0);
  assert.equal(say(GONE).nets.length, 0);
});

test('слова: длительность и название сервиса', () => {
  assert.deepEqual([duration(30000), duration(5 * 60000), duration(72 * 60000)], ['меньше минуты', '5 мин', '1 ч 12 мин']);
  const name = (settings) => serviceName({ streamServiceSettings: settings });
  assert.equal(name({ service: 'Twitch', key: 'live_SECRET' }), 'Twitch');
  assert.equal(name({ service: 'YouTube - RTMPS' }), 'YouTube');
  assert.equal(name({ server: 'rtmp://waw.contribute.live-video.net/app', key: 'live_SECRET' }), null);
  assert.equal(name({ server: 'rtmp://live.twitch.tv/app' }), 'Twitch');
  assert.equal(name(undefined), null);
});

// --- OBS: мигание и время ---------------------------------------------------------------

test('OBS: один промах не «закрыт», два — «закрыт» не позже десяти секунд', async () => {
  let time = 1000;
  let alive = true;
  const watch = createObsWatch({
    now: () => time,
    obsCall: async (type) => {
      if (!alive) throw new Error('connect ECONNREFUSED');
      return type === 'GetStreamStatus' ? { outputActive: true, outputDuration: 60000 } : { streamServiceSettings: { service: 'Twitch', key: 'live_SECRET' } };
    },
  });
  assert.equal((await watch.get()).link, 'ok');
  alive = false;
  const closedAt = time;
  const seen = [];
  while (seen[seen.length - 1] !== 'none') {
    time += 2500; // так часто спрашивает страница
    seen.push((await watch.get()).link);
  }
  assert.ok(seen.includes('ok'), 'после первого промаха ещё не говорим «закрыт»');
  assert.ok(time - closedAt <= 10000, `узнали через ${(time - closedAt) / 1000} с`);
  alive = true;
  time += 2500;
  const back = await watch.get();
  assert.deepEqual([back.link, back.service], ['ok', 'Twitch']);
  time += 1000;
  assert.equal((await watch.get()).ms, 61000, 'время идёт и между опросами');
});

test('OBS: пароль отличаем, зависший вызов не держит карточку', async () => {
  const locked = createObsWatch({ obsCall: async () => { throw Object.assign(new Error('OBS просит пароль'), { obsState: 'password' }); } });
  assert.equal((await locked.get()).link, 'password');
  const stuck = createObsWatch({ obsCall: () => new Promise(() => {}), timeoutMs: 50 });
  assert.equal((await stuck.get()).link, 'wait');
});

// --- Сбор и нажатия -----------------------------------------------------------------------

function setup({ active = false, starts = true, camera, status } = {}) {
  const env = { time: 1e6, active, calls: [], log: [], air: null, told: null, saved: {}, camera };
  env.air = createAir({ now: () => env.time });
  env.now = createNow({
    air: env.air,
    keeper: { tick: async () => {}, view: () => ({ docker: true, down: env.down || [] }) },
    feed: { tick: async () => {}, view: () => env.told, known: () => false },
    outside: { facts: async () => ({ ...OUTSIDE, address: '203.0.113.7', proof: null }), address: async () => ({ address: '203.0.113.7' }), notePhoneKnows: (ip) => { env.knows = ip; } },
    memory: { get: (k) => env.saved[k], set: (k, v) => { env.saved[k] = v; } },
    obsCall: async (type) => {
      env.calls.push(type);
      if (type === 'StartStream' && starts) env.active = true;
      if (type === 'StopStream') env.active = false;
      if (type === 'GetStreamStatus') { if (status) return status(); return { outputActive: env.active, outputDuration: 1000 }; }
      return type === 'GetStreamServiceSettings' ? { streamServiceSettings: { service: 'Twitch', server: 'auto', key: 'live_SECRET' } } : {};
    },
    startServer: async (name) => { env.calls.push(`start ${name}`); if (env.startError) throw new Error(env.startError); },
    placeholder: () => env.cover || false,
    camera: async (name) => { if (typeof env.camera === 'function') return env.camera(name); return env.camera || null; },
    logger: { log: (...a) => env.log.push(a.join(' ')) },
    now: () => env.time,
    wait: async () => {},
  });
  env.live = (...names) => env.air.note(names.map((name) => ({ name })));
  return env;
}

test('ключ трансляции не попадает ни в ответ, ни в лог', async () => {
  const env = setup({ active: true });
  env.live('phone');
  const view = await env.now.view({ name: 'phone' });
  await env.now.setStreaming(false);
  assert.equal(view.chain[3].label, 'Twitch');
  assert.ok(!JSON.stringify([view, env.log]).includes('SECRET'));
});

test('трансляция: начинает, отвечает по делу, второй раз не нажимает', async () => {
  const env = setup();
  assert.equal((await env.now.setStreaming(true)).message, 'Трансляция началась');
  assert.equal((await env.now.setStreaming(true)).message, 'Трансляция уже идёт');
  assert.equal(env.calls.filter((c) => c === 'StartStream').length, 1);
  assert.equal((await env.now.setStreaming(false)).message, 'Трансляция закончена');
  await assert.rejects(setup({ starts: false }).now.setStreaming(true), /не подключён аккаунт/);
  await assert.rejects(setup({ status: () => { throw new Error('x'); } }).now.setStreaming(true), /OBS не отвечает/);
  const twice = setup();
  const [first, second] = await Promise.allSettled([twice.now.setStreaming(true), twice.now.setStreaming(true)]);
  assert.deepEqual([first.status, second.status], ['fulfilled', 'rejected']);
});

test('просмотр карточки в OBS ничего не меняет', async () => {
  const env = setup();
  env.live('phone');
  await env.now.view({ name: 'phone' });
  assert.deepEqual([...new Set(env.calls)].sort(), ['GetStreamServiceSettings', 'GetStreamStatus']);
});

test('камера: ручки нет — живём без неё, один пропуск не мигает, до эфира не спрашиваем', async () => {
  const env = setup({ active: true, camera: { state: 'none' } });
  await env.now.view({ name: 'phone' });
  env.live('phone');
  const id = async () => { env.live('phone'); return (await env.now.view({ name: 'phone' })).id; };
  assert.equal(await id(), 'no-camera');
  env.camera = () => { throw new Error('таймаут'); };
  env.time += 5000;
  assert.equal(await id(), 'no-camera');
  env.time += 20000;
  assert.equal(await id(), 'live');
});

test('вчерашний рассказ телефона за сегодняшний не принимаем', async () => {
  const env = setup({ active: true });
  env.live('phone');
  env.told = { ended: true, end: env.time - 86400000, fresh: false, nets: [], weak: false, lost: null };
  env.time += 60000;
  env.live();
  env.time += 9000;
  await env.now.tick();
  assert.equal((await env.now.view({ name: 'phone' })).id, 'gone');
  // А сегодняшний «конец» принимаем.
  env.told = { ...env.told, end: env.time };
  await env.now.tick();
  assert.equal((await env.now.view({ name: 'phone' })).id, 'ended-sending');
});

test('видеосервер замолчал: сначала «проверяю», а не «жду телефон»', async () => {
  const env = setup();
  env.saved.hadPhone = true;
  env.live('phone');
  env.time += 9000;
  assert.equal((await env.now.view({ name: 'phone' })).id, 'checking');
  env.time += 21000;
  assert.equal((await env.now.view({ name: 'phone' })).id, 'server-silent');
});

test('сервер только что подняли: сначала «проверяю», а не «не отвечает»', async () => {
  const env = setup();
  env.saved.hadPhone = true;
  env.live();
  env.time += 60000;
  env.down = [{ name: 'srs', found: true, human: true }];
  const id = async () => (await env.now.view({ name: 'phone' })).id;
  assert.equal(await id(), 'server-human');
  env.down = [];
  env.time += 2000;
  assert.equal(await id(), 'checking');
  env.time += 20000;
  assert.equal(await id(), 'server-silent');
  env.live();
  assert.notEqual(await id(), 'server-silent');
});

test('кнопка «Запустить» и открытый код', async () => {
  const env = setup();
  env.down = [{ name: 'srs', found: true }, { name: 'srtla-rec', found: true }];
  await env.now.startDown();
  assert.deepEqual(env.calls, ['start srs', 'start srtla-rec']);
  env.startError = 'занято';
  await assert.rejects(env.now.startDown(), /занято/);
  env.startError = '(HTTP code 500) server error - driver failed';
  await assert.rejects(env.now.startDown(), /^Error: Не запустилось\. Перезапусти Docker Desktop/);
  await env.now.codeShown();
  assert.equal(env.knows, '203.0.113.7');
});

test('справка зависла — карточка отвечает сразу и помнит прежнее', async () => {
  const env = setup({ active: true, camera: { state: 'none' } });
  const view = async () => { env.live('phone'); return env.now.view({ name: 'phone' }); };
  await view();
  env.camera = () => new Promise(() => {});
  env.time += 5000;
  const from = Date.now();
  assert.equal((await view()).id, 'no-camera');
  assert.ok(Date.now() - from < 2000);
  env.time += 20000;
  assert.equal((await view()).id, 'live', 'слишком старое уже не повторяем');
});

test('сцену сменили на пару секунд — молчим; заглушку показал сам переключатель — тоже', async () => {
  const env = setup({ active: true, camera: { state: 'ready', here: true } });
  const id = async (ms) => { env.time += ms; env.live('phone'); return (await env.now.view({ name: 'phone' })).id; };
  assert.equal(await id(0), 'live');
  env.camera = { state: 'ready', here: false, scene: 'Прогулка' };
  assert.equal(await id(5000), 'live');
  assert.equal(await id(7000), 'camera-away');
  env.camera = { state: 'ready', here: true };
  assert.equal(await id(5000), 'live');
});

test('«Ты в эфире» — только с картинкой: чёрная камера и затянувшаяся заглушка видны', async () => {
  const env = setup({ active: true, camera: { state: 'ready', here: true, dark: true } });
  const id = async (ms) => { env.time += ms; env.live('phone'); return (await env.now.view({ name: 'phone' })).id; };
  assert.equal(await id(0), 'live');
  assert.equal(await id(6000), 'live', 'телефон только вышел в эфир — картинка ещё идёт');
  assert.equal(await id(5000), 'camera-dark');
  env.camera = { state: 'ready', here: true, dark: false };
  assert.equal(await id(5000), 'live');
  env.camera = { state: 'ready', here: false, scene: 'Прогулка' };
  env.cover = 'phone';
  assert.equal(await id(5000), 'live', 'переключатель вот-вот вернёт сцену');
  assert.equal(await id(7000), 'camera-cover');
  assert.match((await env.now.view({ name: 'phone' })).text, /вернётся сама/);
  env.cover = 'fr';
  assert.match((await env.now.view({ name: 'phone' })).text, /ждёт эфир «fr»/);
});

test('чужое приложение просто закончило эфир — через две минуты не пугаем, если зрители не ждут', () => {
  const gone = { ...GONE.gone, ms: 200000 };
  assert.equal(say(GONE, { phone: null, gone, obs: { ...OBS, streaming: false } }).id, 'gone');
  assert.equal(say(GONE, { phone: null, gone }).id, 'silent');
});

test('панель включили посреди эфира: длительность — по телефону, про обрывы не выдумываем', async () => {
  const env = setup();
  env.live('phone');
  env.told = { start: env.time - 3600000, end: env.time + 5000, ended: true, fresh: false, nets: [], weak: false, lost: null };
  env.time += 60000;
  env.live();
  await env.now.tick();
  assert.equal((await env.now.view({ name: 'phone' })).text, '1 ч 1 мин');
});

test('два телефона: свой пропал — говорим о нём, а смена имени за обрыв не сойдёт', () => {
  let time = 1e6;
  const air = createAir({ now: () => time });
  const note = (...names) => air.note(names.map((name) => ({ name })));
  const pick = () => air.pick({ name: 'phone', friend: 'fr' });
  note('phone', 'second', 'fr');
  assert.equal(pick().name, 'phone');
  time += 5000;
  note('second');
  assert.deepEqual([pick().name, Boolean(pick().goneAt)], ['phone', true]);
  time += 121000;
  note('second');
  assert.equal(pick().name, 'second', 'две минуты прошли — показываем живой');
  const renamed = createAir({ now: () => time });
  renamed.note([{ name: 'phone' }]);
  time += 5000;
  renamed.note([]);
  time += 5000;
  renamed.note([{ name: 'new-name' }]);
  assert.equal(renamed.pick({ name: 'phone' }).name, 'new-name');
});

test('панель только включили: «проверяю», а не «телефона нет»', async () => {
  const env = setup({ active: true });
  assert.equal((await env.now.view({ name: 'phone' })).id, 'checking');
  env.live();
  assert.equal((await env.now.view({ name: 'phone' })).id, 'obs-alone');
});
