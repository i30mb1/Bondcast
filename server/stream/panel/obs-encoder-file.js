// Настройки кодера расширенного режима OBS лежат не в профиле, а рядом — в
// streamEncoder.json, и через obs-websocket до них не достать. Папка профилей OBS
// проброшена в панель (docker-compose.yml), поэтому читаем и пишем файл сами. OBS
// перечитывает его при каждом старте трансляции (AdvancedOutput::UpdateStreamSettings).
//
// В той же папке лежит service.json с ключом трансляции — его не открываем никогда.
const fs = require('fs');
const path = require('path');

const FILE = 'streamEncoder.json';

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
  function folders(profile) {
    let names;
    try {
      names = fs.readdirSync(dir, { withFileTypes: true }).filter((d) => d.isDirectory()).map((d) => d.name);
    } catch (e) {
      return [];
    }
    return names.map((name) => {
      try {
        return { folder: path.join(dir, name), ini: parseIni(fs.readFileSync(path.join(dir, name, 'basic.ini'), 'utf8')) };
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
      return parseIni(fs.readFileSync(path.join(folder, 'basic.ini'), 'utf8'))[key] === value;
    } catch (e) {
      return false;
    }
  }

  return { find, read, write, hasMark };
}

module.exports = { createEncoderFile, parseIni };
