// Запрос к OBS с пределом ожидания. Сама библиотека предела не ставит: на зависшем OBS ответа не будет никогда, и возврат
// сцены молча пропал бы. А закроют OBS посреди запроса — она молчит так же, хотя ждать уже нечего.
const USUAL_MS = 5000;

function createObsCall({ obs, link, usualMs = USUAL_MS }) {
  let patient = 0; // сколько идёт правок с долгим пределом
  let dropped = false; // связь рвём сами: OBS завис, а не закрылся

  return async function obsCall(requestType, requestData, timeoutMs = usualMs) {
    const client = await link.ensure();
    dropped = false;
    const isPatient = timeoutMs > usualMs;
    if (isPatient) patient += 1;
    let timer;
    let onClosed;
    try {
      return await Promise.race([
        client.call(requestType, requestData),
        new Promise((_, reject) => {
          // noAnswer — не отказ: замерший OBS выполнит запрос, когда оживёт (obs-picture.js, obs-camera.js).
          const silent = (message, extra) => reject(Object.assign(new Error(message), { noAnswer: true, ...extra }));
          const slow = `OBS не ответил на ${requestType} за ${timeoutMs / 1000} с`;
          onClosed = () => (dropped ? silent(slow) : silent('OBS закрылся', { closed: true }));
          obs.on('ConnectionClosed', onClosed);
          timer = setTimeout(() => {
            silent(slow);
            // Рвём связь, чтобы следующий вызов подключился заново. Но не посреди правки: простой вопрос оборвал бы её на полпути.
            if (!isPatient && patient) return;
            dropped = true;
            link.drop();
          }, timeoutMs);
        }),
      ]);
    } finally {
      clearTimeout(timer);
      obs.off('ConnectionClosed', onClosed);
      if (isPatient) patient -= 1;
    }
  };
}

module.exports = { createObsCall };
