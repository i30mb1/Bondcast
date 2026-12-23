// Шаг «Работает ли с улицы» в чек-листе подключения. Правило вывода — outside-verdict.js, здесь только слова и разметка.
// Подключается до app.js и берёт оттуда stepHtml, compactStepHtml, dot, detailsHtml, forwardingHowtoHtml.
const OUTSIDE_POLL_MS = 60 * 1000;

let outsideFacts = null; // ответ /api/outside; null — ещё не спросили

// Отдельной функцией, чтобы состояние можно было подставить в тесте.
function setOutsideFacts(value) {
  outsideFacts = value;
}

function outsideResult(port, proto) {
  const found = latestPortResults.find((r) => r.meta.port === port && r.meta.proto === proto);
  return found ? { ...found.data, agoMs: found.data.at ? Date.now() - found.data.at : 0 } : null;
}

// «вчера», «2 дн. назад» — точнее человеку не нужно.
function outsideAgo(ms) {
  const days = Math.floor(ms / 86400000);
  if (days < 1) return 'за последние сутки';
  return days === 1 ? 'вчера' : `${days} дн. назад`;
}

// Пустая строка — сказать честнее обычного нечего: порт закрыт, причину разберёт diagnoseClosed.
function outsideStepHtml({ port, proto, data }, extras, right) {
  // Для других приложений есть только их порт: доказать его может лишь сам эфир.
  if (port !== 5000) {
    if (data.error) return stepHtml(dot('wait'), 'С улицы — ещё не проверено', escapeHtml(outsideVerdict({ udp: data }).text), extras, right);
    if (!data.reachable) return '';
    return stepHtml(dot('wait'), 'С улицы — ещё не проверено', escapeHtml(`Порт ${port}/${proto.toUpperCase()} не ответил, но и не отказал. Начни эфир из приложения — станет ясно`), extras, right);
  }
  const verdict = outsideVerdict({ udp: { ...data, agoMs: data.at ? Date.now() - data.at : 0 }, tcp: outsideResult(5000, 'tcp'), proof: outsideFacts && outsideFacts.proof });
  if (verdict.id === 'proved') return compactStepHtml('ok', escapeHtml(`С улицы работает · проверено эфиром ${outsideAgo(outsideFacts.proof.agoMs)}`), right, extras);
  if (verdict.id === 'closed') return '';
  if (verdict.id === 'likely') return compactStepHtml('', escapeHtml(`${verdict.title}. ${verdict.text}`), right, extras);
  const howto = verdict.id === 'tcp-only' || verdict.id === 'unsure' ? detailsHtml('Как открыть порт на роутере', forwardingHowtoHtml(5000, 'udp', data)) : '';
  return stepHtml(dot('wait'), escapeHtml(verdict.title), escapeHtml(verdict.text), extras + howto, right);
}

// Что мешает дойти с улицы, даже когда проба порта молчит: VPN, мобильный интернет, новый адрес.
function outsideNoteHtml() {
  if (!outsideFacts) return '';
  if (outsideFacts.changed && !outsideFacts.phoneKnows) {
    return stepHtml(dot('wait'), 'Адрес дома сменился', 'Код ниже уже новый — наведи телефон ещё раз');
  }
  // Порт закрыт — ту же причину назовёт сам шаг порта, два раза одно и то же не пишем.
  const udp = outsideResult(5000, 'udp');
  if (udp && !udp.error && !udp.reachable) return '';
  if (outsideFacts.vpn && !outsideFacts.behindVpn) {
    return stepHtml(dot('wait'), 'Включён VPN', escapeHtml(outsideFacts.vpnLater
      ? 'С улицы телефон может не дойти. Запусти ярлык «Запустить трансляцию» ещё раз'
      : `С улицы телефон может не дойти. Выключи VPN и ${RESTART}`));
  }
  if (outsideFacts.mobile && !outsideFacts.proof) {
    return stepHtml(dot('wait'), 'Компьютер на мобильном интернете', 'Дома всё работает, а с улицы оператор обычно не пускает. Нужен проводной интернет');
  }
  return '';
}

async function refreshOutside() {
  try {
    const res = await fetch('/api/outside');
    if (!res.ok) return;
    const next = await res.json();
    const brief = (v) => JSON.stringify(v && { ...v, proof: Boolean(v.proof) });
    const different = brief(next) !== brief(outsideFacts);
    const moved = outsideFacts && next.changed !== outsideFacts.changed;
    setOutsideFacts(next);
    if (moved) refreshConnections(); // адрес сменился, пока страница открыта, — код нужен новый
    else if (different) renderFlowList();
  } catch (e) {
    // панель не отвечает — об этом скажет карточка «Сейчас»
  }
}

setInterval(refreshOutside, OUTSIDE_POLL_MS);
