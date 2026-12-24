// Поддельный Twitch для проверок: вход по коду, одноразовые ключи, награды и заказы — с теми же отказами, что у настоящего.
const { CLIENT_ID } = require('./twitch-login');

function createFakeTwitch({ userId = '1', login = 'strimer', tokenSec = 14400 } = {}) {
  const tw = { login, isApproved: false, isDown: false, rewards: [], orders: [], live: new Map(), log: [], revoked: [], made: 0, votes: [], scopes: ['channel:manage:redemptions', 'channel:manage:predictions'] };
  const say = (status, body) => ({ ok: status < 300, status, json: async () => { if (body === undefined) throw new Error('пусто'); return body; } });
  const no = (status, message) => say(status, { status, message });
  const issue = () => { tw.made += 1; tw.live.set(`a${tw.made}`, `r${tw.made}`); return say(200, { access_token: `a${tw.made}`, refresh_token: `r${tw.made}`, expires_in: tokenSec, scope: tw.scopes }); };

  const id = {
    device: () => say(200, { device_code: 'dev', user_code: 'ABCDWXYZ', verification_uri: 'https://www.twitch.tv/activate?device-code=ABCDWXYZ', interval: 1, expires_in: 1800 }),
    token(form) {
      if (form.get('grant_type') !== 'refresh_token') return tw.isApproved ? issue() : no(400, 'authorization_pending');
      const known = [...tw.live].find(([, refresh]) => refresh === form.get('refresh_token'));
      if (!known) return no(400, 'Invalid refresh token');
      tw.live.delete(known[0]);
      return issue();
    },
    validate: (form, access) => (tw.live.has(access) ? say(200, { user_id: userId, login: tw.login, scopes: tw.scopes }) : no(401, 'invalid access token')),
    revoke(form) { tw.revoked.push(form.get('token')); tw.live.delete(form.get('token')); return say(200); },
  };

  const shape = (r) => ({ prompt: '', background_color: '#9147FF', is_user_input_required: false, is_paused: false, global_cooldown_setting: { is_enabled: false }, max_per_stream_setting: { is_enabled: false }, max_per_user_per_stream_setting: { is_enabled: false }, image: null, ...r });
  function rewards(method, q, body) {
    const own = tw.rewards.find((r) => r.id === q.get('id'));
    if (method === 'GET') return say(200, { data: tw.rewards.filter((r) => !q.get('only_manageable_rewards') || r.isOwn).map(shape) });
    if (method !== 'POST' && !own) return no(404, 'not found');
    if (method !== 'POST' && !own.isOwn) return no(403, 'the ID in the Client-Id header must match');
    if (body && tw.rewards.some((r) => r !== own && r.title === body.title)) return no(400, 'CREATE_CUSTOM_REWARD_DUPLICATE_REWARD');
    if (method === 'DELETE') { tw.rewards = tw.rewards.filter((r) => r !== own); return say(204); }
    if (method === 'PATCH') { Object.assign(own, body); return say(200, { data: [shape(own)] }); }
    const made = { id: `new-${tw.rewards.length + 1}`, isOwn: true, ...body };
    tw.rewards.push(made);
    return say(200, { data: [shape(made)] });
  }
  function redemptions(method, q, body) {
    const ids = q.getAll('id');
    const all = tw.orders.filter((o) => o.reward === q.get('reward_id') && (!ids.length || ids.includes(o.id)));
    const found = method === 'GET' ? all.filter((o) => !q.get('status') || o.status === q.get('status')) : all.filter((o) => o.status === 'UNFULFILLED');
    if (ids.length && !found.length) return no(404, 'not found');
    if (method === 'PATCH') found.forEach((o) => { o.status = body.status; });
    return say(200, { data: found.map((o) => ({ ...o })), pagination: found.length ? { cursor: q.get('after') ? '' : 'next' } : {} });
  }

  // Прогнозы: новые первыми; отказы — словами из описания Twitch.
  function predictions(method, q, body) {
    if (method === 'GET') return say(200, { data: tw.votes.slice(0, Number(q.get('first') || 20)), pagination: {} });
    if (tw.voteRefusal) return no(...tw.voteRefusal);
    if (body.broadcaster_id !== userId) return no(401, 'broadcaster must match');
    const isLive = (v) => ['ACTIVE', 'LOCKED'].includes(v.status);
    if (method === 'POST') {
      if (tw.votes.some(isLive)) return no(400, "The broadcaster already has a prediction that's running");
      const made = { id: `v${tw.votes.length + 1}`, title: body.title, winning_outcome_id: null, prediction_window: body.prediction_window, status: 'ACTIVE', created_at: new Date().toISOString(), outcomes: body.outcomes.map((o, i) => ({ id: `o${i}`, title: o.title, users: 0, channel_points: 0 })) };
      tw.votes = [made, ...tw.votes];
      return say(200, { data: [{ ...made }] });
    }
    const vote = tw.votes.find((v) => v.id === body.id);
    if (!vote) return no(404, 'The prediction in the id field was not found.');
    if (!isLive(vote) || (body.status === 'LOCKED' && vote.status !== 'ACTIVE')) return no(400, `To update the prediction's status to ${body.status}, its current status must be ACTIVE`);
    Object.assign(vote, { status: body.status, winning_outcome_id: body.winning_outcome_id || null });
    return say(200, { data: [{ ...vote }] });
  }

  tw.fetch = async (address, { method = 'GET', headers = {}, body } = {}) => {
    const url = new URL(address);
    if (tw.isDown) throw new TypeError('fetch failed');
    const access = String(headers.Authorization || '').split(' ')[1];
    if (url.host === 'id.twitch.tv') return id[url.pathname.split('/').at(-1)](body, access);
    tw.log.push(`${method} ${url.pathname.split('/').at(-1)}`);
    if (tw.slow && method === 'GET') await new Promise((done) => { setTimeout(done, tw.slow); });
    if (tw.isPoor) return no(403, 'The broadcaster must have partner or affiliate status.');
    if (headers['Client-Id'] !== CLIENT_ID || !tw.live.has(access)) return no(401, 'Invalid OAuth token');
    if (url.searchParams.get('broadcaster_id') !== userId) return no(401, 'broadcaster must match');
    if (url.pathname.endsWith('/predictions')) {
      const answer = predictions(method, url.searchParams, body && JSON.parse(body));
      if (tw.isDeaf && method !== 'GET') throw new TypeError('fetch failed'); // дошло, а ответ потерялся
      return answer;
    }
    return (url.pathname.endsWith('/redemptions') ? redemptions : rewards)(method, url.searchParams, body && JSON.parse(body));
  };
  return tw;
}

module.exports = { createFakeTwitch };
