// Работает ли дорога с улицы: одно правило для страницы (outside.js) и для карточки «Сейчас» (panel/now.js).
// Проба UDP доказывает только отказ. Молчание бывает и у открытого порта, и у закрытого (замер — TODO.md, 19.08.2026),
// поэтому галочку даёт лишь эфир, который уже дошёл через сотовую (proof). TCP на том же порту — косвенный признак:
// обычно на роутере это одно правило «TCP и UDP».

// udp, tcp — ответы /api/reachability или null, пока ответа нет. proof — { agoMs } или null.
function outsideVerdict({ udp = null, tcp = null, proof = null } = {}) {
  const answered = (p) => Boolean(p) && !p.error;
  const udpClosed = answered(udp) && !udp.reachable;
  // Приёмник на этом компьютере лежит — отказ по TCP говорит о нём, а не о роутере.
  const local = (tcp && tcp.local) || {};
  const tcpKnown = answered(tcp) && local.running !== false && local.hostListening !== false;
  const tcpOpen = tcpKnown && tcp.reachable && tcp.conclusive === true;
  const tcpClosed = tcpKnown && !tcp.reachable;
  // Отказ новее эфира: правило на роутере могли убрать уже после него.
  if (proof && !(udpClosed && (udp.agoMs || 0) < proof.agoMs)) return { id: 'proved', title: 'С улицы работает', text: 'Проверено эфиром через сотовую' };
  if (!udp) return { id: 'checking', title: 'Проверяю дорогу с улицы', text: '' };
  if (udpClosed && tcpOpen) return { id: 'tcp-only', title: 'На улице пока не заработает', text: 'Поставь в правиле роутера «TCP и UDP»: сейчас открыт только TCP' };
  if (udpClosed) return { id: 'closed', title: 'Дома работает, на улице — ещё нет', text: 'Нужно открыть порт на роутере' };
  if (udp.error) {
    return udp.code === 'probe-silent'
      ? { id: 'no-answer', title: 'С улицы — ещё не проверено', text: 'Проверочный сайт не отвечает. С портом это не связано' }
      : { id: 'no-answer', title: 'С улицы — ещё не проверено', text: 'Проверка не удалась — попробуй ещё раз' };
  }
  if (tcpOpen) return { id: 'likely', title: 'С улицы, скорее всего, работает', text: 'Точно покажет эфир без Wi-Fi' };
  if (tcpClosed) return { id: 'unsure', title: 'Дома работает, на улице — не уверен', text: 'Выйди в эфир без Wi-Fi. Не выйдет — поставь в правиле роутера «TCP и UDP»' };
  return { id: 'unknown', title: 'С улицы — ещё не проверено', text: 'Выйди в эфир без Wi-Fi — станет ясно' };
}

if (typeof module !== 'undefined') module.exports = { outsideVerdict };
