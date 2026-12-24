// Свой вход панели в Twitch: человек подтверждает код на сайте Twitch, пароль панель не видит. Приложение то же, что на
// телефоне (TwitchConfig.kt), поэтому награды у них общие; входы отдельные, и выход здесь телефон не трогает.
const CLIENT_ID = 'ttdy2ki9ifcvexqh9n7rdab7prpqyx'; // не секрет: публичный клиент
const REWARDS = 'channel:manage:redemptions';
// Награды и голосование — одним входом. У входа из прежних версий есть только награды.
const SCOPES = [REWARDS, 'channel:manage:predictions'];
const ID = 'https://id.twitch.tv/oauth2';
const FILE = 'twitch.json';
const SKEW_MS = 60 * 1000;
const TIMEOUT_MS = 10 * 1000;
const NOT_NOW = 'Twitch не отвечает — попробуйте ещё раз';

function createTwitchLogin({ files, log, now, fetch, onChange, second = 1000 }) {
  let tokens = null; // { access, refresh, userId, login, until, scopes }
  let code = null; // { user, uri }
  let failed = '';
  let turn = 0; // отменили или начали заново — прежнее ожидание больше ничего не решает
  let refreshing = null;

  function open() {
    tokens = files.read(FILE) || null;
  }

  function keep(next) {
    tokens = next;
    try {
      files.write(FILE, next);
    } catch (e) {
      log('error', `вход в Twitch не записался: ${e.message}`); // до перезапуска панели он работает
    }
  }

  // { status, json }; json: null — ответил не Twitch.
  async function ask(path, form, headers) {
    const res = await fetch(`${ID}/${path}`, { signal: AbortSignal.timeout(TIMEOUT_MS), headers, ...(form ? { method: 'POST', body: new URLSearchParams({ client_id: CLIENT_ID, ...form }) } : {}) });
    return { status: res.status, json: await res.json().catch(() => null) };
  }

  // null — ещё рано или Twitch занят, false — отказ.
  function readTokens({ status, json }) {
    if (status === 200 && json && json.access_token && json.refresh_token) {
      return { access: json.access_token, refresh: json.refresh_token, until: now() + (json.expires_in || 14400) * 1000 };
    }
    if (!json || status >= 500 || status === 429) return null;
    return /authorization_pending|slow_down/.test(json.message || '') ? null : false;
  }

  async function whoIs(access) {
    const { status, json } = await ask('validate', null, { Authorization: `OAuth ${access}` });
    return status === 200 && json && json.user_id ? json : null;
  }

  async function start() {
    const mine = turn += 1;
    code = null;
    failed = '';
    const { status, json } = await ask('device', { scopes: SCOPES.join(' ') }).catch(() => ({}));
    if (mine !== turn) return;
    // адрес станет ссылкой на странице панели
    if (status !== 200 || !json || !/^https:\/\/(www\.)?twitch\.tv\//.test(json.verification_uri)) throw Object.assign(new Error(NOT_NOW), { status: 502 });
    code = { user: json.user_code, uri: json.verification_uri };
    wait(mine, json).catch((e) => {
      if (mine !== turn) return;
      log('warn', `вход в Twitch не вышел: ${e.message}`);
      code = null;
      failed = NOT_NOW;
    });
  }

  async function wait(mine, { device_code: device, interval = 5, expires_in: lives = 1800 }) {
    const until = now() + lives * 1000;
    let fresh = null;
    while (!fresh) {
      await new Promise((done) => { setTimeout(done, interval * second).unref(); });
      if (mine !== turn) return;
      fresh = await ask('token', { scopes: SCOPES.join(' '), device_code: device, grant_type: 'urn:ietf:params:oauth:grant-type:device_code' }).then(readTokens, () => null);
      if (mine !== turn) {
        if (fresh) revoke(fresh);
        return;
      }
      if (fresh === false || (!fresh && now() > until)) {
        code = null;
        failed = tokens ? '' : 'Код больше не действует — войдите ещё раз';
        return;
      }
    }
    const who = await whoIs(fresh.access);
    if (mine !== turn || !who || !(who.scopes || []).includes(REWARDS)) {
      revoke(fresh);
      if (mine === turn) throw new Error('Twitch не назвал канал');
      return;
    }
    const old = tokens;
    code = null;
    failed = '';
    keep({ ...fresh, userId: who.user_id, login: who.login, scopes: who.scopes });
    log('info', 'вошли в Twitch');
    if (old) revoke(old);
    onChange();
  }

  function cancel() {
    turn += 1;
    code = null;
    failed = '';
  }

  const revoke = ({ access }) => ask('revoke', { token: access }).catch(() => {}); // без сети доступ истечёт сам

  function logout() {
    cancel();
    if (!tokens) return;
    revoke(tokens);
    keep(null);
    log('info', 'вышли из Twitch');
    onChange();
  }

  // Обновляющий ключ одноразовый: обновляем один раз на всех и сразу пишем на диск. null — нет входа или сети.
  function token(rejected) {
    if (!tokens) return Promise.resolve(null);
    if (tokens.access !== rejected && now() < tokens.until - SKEW_MS) return Promise.resolve(tokens.access);
    refreshing ||= refresh(tokens).finally(() => { refreshing = null; });
    return refreshing;
  }

  async function refresh(old) {
    const fresh = await ask('token', { grant_type: 'refresh_token', refresh_token: old.refresh }).then(readTokens, () => null);
    if (tokens !== old) {
      if (fresh) revoke(fresh);
      return null;
    }
    if (fresh === null) return null;
    if (!fresh) {
      log('warn', 'Twitch закрыл вход');
      failed = 'Twitch просит войти заново';
      keep(null);
      onChange();
      return null;
    }
    keep({ ...old, ...fresh });
    const mine = tokens;
    const who = await whoIs(fresh.access).catch(() => null);
    if (who && who.login !== mine.login && tokens === mine) keep({ ...mine, login: who.login }); // канал переименовали
    return fresh.access;
  }

  return {
    open, start, cancel, logout, token,
    can: (scope) => Boolean(tokens && (tokens.scopes || [REWARDS]).includes(scope)),
    channel: () => (tokens ? { id: tokens.userId, login: tokens.login } : null),
    view: () => ({ state: code ? 'code' : tokens ? 'ready' : 'out', channel: tokens ? tokens.login : null, code: code && code.user, uri: code && code.uri, why: failed || null }),
  };
}

module.exports = { createTwitchLogin, CLIENT_ID };
