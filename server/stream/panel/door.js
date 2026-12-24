// Кому открыта панель. Она управляет Docker, OBS и наградами Twitch, поэтому сама видна только на своём компьютере:
// порт 8081 docker-compose.yml публикует на 127.0.0.1. Остальным устройствам — отдельный порт 8791: он молчит, пока
// человек не открыл его кнопкой, а открыть можно только вместе с паролем.
//
// Два порта, а не проверка адреса: Docker подменяет адрес того, кто пришёл, и свой компьютер от гостя не отличить.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { promisify } = require('util');
const express = require('express');
const { createJsonFiles } = require('./json-file');
const { fromForeignSite, ownPageOnly } = require('./own-page');

const scrypt = promisify(crypto.scrypt);
const OUTSIDE_PORT = 8791;
const MIN_PASSWORD = 8;
const MAX_PASSWORD = 128;
const COOKIE = 'bondcast_door';
const COOKIE_MS = 30 * 24 * 60 * 60 * 1000;
// Адрес того, кто подбирает пароль, скрыт за Docker, поэтому считаем попытки всех вместе. Кто уже вошёл, не заметит.
const TRIES = 10;
const TRIES_MS = 60 * 1000;

// Чужой сайт может направить своё имя на 127.0.0.1 и стать для браузера «той же страницей» — имя в Host его выдаёт.
// panel — так панель зовут соседние контейнеры.
const OWN_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]', 'panel', 'stream-panel']);
const isOwnHost = (host) => OWN_HOSTS.has(String(host || '').toLowerCase().replace(/:\d+$/, ''));

const loginPage = fs.readFileSync(path.join(__dirname, 'door.html'), 'utf8');

const hash = (password, salt) => scrypt(password.normalize('NFKC'), Buffer.from(salt, 'hex'), 32);

function cookieOf(req) {
  const found = String(req.headers.cookie || '').split(';').map((part) => part.trim()).find((part) => part.startsWith(`${COOKIE}=`));
  return found ? found.slice(COOKIE.length + 1) : '';
}

/** @param listen(isOpen) открыть или закрыть порт для других устройств. */
function createDoor({ dir, log, listen = () => {}, now = Date.now }) {
  const disk = createJsonFiles({ dir, log });
  let saved = null; // { salt, hash, key } — есть, только пока вход открыт
  let tries = [];
  let turn = 0; // пока считали пароль, вход могли закрыть или сменить: последнее слово за тем, кто нажал позже

  const sign = (until) => crypto.createHmac('sha256', Buffer.from(saved.key, 'hex')).update(String(until)).digest('base64url');

  function start() {
    try {
      saved = disk.read('door.json') || null;
    } catch (e) {
      log('error', `вход для других устройств остался закрыт: ${e.message}`);
    }
    if (saved) listen(true);
  }

  // Новый ключ — и все, кто входил со старым паролем, снова за дверью.
  async function open(password) {
    if (typeof password !== 'string' || password.length < MIN_PASSWORD) throw new Error(`Пароль короче ${MIN_PASSWORD} знаков`);
    if (password.length > MAX_PASSWORD) throw new Error('Пароль слишком длинный');
    const mine = turn += 1;
    const salt = crypto.randomBytes(16).toString('hex');
    const next = { salt, hash: (await hash(password, salt)).toString('hex'), key: crypto.randomBytes(32).toString('hex') };
    if (mine !== turn) throw new Error('Вход только что поменяли в другом окне');
    disk.write('door.json', next);
    saved = next;
    tries = [];
    listen(true);
  }

  function close() {
    turn += 1;
    disk.write('door.json', null);
    saved = null;
    listen(false);
  }

  // Попытку считаем до проверки: иначе сотня запросов разом проскочила бы мимо счёта.
  async function login(password) {
    tries = tries.filter((at) => now() - at < TRIES_MS);
    if (tries.length >= TRIES) return { error: 'Слишком много попыток. Подожди минуту', status: 429 };
    tries.push(now());
    const against = saved;
    if (!against || typeof password !== 'string' || password.length > MAX_PASSWORD) return { error: 'Пароль не подошёл', status: 401 };
    const got = await hash(password, against.salt);
    // пока считали, пароль могли сменить
    if (against !== saved || !crypto.timingSafeEqual(got, Buffer.from(against.hash, 'hex'))) return { error: 'Пароль не подошёл', status: 401 };
    tries = [];
    const until = now() + COOKIE_MS;
    return { cookie: `${until}.${sign(until)}` };
  }

  function isIn(req) {
    const [until, given] = cookieOf(req).split('.');
    if (!saved || !given || !(Number(until) > now())) return false;
    const right = Buffer.from(sign(until));
    const got = Buffer.from(given);
    return got.length === right.length && crypto.timingSafeEqual(got, right);
  }

  return { start, open, close, login, isIn, isOpen: () => Boolean(saved) };
}

const showLogin = (res, status, error = '') => res.status(status).set({
  'Cache-Control': 'no-store', 'X-Frame-Options': 'DENY',
}).type('html').send(loginPage.replace('<!--ERROR-->', error));

/** Самым первым на странице: дальше него запрос без права на вход не проходит. isOutside — пришёл через порт для других устройств. */
function guard(door, isOutside) {
  const outside = express.Router();
  outside.post('/login', express.urlencoded({ extended: false, limit: '4kb' }), async (req, res, next) => {
    try {
      const result = await door.login(req.body && req.body.password);
      if (result.error) return showLogin(res, result.status, result.error);
      return res.cookie(COOKIE, result.cookie, { httpOnly: true, sameSite: 'lax', maxAge: COOKIE_MS, encode: String }).redirect(303, '/');
    } catch (e) {
      return next(e);
    }
  });
  outside.use((req, res, next) => {
    if (door.isIn(req)) return next();
    if (req.path.startsWith('/api/')) return res.status(401).json({ error: 'Нужен пароль: обнови страницу' });
    return showLogin(res, 401);
  });
  return (req, res, next) => {
    if (isOutside(req)) return outside(req, res, next);
    if (isOwnHost(req.headers.host)) return next();
    return res.status(421).type('text').send('Панель открывается по адресу http://localhost:8081');
  };
}

// Открывать, закрывать и менять пароль — только на самом компьютере: узнавший пароль не должен отобрать панель у хозяина.
function mountDoor(app, { door, isOutside, addresses }) {
  app.get('/api/door', (req, res) => res.json({
    open: door.isOpen(), here: !isOutside(req), urls: addresses().map((ip) => `http://${ip}:${OUTSIDE_PORT}`),
  }));
  const change = (path_, act) => app.post(path_, ownPageOnly, async (req, res) => {
    if (isOutside(req)) return res.status(403).json({ error: 'Это меняют на компьютере с сервером' });
    try {
      await act(req.body || {});
      return res.json({ ok: true });
    } catch (e) {
      return res.status(400).json({ error: e.message });
    }
  });
  change('/api/door/open', ({ password }) => door.open(password));
  change('/api/door/close', () => door.close());
}

/**
 * Можно ли отдать /ws-stats: 0 — да, иначе код отказа. Express сюда не доходит, поэтому и имя, и чужой сайт проверяем сами.
 * Адрес сверяем до разбора: на «//» разбор бросает исключение, и запрос без пароля уронил бы всю панель.
 *
 * @param token для NOALBS: с ним пускаем отовсюду. Задан — на своём компьютере он тоже нужен.
 */
function refuseStats(req, { door, isOutside, token }) {
  if (!/^\/ws-stats(\?|$)/.test(req.url)) return 404;
  if (token && new URL(req.url, 'http://localhost').searchParams.get('token') === token) return 0;
  if (fromForeignSite(req.headers)) return 403;
  return (isOutside(req) ? door.isIn(req) : !token && isOwnHost(req.headers.host)) ? 0 : 401;
}

module.exports = { createDoor, guard, mountDoor, refuseStats, isOwnHost, OUTSIDE_PORT };
