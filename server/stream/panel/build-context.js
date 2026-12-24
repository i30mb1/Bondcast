// Отпечаток исходников тяжёлого образа. Собирается он один раз по кнопке, поэтому после обновления Bondcast на диске лежат
// новые исходники, а образ остаётся старый. Отпечаток кладём меткой в образ при сборке и потом сверяем с диском.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

// null — исходников не видно, сверять не с чем.
function fingerprint(dir, files) {
  const hash = crypto.createHash('sha256');
  const walk = (rel) => {
    const full = path.join(dir, rel);
    if (fs.statSync(full).isDirectory()) {
      for (const name of fs.readdirSync(full).sort()) {
        if (name === '__pycache__' || name.endsWith('.pyc')) continue;
        walk(path.posix.join(rel, name));
      }
      return;
    }
    hash.update(`${rel}|`);
    hash.update(fs.readFileSync(full));
    hash.update('|');
  };
  try {
    files.forEach(walk);
    return hash.digest('hex').slice(0, 16);
  } catch (e) {
    return null;
  }
}

module.exports = { fingerprint };
