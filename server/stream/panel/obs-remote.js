// Пульт OBS с телефона: просьбы приносит контейнер telemetry (он принял их с подписью, telemetry/obs-remote.js),
// выполняет панель — связь с OBS и пароль уже у неё. Можно ровно то, что ниже, и ничего больше.
const crypto = require('crypto');

const LOOK_MS = 8000; // меньше, чем ждёт telemetry: OBS завис — телефон узнает об этом, а не об обрыве
const DONE_MS = 5000; // эфир считается начатым, когда OBS соединился с площадкой
const CHECK_MS = 500;

const panelKey = (password) => crypto.createHmac('sha256', Buffer.from(password, 'utf8')).update('v1-panel-obs').digest('hex');

function sameKey(given, password) {
  const digest = (s) => crypto.createHash('sha256').update(String(s || '')).digest();
  return crypto.timingSafeEqual(digest(given), digest(panelKey(password)));
}

function createObsRemote({ obsCall, link, logger, limitMs = LOOK_MS, doneMs = DONE_MS, checkMs = CHECK_MS }) {
  const actions = {
    scene: (to) => obsCall('SetCurrentProgramScene', { sceneName: to }),
    stream: (to) => obsCall(to ? 'StartStream' : 'StopStream'),
    record: (to) => obsCall(to ? 'StartRecord' : 'StopRecord'),
  };
  const words = {
    scene: (to) => `сцена «${to}»`,
    stream: (to) => (to ? 'начать эфир' : 'закончить эфир'),
    record: (to) => (to ? 'начать запись' : 'закончить запись'),
  };

  async function look() {
    const [scenes, stream, record, stats] = await Promise.all([
      obsCall('GetSceneList'), obsCall('GetStreamStatus'), obsCall('GetRecordStatus'), obsCall('GetStats'),
    ]);
    return {
      state: 'ready',
      // OBS отдаёт сцены снизу вверх
      scenes: scenes.scenes.map((s) => s.sceneName).reverse(),
      scene: scenes.currentProgramSceneName || '',
      stream: { on: stream.outputActive, time: stream.outputTimecode, bytes: stream.outputBytes },
      record: { on: record.outputActive, time: record.outputTimecode },
      stats: {
        cpu: stats.cpuUsage,
        fps: stats.activeFps,
        lagged: stats.renderSkippedFrames,
        rendered: stats.renderTotalFrames,
        dropped: stats.outputSkippedFrames,
        sent: stats.outputTotalFrames,
      },
    };
  }

  // OBS принимает «начать эфир» и без аккаунта, а ошибку показывает своим окном. Поэтому верим не ответу, а тому, что вышло.
  async function isDone(action) {
    if (action.do === 'scene') return true;
    const question = action.do === 'stream' ? 'GetStreamStatus' : 'GetRecordStatus';
    const until = Date.now() + doneMs;
    for (;;) {
      if ((await obsCall(question)).outputActive === action.to) return true;
      // С задержкой эфира в OBS «Стоп» принят, но идёт, пока зрители не досмотрят хвост: это не отказ.
      if (Date.now() >= until) return !action.to;
      await new Promise((resolve) => { setTimeout(resolve, checkMs); });
    }
  }

  async function run(action) {
    let failed = false;
    if (action.do !== 'look') {
      const what = words[action.do](action.to);
      try {
        await actions[action.do](action.to);
        failed = !(await isDone(action));
        logger.log('panel', failed ? 'warn' : 'info', `пульт с телефона: ${what}${failed ? ' — OBS команду принял, но не выполнил' : ''}`);
      } catch (e) {
        if (e.noAnswer) throw e;
        failed = true;
        logger.log('panel', 'warn', `пульт с телефона: ${what} — не вышло: ${e.message}`);
      }
    }
    const seen = await look();
    // «Начать» при идущем эфире OBS тоже не берёт, но человек получил, что хотел.
    const asWanted = action.do !== 'scene' && action.do !== 'look' && seen[action.do].on === action.to;
    return failed && !asWanted ? { ...seen, failed } : seen;
  }

  // null — просьба непонятная.
  return async function handle(action) {
    const known = action && (action.do === 'look' || Object.hasOwn(actions, action.do));
    if (!known) return null;
    let timer;
    try {
      return await Promise.race([
        run(action),
        new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('OBS молчит')), limitMs); }),
      ]);
    } catch (e) {
      const { state, sure } = link.view();
      // Связь есть, а ответа нет — OBS завис. Порт молчит и раньше не отвечал — связь, похоже, ещё не включали.
      if (state === 'ready') return { state: 'unknown' };
      return { state: state === 'closed' && !sure ? 'disabled' : state };
    } finally {
      clearTimeout(timer);
    }
  };
}

// До авторизации панели: логина у контейнера нет, вместо него ключ.
function mountObsRemote(app, { handle, getPassword }) {
  let known = null; // после любой заминки панель десять секунд не спрашивает пароль, а команду ждать не заставишь
  app.post('/api/obs/remote', async (req, res) => {
    if (req.headers.origin || !req.is('application/json')) return res.status(403).json({ error: 'не с сервера' });
    known = (await getPassword()) || known;
    if (!known || !sameKey(req.headers['x-bondcast-key'], known)) return res.status(403).json({ error: 'другой ключ' });
    const seen = await handle(req.body);
    return seen ? res.json(seen) : res.status(400).json({ error: 'непонятная просьба' });
  });
}

module.exports = { createObsRemote, mountObsRemote, panelKey };
