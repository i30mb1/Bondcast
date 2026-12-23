// Слушает ли порт сам компьютер. При включённом VPN порты приёма открыты только на адресе сетевой карты (BIND_IP),
// и host.docker.internal честно отказывает, хотя приёмник работает, — поэтому первым стучимся туда.
// 'no-host' от dial — такого имени здесь нет, null — молчит.
function hostCandidates({ bindIp, insideContainer }) {
  // 127.0.0.1 — это компьютер, только когда панель запущена без контейнера: внутри это сам контейнер.
  const common = insideContainer ? ['host.docker.internal'] : ['host.docker.internal', '127.0.0.1'];
  return bindIp && bindIp !== '0.0.0.0' ? [bindIp, ...common] : common;
}

// true — слушает, false — отказали все, кого нашли, null — не знаем.
async function portListening(port, { bindIp, insideContainer, dial }) {
  let unclear = false;
  let refused = false;
  for (const host of hostCandidates({ bindIp, insideContainer })) {
    const answer = await dial(host, port);
    if (answer === true) return true;
    if (answer === null) unclear = true;
    if (answer === false) {
      refused = true;
      // Без привязки к адресу отказа первого же имени достаточно, как и раньше.
      if (!bindIp || bindIp === '0.0.0.0') return false;
    }
  }
  return refused && !unclear ? false : null;
}

module.exports = { hostCandidates, portListening };
