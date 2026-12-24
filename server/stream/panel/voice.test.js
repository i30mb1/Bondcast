// Голос для сообщений: установка, включение, обновление и слова для человека. Docker поддельный.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const express = require('express');
const { createVoice, mountVoice, spec, IMAGE, CONTAINER, LABEL, CONTEXT_FILES } = require('./voice');
const { createMemory } = require('./memory');
const { ownPageOnly } = require('./own-page');

const ROOT = path.join(__dirname, '..');
const GB = 1e9;
const gone = () => Object.assign(new Error('no such thing'), { statusCode: 404 });
const until = async (done) => { for (let i = 0; i < 400; i++) { if (await done()) return; await new Promise((r) => { setTimeout(r, 5); }); } assert.fail('не дождались'); };

// Образы, контейнеры и сборка в памяти. card — что скажет nvidia-smi, или ошибка запуска.
function fakeDocker() {
  const d = { images: {}, boxes: {}, made: [], builds: [], removedImages: [], card: '12282, 8.9, 617.14\r\n', startError: null, count: 0 };
  const box = (name) => ({
    async inspect() { if (!d.boxes[name]) throw gone(); return d.boxes[name]; },
    async remove() { if (!d.boxes[name]) throw gone(); delete d.boxes[name]; },
    async start() {
      const error = d.made.at(-1).name ? d.startError : d.card instanceof Error && d.card;
      if (error) throw error;
      d.boxes[name].State.Running = true;
    },
    async wait() {},
    async logs() { return Buffer.from(d.card); },
  });
  d.docker = {
    getImage: (name) => ({
      async inspect() { if (!d.images[name]) throw gone(); return d.images[name]; },
      async remove() {
        if (Object.values(d.boxes).some((b) => b.Image === name)) throw Object.assign(new Error('image is being used'), { statusCode: 409 });
        d.removedImages.push(name);
      },
    }),
    getContainer: box,
    async createContainer(o) {
      d.made.push(o);
      const name = o.name || 'probe';
      d.boxes[name] = { Image: o.name ? d.images[o.Image].Id : '', State: { Running: false, Restarting: false }, RestartCount: 0 };
      return box(name);
    },
    // Сборка идёт, пока тест не скажет строки и не закончит её: lines([...]), end(ошибка).
    async buildImage(source, options) {
      const b = { source, options };
      d.builds.push(b);
      b.lines = (list) => list.forEach((stream) => b.event({ stream }));
      b.end = (error) => {
        if (error) b.event({ error });
        else d.images[options.t] = { Id: `sha-${d.count += 1}`, Config: { Labels: options.labels } };
        b.done(null); // настоящий followProgress ошибку сборки не передаёт
      };
      return b;
    },
    modem: { followProgress(b, done, event) { Object.assign(b, { done, event }); } },
  };
  return d;
}

function stand(t, more = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'voice-'));
  const context = path.join(dir, 'voice');
  for (const name of CONTEXT_FILES) {
    fs.mkdirSync(path.join(context, name), { recursive: true });
  }
  fs.writeFileSync(path.join(context, 'app/main.py'), 'раз');
  const s = Object.assign(fakeDocker(), { dir, context, answer: { ready: true, failed: '' }, disk: { '/': 900 * GB, '/obs-profiles': 900 * GB }, log: [], time: 0 });
  s.create = () => createVoice({
    docker: s.docker, memory: createMemory(path.join(dir, 'voice.json')), logger: { log: (...a) => s.log.push(a.join(' ')) }, gpuImage: 'srs', context, now: () => s.time,
    health: async () => { if (!s.answer) throw new Error('молчит'); return s.answer; }, free: async (disk) => s.disk[disk], ...more,
  });
  s.voice = s.create();
  s.state = async () => (await s.voice.status()).state;
  s.install = async () => { await s.voice.install(); await until(() => s.builds.at(-1) && s.builds.at(-1).event); return s.builds.at(-1); };
  s.ready = async () => { (await s.install()).end(); await until(async () => await s.state() === 'ready'); };
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return s;
}

test('установка: шаги и проценты, потом голос работает сам', async (t) => {
  const s = stand(t);
  assert.deepEqual(await s.voice.status(), { step: null, percent: null, error: null, works: false, outdated: false, installed: false, on: false, state: 'not_installed' });
  const b = await s.install();
  assert.deepEqual(b.source, { context: s.context, src: CONTEXT_FILES });
  const seen = async () => { const { state, step, percent } = await s.voice.status(); return [state, step, percent]; };
  assert.deepEqual(await seen(), ['installing', 'Готовлюсь', null]);
  b.lines(['Step 5/17 : RUN echo "[step 1/4]" && pip install\n', '[step 1/4]\n']);
  assert.deepEqual(await seen(), ['installing', 'Скачиваю PyTorch', null]);
  b.lines(['[step 2/4]\n[3%]\n[4', '%]\n']);
  assert.deepEqual(await seen(), ['installing', 'Скачиваю голос', 4]);
  b.lines(['[step 3/4]\n']);
  assert.deepEqual(await seen(), ['installing', 'Скачиваю ударения', null]);
  await assert.rejects(s.voice.install(), /уже устанавливается/);
  await assert.rejects(s.voice.turnOn(), /ещё устанавливается/);
  b.end();
  await until(async () => await s.state() === 'ready');
  assert.equal((await s.voice.status()).works, true);
  assert.deepEqual(s.made.at(-1), spec());
  assert.equal(s.builds.length, 1);
});

test('голос грузится, не загрузился, упал', async (t) => {
  const s = stand(t);
  s.answer = null;
  (await s.install()).end();
  await until(async () => await s.state() === 'starting');
  s.answer = { ready: false, failed: '' };
  assert.equal(await s.state(), 'starting');
  s.answer = { ready: false, failed: 'memory' };
  assert.match((await s.voice.status()).error, /памяти видеокарты/);
  s.answer = null;
  s.boxes[CONTAINER].RestartCount = 9;
  assert.equal(await s.state(), 'failed');
  s.boxes[CONTAINER].State.Running = false;
  assert.match((await s.voice.status()).error, /остановлен/);
  s.answer = { ready: true };
  await s.voice.turnOn();
  assert.equal(await s.state(), 'ready');
});

test('выбор помнит: выключенный не встаёт, включённый возвращается после перезапуска', async (t) => {
  const s = stand(t);
  await assert.rejects(s.voice.turnOn(), /Сначала установи/);
  await s.ready();
  delete s.boxes[CONTAINER]; // start.bat убрал
  s.voice = s.create();
  await s.voice.start();
  assert.equal(await s.state(), 'ready');
  const made = s.made.length;
  await s.voice.start(); // работает — не трогаем
  assert.equal(s.made.length, made);
  await s.voice.turnOff();
  assert.deepEqual([await s.state(), s.boxes[CONTAINER]], ['off', undefined]);
  s.voice = s.create();
  await s.voice.start();
  assert.equal(await s.state(), 'off');
});

test('новые исходники: прежний голос работает, пока не собран новый', async (t) => {
  const s = stand(t);
  await s.ready();
  fs.writeFileSync(path.join(s.context, 'app/main.py'), 'два');
  const seen = async () => { const { state, works } = await s.voice.status(); return [state, works]; };
  assert.deepEqual(await seen(), ['outdated', true]);
  const old = s.boxes[CONTAINER];
  let b = await s.install();
  assert.deepEqual(await seen(), ['installing', true]);
  b.end('The command returned a non-zero code: 1');
  await until(async () => await s.state() === 'failed');
  assert.equal((await s.voice.status()).works, true);
  assert.equal(s.boxes[CONTAINER], old);
  b = await s.install();
  b.end();
  await until(async () => await s.state() === 'ready');
  assert.notEqual(s.boxes[CONTAINER], old);
  assert.deepEqual(s.removedImages, [old.Image]);
  await s.voice.turnOff();
  fs.writeFileSync(path.join(s.context, 'app/main.py'), 'три');
  const { state, outdated } = await s.voice.status();
  assert.deepEqual([state, outdated], ['off', true]);
});

test('прежний образ не остаётся: голос выключен, новый не запустился, образ тот же', async (t) => {
  const s = stand(t);
  await s.ready();
  await s.voice.turnOff();
  fs.writeFileSync(path.join(s.context, 'app/main.py'), 'два');
  s.startError = new Error('порт занят');
  (await s.install()).end();
  await until(async () => await s.state() === 'failed');
  assert.deepEqual(s.removedImages, ['sha-1']);
  fs.writeFileSync(path.join(s.context, 'app/main.py'), 'три');
  (await s.install()).end();
  await until(() => s.removedImages.length === 2);
  assert.deepEqual(s.removedImages, ['sha-1', 'sha-2']);
  s.startError = null;
  await s.voice.turnOn();
  const b = await s.install(); // ничего не изменилось: Docker отдаёт тот же образ
  s.count -= 1;
  b.end();
  await until(async () => await s.state() === 'ready');
  assert.deepEqual(s.removedImages, ['sha-1', 'sha-2']);
});

test('«включить» пересоздаёт контейнер, который жив, но сломан', async (t) => {
  const s = stand(t);
  await s.ready();
  const made = () => s.made.filter((o) => o.name).length;
  await s.voice.turnOn();
  assert.equal(made(), 1); // работает — не трогаем
  s.answer = { ready: false, failed: 'memory' };
  await s.voice.start();
  assert.equal(made(), 1); // панель сама не дёргает: голос пробует снова без неё
  await s.voice.turnOn();
  assert.equal(made(), 2);
  s.answer = null;
  await s.voice.turnOn();
  assert.equal(made(), 2); // ещё грузится
  s.boxes[CONTAINER].RestartCount = 9;
  await s.voice.turnOn();
  assert.deepEqual([made(), await s.state()], [3, 'starting']);
});

test('выключили посреди установки — сам не включится', async (t) => {
  const s = stand(t);
  const b = await s.install();
  await s.voice.turnOff();
  b.end();
  await until(async () => await s.state() === 'off');
  assert.equal(s.boxes[CONTAINER], undefined);
});

test('не собралось — причина простыми словами', async (t) => {
  const s = stand(t);
  const cases = [
    [['модель не скачалась: model.safetensors: No space left on device\n'], 'non-zero code: 1', /места на диске/],
    [["ERROR: [Errno 28] No space left on device\n"], 'non-zero code: 1', /места на диске/],
    [['модель не скачалась: config.json: ответ 503\n'], 'non-zero code: 1', /интернет/],
    [['модель не скачалась: https://huggingface.co/a/b: ответ 404\n'], 'non-zero code: 1', /новая версия Bondcast/],
    [['config.json: ответ 503, продолжаю\n', 'модель не скачалась: config.json: файл не тот, sha256 не сошлась дважды\n'], 'non-zero code: 1', /новая версия Bondcast/],
    [[], 'Get "https://registry-1.docker.io/v2/": net/http: TLS handshake timeout', /интернет/],
    [['Successfully installed networkx-3.4.2\n', 'SyntaxError\n'], 'non-zero code: 1', /журнале/],
  ];
  for (const [lines, error, said] of cases) {
    const b = await s.install();
    b.lines(lines);
    b.end(error);
    await until(async () => await s.state() === 'failed');
    assert.match((await s.voice.status()).error, said);
  }
  const b = await s.install();
  b.done(null); // Docker перезапустили: ни ошибки, ни образа
  await until(async () => await s.state() === 'failed');
});

test('видеокарта: нет, стара, мала, старый драйвер', async (t) => {
  const s = stand(t);
  const cards = [[new Error('nvidia-container-cli: initialization error: no adapters were found'), /Не вижу/], ['6144, 6.1, 591.10', /старовата/], ['4096, 8.6, 617.14', /памяти/], ['8192, 8.6, 566.36', /драйвер/], ['', /Не вижу/]];
  for (const [card, said] of cards) {
    s.card = card;
    s.time += 60_000;
    const { state, error } = await s.voice.status();
    assert.equal(state, 'no_gpu');
    assert.match(error, said);
    await assert.rejects(s.voice.install(), said);
  }
  assert.equal(s.builds.length, 0);
  s.card = '12282, 8.9, 617.14';
  assert.equal(await s.state(), 'no_gpu'); // минуту помним
  s.time += 60_000;
  assert.equal(await s.state(), 'not_installed');
  const probes = s.made.length;
  assert.equal(await s.state(), 'not_installed');
  assert.equal(s.made.length, probes);
  assert.equal(s.boxes.probe, undefined);
});

test('узнать про карту не вышло — не врём, что её нет', async (t) => {
  const s = stand(t);
  s.card = new Error('No such image: srs');
  assert.equal(await s.state(), 'not_installed');
});

test('карта пропала при включении', async (t) => {
  const s = stand(t);
  await s.ready();
  await s.voice.turnOff();
  s.startError = new Error('could not select device driver "nvidia" with capabilities: [[gpu]]');
  await assert.rejects(s.voice.turnOn(), /Не вижу видеокарту/);
  assert.equal(await s.state(), 'failed');
});

test('мало места: у Docker — нельзя, у Windows — решает человек', async (t) => {
  const s = stand(t);
  s.disk['/'] = 5 * GB;
  await assert.rejects(s.voice.install({ anyway: true }), /места на диске/);
  s.disk = { '/': 900 * GB, '/obs-profiles': 5 * GB };
  await assert.rejects(s.voice.install(), (e) => e.more.canAnyway === true);
  assert.equal(await s.state(), 'not_installed');
  await s.voice.install({ anyway: true });
  assert.equal(await s.state(), 'installing');
});

test('адреса: ответ — новое состояние, с чужого сайта не нажать', async (t) => {
  const s = stand(t);
  const app = express();
  app.use(express.json());
  app.use('/api', ownPageOnly);
  mountVoice(app, s.voice);
  const web = await new Promise((resolve) => { const w = http.createServer(app).listen(0, '127.0.0.1', () => resolve(w)); });
  t.after(() => { web.closeAllConnections(); web.close(); });
  const ask = async (what, headers) => { const res = await fetch(`http://127.0.0.1:${web.address().port}/api/voice/${what}`, what === 'status' ? {} : { method: 'POST', headers }); return [res.status, await res.json()]; };
  assert.equal((await ask('status'))[1].state, 'not_installed');
  assert.equal((await ask('install', { origin: 'https://evil.example' }))[0], 403);
  const [code, { error }] = await ask('on');
  assert.deepEqual([code, error], [409, 'Сначала установи голос']);
  assert.equal((await ask('install'))[1].state, 'installing');
  assert.equal((await ask('install'))[0], 409);
  await until(() => s.builds[0] && s.builds[0].event);
  s.builds[0].end();
  await until(async () => (await ask('status'))[1].state === 'ready');
  assert.equal((await ask('off'))[1].state, 'off');
  assert.equal((await ask('on'))[1].state, 'ready');
});

test('контейнер такой же, как в docker-compose.yml, исходники есть у панели и в установщике', () => {
  const text = fs.readFileSync(path.join(ROOT, 'docker-compose.yml'), 'utf8').replace(/\r/g, '');
  const block = /\n {2}voice-worker:\n([\s\S]*?)(?=\n\n|\n {2}\S)/.exec(text)[1];
  const { HostConfig: h } = spec();
  for (const line of [`image: ${IMAGE}`, `container_name: ${CONTAINER}`, `restart: ${h.RestartPolicy.Name}`, 'profiles: ["voice"]', 'read_only: true', 'init: true', `cap_drop: [${h.CapDrop}]`, `"${h.SecurityOpt}"`,
    `mem_limit: ${h.Memory / 1024 ** 3}g`, `pids_limit: ${h.PidsLimit}`, `"/tmp:${h.Tmpfs['/tmp']}"`]) assert.ok(block.includes(line), line);
  assert.doesNotMatch(block, /ports:/);
  assert.match(text, /- \.\/voice:\/build-context\/voice:ro/);
  for (const name of CONTEXT_FILES) assert.ok(fs.existsSync(path.join(ROOT, 'voice', name)), name);
  const dockerfile = fs.readFileSync(path.join(ROOT, 'voice/Dockerfile'), 'utf8');
  for (const [, name] of dockerfile.matchAll(/^COPY (\S+)/gm)) assert.ok(CONTEXT_FILES.includes(name), name);
  assert.equal([...dockerfile.matchAll(/\[step \d\/4\]/g)].length, 4);
  assert.match(fs.readFileSync(path.join(ROOT, 'installer/setup.iss'), 'utf8'), /Source: "\.\.\\voice\\\*"/);
  assert.match(fs.readFileSync(path.join(ROOT, 'start.bat'), 'utf8'), /docker rm -f .*voice-worker/);
  assert.equal(LABEL, 'bondcast.voice.fingerprint');
});
