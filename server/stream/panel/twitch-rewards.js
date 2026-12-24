// Награды и заказы в Helix — то же, что RewardsApi.kt на телефоне. Отказ — ошибка с code из docs/memes.md, «Команды».
const { CLIENT_ID } = require('./twitch-login');

const HELIX = 'https://api.twitch.tv/helix/channel_points/custom_rewards';
const TIMEOUT_MS = 10 * 1000;
const MAX_PAGES = 40;
const BATCH = 50;

const refused = (code) => Object.assign(new Error(`Twitch: ${code}`), { code });

function whyBad(message) {
  const words = message.replace(/_/g, ' ');
  if (/automod|moderation/.test(words)) return 'rejected';
  if (/duplicate|unique|already/.test(words)) return 'title_taken';
  if (/too many|maximum number|max rewards/.test(words)) return 'no_room';
  return 'bad';
}

function whyRefused(status, message) {
  if (status === 400) return whyBad(message);
  if (status === 401) return 'login';
  if (status === 403) return /partner|affiliate/.test(message) ? 'no_points' : 'not_ours';
  return status === 404 ? 'gone' : 'twitch';
}

const limit = (setting, name) => (setting && setting.is_enabled ? setting[name] : 0);

function readReward(r, managed) {
  const image = (r.image && (r.image.url_4x || r.image.url_2x)) || '';
  return {
    id: r.id, title: r.title, cost: r.cost, enabled: r.is_enabled, managed, prompt: r.prompt || '', color: r.background_color, input: r.is_user_input_required, paused: r.is_paused,
    cooldownSec: limit(r.global_cooldown_setting, 'global_cooldown_seconds'),
    maxPerStream: limit(r.max_per_stream_setting, 'max_per_stream'),
    maxPerUser: limit(r.max_per_user_per_stream_setting, 'max_per_user_per_stream'),
    image: image.startsWith('https://static-cdn.jtvnw.net/') ? image : null,
  };
}

// Предел меняется только парой полей, а ноль в числе Twitch не берёт.
const pair = (flag, name, value) => (value === undefined ? {} : { [flag]: value > 0, ...(value > 0 ? { [name]: value } : {}) });

const writeReward = (f) => ({
  title: f.title, cost: f.cost, is_enabled: f.enabled, prompt: f.prompt, background_color: f.color, is_user_input_required: f.input,
  ...pair('is_global_cooldown_enabled', 'global_cooldown_seconds', f.cooldownSec),
  ...pair('is_max_per_stream_enabled', 'max_per_stream', f.maxPerStream),
  ...pair('is_max_per_user_per_stream_enabled', 'max_per_user_per_stream', f.maxPerUser),
  should_redemptions_skip_request_queue: false, // иначе заказ закрывался бы сразу, и баллы не вернуть
});

function createTwitchRewards({ login, fetch }) {
  async function ask(method, path, query, body) {
    const channel = login.channel();
    const token = await login.token();
    if (!token) throw refused(login.channel() ? 'twitch' : 'login');
    const url = `${HELIX}${path}?${new URLSearchParams([['broadcaster_id', channel.id], ...query])}`;
    const send = (access) => fetch(url, {
      method, signal: AbortSignal.timeout(TIMEOUT_MS), body: body && JSON.stringify(body),
      headers: { 'Client-Id': CLIENT_ID, Authorization: `Bearer ${access}`, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    });
    let res = await send(token);
    if (res.status === 401) {
      const fresh = await login.token(token);
      if (!fresh) throw refused(login.channel() ? 'twitch' : 'login');
      res = await send(fresh);
    }
    const json = await res.json().catch(() => ({}));
    if (!res.ok) throw refused(whyRefused(res.status, String((json && json.message) || '').toLowerCase()));
    return json;
  }

  async function list() {
    // какие из наград свои, Twitch говорит только отдельным запросом
    const [own, all] = await Promise.all([ask('GET', '', [['only_manageable_rewards', 'true']]), ask('GET', '', [])]);
    const ids = new Set(own.data.map((r) => r.id));
    return all.data.map((r) => readReward(r, ids.has(r.id)));
  }

  const create = async (fields) => readReward((await ask('POST', '', [], writeReward(fields))).data[0], true);
  const change = async (id, fields) => readReward((await ask('PATCH', '', [['id', id]], writeReward(fields))).data[0], true);
  const remove = (id) => ask('DELETE', '', [['id', id]]);

  async function openOrders(rewardId) {
    const all = new Set();
    let after = '';
    for (let i = 0; i < MAX_PAGES; i++) {
      const page = await ask('GET', '/redemptions', [['reward_id', rewardId], ['status', 'UNFULFILLED'], ['first', '50'], ...(after ? [['after', after]] : [])]);
      page.data.forEach((o) => all.add(o.id));
      after = page.pagination && page.pagination.cursor;
      if (!page.data.length || !after) break; // место следующей страницы Twitch называет и на последней
    }
    return [...all];
  }

  // 404 — среди открытых нет ни одного.
  const orEmpty = (e) => { if (e.code === 'gone') return { data: [] }; throw e; };

  // Чем кончились заказы: Map id -> 'refunded' | 'closed' | 'open'.
  async function finish(rewardId, ids, isRefund) {
    const ended = new Map();
    for (let i = 0; i < ids.length; i += BATCH) {
      const batch = ids.slice(i, i + BATCH);
      const query = (some) => [['reward_id', rewardId], ...some.map((id) => ['id', id])];
      const { data } = await ask('PATCH', '/redemptions', query(batch), { status: isRefund ? 'CANCELED' : 'FULFILLED' }).catch(orEmpty);
      data.forEach((o) => ended.set(o.id, isRefund ? 'refunded' : 'closed'));
      const rest = batch.filter((id) => !ended.has(id));
      if (!rest.length) continue;
      const known = new Map((await ask('GET', '/redemptions', query(rest)).catch(orEmpty)).data.map((o) => [o.id, o.status]));
      rest.forEach((id) => ended.set(id, { CANCELED: 'refunded', UNFULFILLED: 'open' }[known.get(id)] || 'closed'));
    }
    return ended;
  }

  return { list, create, change, remove, openOrders, finish };
}

module.exports = { createTwitchRewards, refused };
