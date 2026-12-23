// Образ панели собирается из перечисленных файлов: забыл новый — панель у людей не запустится.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');

test('все свои файлы, которые нужны server.js, есть в Dockerfile', () => {
  const docker = fs.readFileSync(path.join(__dirname, 'Dockerfile'), 'utf8');
  const need = new Set(['server.js']);
  for (const file of need) {
    const text = fs.readFileSync(path.join(__dirname, file), 'utf8');
    for (const [, name] of text.matchAll(/require\('\.\/([\w-]+)'\)/g)) need.add(`${name}.js`);
  }
  assert.ok(need.size > 10);
  assert.deepEqual([...need].filter((f) => !new RegExp(`(^|\\s)${f.replace('.', '\\.')}(\\s|$)`, 'm').test(docker)), []);
});
