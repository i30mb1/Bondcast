// Какому времени на часах сервера соответствует место в записи. Одним сдвигом на весь
// файл не обойтись: после провала связи SRS стягивает метки кадров вплотную, и запись
// становится короче эфира ровно на тех местах, ради которых её и смотрят.
const WINDOW_MS = 5000;
const DRIFT_MS = 300; // меньше — обычная неравномерность доставки
const CUT_MS = 1000;
const MAX_MARKS = 2000;

// marks — [[место, начало], …]: с этого места записи её 0:00 приходится на «начало», мс.
function createTimeline() {
  const marks = [];
  let win = null; // { from, start } — start: самая быстрая доставка за отрезок

  // Первые кадры SRS отдаёт пачкой из запаса, с опозданием, поэтому верим самым быстрым:
  // тот же приём, что с часами телефона.
  function commit() {
    const last = marks[marks.length - 1];
    if (marks.length < MAX_MARKS && (!last || Math.abs(win.start - last[1]) > DRIFT_MS)) marks.push([win.from, win.start]);
    win = null;
  }

  return {
    push(pos, at) {
      const start = at - pos;
      // Скачок: кадры пропали. Отрезок закрываем сразу, чтобы место скачка не размазалось.
      if (win && (pos - win.from >= WINDOW_MS || start > win.start + CUT_MS)) commit();
      if (!win) win = { from: pos, start };
      else win.start = Math.min(win.start, start);
    },
    marks() {
      const last = marks[marks.length - 1];
      if (!win || (last && Math.abs(win.start - last[1]) <= DRIFT_MS)) return marks.slice();
      return [...marks, [win.from, win.start]];
    },
  };
}

module.exports = { createTimeline };
