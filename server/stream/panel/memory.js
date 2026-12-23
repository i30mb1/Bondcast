// Мелочи, которые карточка «Сейчас» помнит между запусками панели: был ли уже телефон, какой адрес он знает, что человек
// остановил сам. Лежит в /data; файла нет или он испорчен — просто начинаем с пустого.
const fs = require('fs');
const path = require('path');

function createMemory(file) {
  let data = {};
  try {
    const read = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (read && typeof read === 'object' && !Array.isArray(read)) data = read;
  } catch (e) {
    // первый запуск
  }

  function set(key, value) {
    if (JSON.stringify(data[key]) === JSON.stringify(value)) return;
    data[key] = value;
    try {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(`${file}.tmp`, JSON.stringify(data, null, 2));
      fs.renameSync(`${file}.tmp`, file);
    } catch (e) {
      // диск недоступен — до перезапуска хватит и памяти процесса
    }
  }

  return { get: (key) => data[key], set };
}

module.exports = { createMemory };
