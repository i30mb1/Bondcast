// Приёмник данных обязателен для эфира: по нему телефон дома узнаёт свой сервер. Лежит он — телефон висит на
// «Подключение…», поэтому говорим об этом первым шагом подключения, с кнопкой, а не только в «Данных об эфире».
const RECEIVER_POLL_MS = 10 * 1000;

let receiver = null; // ответ /api/receiver; null — ещё не спросили

function receiverBroken() {
  return Boolean(receiver && receiver.ok === false);
}

// Отдельной функцией, чтобы состояние можно было подставить в тесте.
function setReceiver(value) {
  receiver = value;
}

// Парой слов для меню слева.
function receiverProblem() {
  return receiverBroken() ? 'приёмник не работает' : '';
}

function receiverStepHtml() {
  if (!receiverBroken()) return '';
  const local = receiver.local || {};
  // hostListening: приёмник не ответил самой панели, значит, причина на этом компьютере, а не в роутере.
  const dx = diagnoseClosed({ port: 5000, proto: 'tcp' }, { local: { ...local, hostListening: false } }, []);
  // Порт освободили — поднимать приёмник можно прямо отсюда.
  const retry = local.found && !local.running ? serviceFixButton('Попробовать снова', local.container, 'start', 5000) : '';
  return errorStepHtml('Телефон не узнает этот сервер', escapeHtml(`Не работает приёмник данных, без него эфир может не начаться. ${dx.hint}`),
    (dx.actions || retry) + (dx.howto || ''));
}

async function receiverPoll() {
  let next;
  try {
    const res = await fetch('/api/receiver');
    if (!res.ok) return;
    next = await res.json();
  } catch (e) {
    return; // панель не отвечает — об этом страница говорит сама
  }
  const cameBack = receiverBroken() && next.ok;
  const changed = JSON.stringify(next) !== JSON.stringify(receiver);
  setReceiver(next);
  // Пароль в код попадает от приёмника: поднялся — код нужен новый.
  if (cameBack) refreshConnections();
  else if (changed) renderFlowList();
}

setInterval(receiverPoll, RECEIVER_POLL_MS);
