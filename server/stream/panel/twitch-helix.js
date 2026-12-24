// Просьбы к Helix о своём канале — общее для наград и голосования. Отказ — ошибка с status и словами Twitch строчными буквами.
const { CLIENT_ID } = require('./twitch-login');

const HELIX = 'https://api.twitch.tv/helix/';
const TIMEOUT_MS = 10 * 1000;

function createHelix({ login, fetch }) {
  const refused = (status, message = '') => Object.assign(new Error(`Twitch: ${status} ${message}`), { helix: status, words: message });
  // 401 — нужен вход, 0 — ответа нет
  const noToken = () => refused(login.channel() ? 0 : 401);

  // body — тело по id канала: одни просьбы ждут его в адресе, другие — в теле.
  return async function ask(method, path, query, body) {
    const channel = login.channel();
    const token = await login.token();
    if (!token || !channel) throw noToken();
    const url = `${HELIX}${path}?${new URLSearchParams([['broadcaster_id', channel.id], ...query])}`;
    const text = body && JSON.stringify(body(channel.id));
    const send = (access) => fetch(url, {
      method, signal: AbortSignal.timeout(TIMEOUT_MS), body: text,
      headers: { 'Client-Id': CLIENT_ID, Authorization: `Bearer ${access}`, ...(text ? { 'Content-Type': 'application/json' } : {}) },
    });
    let res = await send(token);
    if (res.status === 401) {
      const fresh = await login.token(token);
      if (!fresh) throw noToken();
      res = await send(fresh);
    }
    const json = await res.json().catch(() => ({}));
    if (!res.ok) throw refused(res.status, String((json && json.message) || '').toLowerCase());
    return json;
  };
}

module.exports = { createHelix };
