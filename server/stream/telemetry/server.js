// Данные об эфире: приём с телефона (наружу, 5000/tcp), выдача панели и запись видео.
// Что и зачем — docs/telemetry.md.
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { createApi } = require('./api');
const { createRecorder } = require('./recorder');
const { createObsRemote, askPanel } = require('./obs-remote');
const panelMemes = require('./memes');
const { createRewards, WAIT_MS } = require('./rewards');
const { createVoice } = require('./voice');

const DATA_DIR = process.env.DATA_DIR || '/data';
const PUBLIC_PORT = Number(process.env.PUBLIC_PORT) || 5000;
const INTERNAL_PORT = Number(process.env.INTERNAL_PORT) || 5001;
const tzOffsetMin = Number(process.env.TZ_OFFSET_MIN) || 0;

const log = (message) => console.log(message);

async function main() {
  const store = createStore({ dir: DATA_DIR, tzOffsetMin, log });
  store.getPassword();
  await store.init();
  const recorder = createRecorder({
    dir: DATA_DIR,
    srsApi: process.env.SRS_API || 'http://srs:1985',
    srsHttp: process.env.SRS_HTTP || 'http://srs:8080',
    freeSpace: store.freeSpace,
    tzOffsetMin,
    log,
  });
  const panel = process.env.PANEL_OBS || 'http://panel:8081/api/obs/remote';
  const obsRemote = createObsRemote({ ask: (action) => askPanel(panel, store.getPassword(), action) });
  const memesUrl = process.env.PANEL_MEMES || 'http://panel:8081/api/memes/remote';
  const memes = panelMemes.createMemes({
    askList: (ask) => panelMemes.askPanel(`${memesUrl}/list`, store.getPassword(), ask),
    openFile: (ask) => panelMemes.openPanel(`${memesUrl}/file`, store.getPassword(), ask),
  });
  const rewardsUrl = process.env.PANEL_REWARDS || 'http://panel:8081/api/rewards/remote';
  const rewards = createRewards({
    ask: (told, signal) => panelMemes.askPanel(rewardsUrl, store.getPassword(), told, { label: 'v1-panel-rewards', idleMs: WAIT_MS, signal }),
  });
  const voice = createVoice({ url: process.env.VOICE_WORKER || 'http://voice-worker:8790/say' });
  const ingest = createIngest({ store, log, lanIps: process.env.LAN_IPS, obsRemote, memes, rewards, voice });
  const api = createApi({ store, recorder, log });
  ingest.listen(PUBLIC_PORT);
  api.listen(INTERNAL_PORT);
  log(`приём данных об эфире на :${PUBLIC_PORT}, эфиров на диске ${store.list().length}`);

  let stopping = false;
  const stop = async () => {
    if (stopping) return;
    stopping = true;
    ingest.close();
    api.close();
    await recorder.close().catch(() => {});
    await store.flush().catch(() => {});
    process.exit(0);
  };
  process.on('SIGTERM', stop);
  process.on('SIGINT', stop);
}

main().catch((e) => {
  console.error(`не запустилось: ${e.message}`);
  process.exit(1);
});
