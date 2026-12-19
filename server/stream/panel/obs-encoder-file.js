// Настройки кодера расширенного режима OBS лежат не в профиле, а рядом — в
// streamEncoder.json, и через obs-websocket до них не достать. Папка профилей OBS
// проброшена в панель (docker-compose.yml), поэтому читаем и пишем файл сами. OBS
// перечитывает его при каждом старте трансляции (AdvancedOutput::UpdateStreamSettings).
//
// basic.ini OBS при каждой правке параметра пишет поверх старого: убили его в этот миг — файл
// пуст, и OBS открывает профиль с настройками по умолчанию. Поэтому перед правкой кладём
// копию. Лежит она тут же, а не в /data: в basic.ini бывает вход в Twitch, разносить его незачем.
//
// В той же папке лежит service.json с ключом трансляции — его не открываем никогда.
const fs = require('fs');
const path = require('path');

const FILE = 'streamEncoder.json';
const INI = 'basic.ini';
const COPY = `${INI}.bondcast`;

function parseIni(text) {
  const out = {};
  let section = '';
  for (const raw of String(text).replace(/^\uFEFF/, '').split(/\r?\n/)) {
    const head = /^\[(.+)\]$/.exec(raw.trim());
    if (head) { section = head[1]; continue; }
    const eq = raw.indexOf('=');
    if (eq > 0) out[`${section}.${raw.slice(0, eq)}`] = raw.slice(eq + 1);
  }
  return out;
}

function createEncoderFile({ dir }) {
  // Папка профиля по его имени: сама папка может называться иначе («Мой_профиль»).
  function folders(profile, file = INI) {
    let names;
    try {
      names = fs.readdirSync(dir, { withFileTypes: true }).filter((d) => d.isDirectory()).map((d) => d.name);
    } catch (e) {
      return [];
    }
    return names.map((name) => {
      try {
        return { folder: path.join(dir, name), ini: parseIni(fs.readFileSync(path.join(dir, name, file), 'utf8')) };
      } catch (e) {
        return null;
      }
    }).filter((f) => f && f.ini['General.Name'] === profile);
  }

  // На компьютере может стоять второй OBS (портативный) с таким же именем профиля.
  // Для показа хватает сверки значений; перед записью — ещё и метка (hasMark).
  function find(profile, params) {
    const same = folders(profile).filter(({ ini }) => Object.entries(params)
      .every(([key, value]) => ini[key] === undefined || ini[key] === String(value ?? '')));
    return same.length === 1 ? same[0].folder : null;
  }

  function read(folder) {
    let text = null;
    try {
      text = fs.readFileSync(path.join(folder, FILE), 'utf8');
    } catch (e) {
      if (e.code !== 'ENOENT') return null;
    }
    if (text === null) return { text: null, data: {} };
    try {
      return { text, data: JSON.parse(text.replace(/^\uFEFF/, '')) };
    } catch (e) {
      return null; // битый файл — не наше дело его чинить
    }
  }

  // text === null — файла раньше не было.
  function write(folder, text) {
    const file = path.join(folder, FILE);
    if (text === null) {
      fs.rmSync(file, { force: true });
      return;
    }
    fs.writeFileSync(`${file}.bondcast`, text);
    fs.renameSync(`${file}.bondcast`, file);
  }

  // Тот ли это OBS: метку пишет сам OBS через obs-websocket, мы ищем её в файле.
  function hasMark(folder, key, value) {
    try {
      return readIni(folder)[key] === value;
    } catch (e) {
      return false;
    }
  }

  const readIni = (folder, file = INI) => parseIni(fs.readFileSync(path.join(folder, file), 'utf8'));
  // Потерянный профиль: файл пуст или в нём одно имя, которое OBS дописал при запуске.
  const hasSettings = (ini) => Object.keys(ini).some((key) => /^(Output|SimpleOutput|AdvOut|Video)\./.test(key));

  function copyWhole(from, to) {
    fs.copyFileSync(from, `${to}.new`); // .tmp рядом пишет сам OBS
    fs.renameSync(`${to}.new`, to);
  }

  function keepCopy(folder) {
    if (hasSettings(readIni(folder))) copyWhole(path.join(folder, INI), path.join(folder, COPY));
  }

  // Профиль, от настроек которого осталась только наша копия. Имя папки совпадало с именем
  // профиля — OBS открыл его же, пустым. Не совпадало — завёл рядом новый, а прежний держит
  // в списке под именем папки.
  function findLost(profile) {
    for (const { folder, ini: copy } of folders(profile, COPY)) {
      try {
        const ini = readIni(folder);
        if (!hasSettings(ini)) return { folder, copy, name: ini['General.Name'] || path.basename(folder) };
      } catch (e) { /* файла нет вовсе — профиль удалили сами */ }
    }
    return null;
  }

  const putCopyBack = (folder) => copyWhole(path.join(folder, COPY), path.join(folder, INI));
  const dropCopy = (folder) => fs.rmSync(path.join(folder, COPY), { force: true });

  return { find, read, write, hasMark, keepCopy, findLost, putCopyBack, dropCopy };
}

module.exports = { createEncoderFile, parseIni };
