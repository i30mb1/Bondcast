// Справка для карточки «Сейчас» с пределом ожидания. OBS завис, интернет пропал — ответ идёт секунды, а страница, не
// дождавшись, решила бы, что молчит сама панель. Поэтому ждём чуть-чуть и отдаём прошлый ответ, а новый подхватим потом.

// ask() — сама справка, она может и упасть. everyMs — как часто переспрашивать, keepMs — сколько жить прошлому ответу.
function createSoon({ ask, waitMs = 700, everyMs = 0, keepMs = 60 * 1000, now = Date.now }) {
  let asked = -Infinity;
  let value = null;
  let gotAt = -Infinity;
  let inFlight = null;

  return async function soon({ force = false } = {}) {
    if (!inFlight && (force || now() - asked >= everyMs)) {
      asked = now();
      inFlight = Promise.resolve().then(ask)
        .then((answer) => { if (answer != null) { value = answer; gotAt = now(); } }, () => {})
        .finally(() => { inFlight = null; });
    }
    if (inFlight) {
      let timer;
      await Promise.race([inFlight, new Promise((r) => { timer = setTimeout(r, waitMs); })]);
      clearTimeout(timer);
    }
    return now() - gotAt < keepMs ? value : null;
  };
}

// Обещание с пределом: сам вызов не отменяем, только перестаём ждать.
function within(promise, ms, message) {
  let timer;
  return Promise.race([promise, new Promise((_, reject) => { timer = setTimeout(() => reject(new Error(message)), ms); })])
    .finally(() => clearTimeout(timer));
}

module.exports = { createSoon, within };
