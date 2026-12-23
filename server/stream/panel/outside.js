// Каким внешним адресом компьютер виден сейчас и что мешает дойти до него с улицы: VPN, мобильный интернет, новый адрес.
// Всё это видно сразу и не зависит от пробы порта (она идёт до десяти секунд и бывает нема).
const crypto = require('crypto');

// Сколько верим эфиру, который уже прошёл через сотовую.
const PROOF_MS = 14 * 24 * 3600 * 1000;
const NOTE_EVERY_MS = 60 * 1000;

// Адрес на диск не пишем — для сравнения хватает отпечатка.
const print = (value) => crypto.createHash('sha256').update(String(value)).digest('hex').slice(0, 16);

// storedIps — адреса, снятые при запуске ярлыка (HOST_IPS); publicIp, reputation — справки из сети.
function createOutside({ storedIps, lanIp, behindVpn, isPrivate, publicIp, reputation, memory, now = Date.now }) {
  const stored = storedIps.find((ip) => !isPrivate(ip)) || null;

  // address — куда идти телефону. Свежий важнее снятого при запуске: провайдер сменил адрес, и старый уже чужой.
  // Узнаём его из контейнера, а у Docker Desktop выход в интернет изредка другой, чем у самого компьютера: чаще всего
  // это тот же VPN, его и отсеиваем. VPN, включённый после запуска, тоже выглядит как новый адрес, а на его выход телефон не достучится.
  async function address() {
    const fresh = await publicIp();
    if (!fresh || fresh === stored) return { address: stored || fresh || null, stored, fresh, changed: false, vpnLater: false };
    if (!stored) return { address: fresh, stored, fresh, changed: false, vpnLater: false };
    const [is, was] = await Promise.all([reputation(fresh), reputation(stored)]);
    const vpnLater = Boolean(is && (is.vpnLikely || (is.hostingLikely && !(was && was.hostingLikely))));
    return { address: vpnLater ? stored : fresh, stored, fresh, changed: !vpnLater, vpnLater };
  }

  const key = (ip) => print(`${ip}|${lanIp || ''}`);

  // Правило на роутере ведёт на домашний адрес, поэтому доказательство живёт, пока не сменились оба.
  function proofFor(ip) {
    const saved = memory.get('outsideProof');
    if (!ip || !saved || saved.key !== key(ip)) return null;
    const agoMs = now() - saved.at;
    return agoMs >= 0 && agoMs < PROOF_MS ? { agoMs } : null;
  }

  // Эфир прямо сейчас идёт через сотовую: сервер принимает поток, а сотовая у телефона ходит только на внешний адрес.
  async function noteProof() {
    const { address: ip } = await address();
    if (!ip) return;
    const saved = memory.get('outsideProof');
    if (!saved || saved.key !== key(ip) || now() - saved.at > NOTE_EVERY_MS) memory.set('outsideProof', { key: key(ip), at: now() });
    notePhoneKnows(ip);
  }

  // Какой адрес лежит в телефоне, панель не видит. Знает точно в двух случаях: по нему пришёл эфир или человек открыл код.
  function notePhoneKnows(ip) {
    if (ip) memory.set('phoneAddress', print(ip));
  }
  const phoneKnows = (ip) => !ip || !memory.get('phoneAddress') || memory.get('phoneAddress') === print(ip);

  async function facts() {
    const a = await address();
    const rep = (a.address && (await reputation(a.address))) || {};
    return {
      ...a,
      vpn: a.vpnLater || Boolean(rep.vpnLikely),
      behindVpn: Boolean(behindVpn),
      mobile: Boolean(rep.mobileLikely),
      hosting: Boolean(rep.hostingLikely),
      isp: rep.isp || null,
      reverse: rep.reverse || null,
      proof: proofFor(a.address),
      phoneKnows: phoneKnows(a.address),
    };
  }

  return { address, facts, noteProof, notePhoneKnows };
}

module.exports = { createOutside, PROOF_MS };
