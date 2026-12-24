// Состояние в JSON-файлах: запись — временный файл и переименование, поэтому половины файла на диске не бывает.
const fs = require('fs');
const path = require('path');

function createJsonFiles({ dir, log }) {
  const at = (name) => path.join(dir, name);

  function write(name, value) {
    fs.writeFileSync(at(`${name}.tmp`), JSON.stringify(value, null, 1));
    fs.renameSync(at(`${name}.tmp`), at(name));
  }

  // undefined — файла нет, null — испорчен.
  function read(name) {
    let text;
    try {
      text = fs.readFileSync(at(name), 'utf8');
    } catch (e) {
      if (e.code === 'ENOENT') return undefined;
      throw e;
    }
    try {
      return JSON.parse(text);
    } catch (e) {
      fs.renameSync(at(name), at(`${name}.broken`));
      log('error', `${name} испорчен, начинаю заново: ${e.message}`);
      return null;
    }
  }

  return { write, read };
}

module.exports = { createJsonFiles };
