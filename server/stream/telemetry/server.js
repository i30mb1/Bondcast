// Данные об эфире: приём с телефона (наружу, 5000/tcp), выдача панели и запись видео.
// Что и зачем — docs/telemetry.md.
const { createStore } = require('./store');
const { createIngest } = require('./ingest');
const { createApi } = require('./api');
const { createRecorder } = require('./recorder');
const { createObsRemote, askPanel } = require('./obs-remote');
const panelMemes = require('./memes');
const { WAIT_MS } = require('./long-poll');
const { createRewards } = require('./rewards');
const { createDonations } = require('./donations');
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
  const askLong = (url, label) => (told, signal) => panelMemes.askPanel(url, store.getPassword(), told, { label, idleMs: WAIT_MS, signal });
  const rewards = createRewards({ ask: askLong(process.env.PANEL_REWARDS || 'http://panel:8081/api/rewards/remote', 'v1-panel-rewards') });
  const donations = createDonations({ ask: askLong(process.env.PANEL_DONATIONS || 'http://panel:8081/api/donations/remote', 'v1-panel-donations') });
  const voice = createVoice({ url: process.env.VOICE_WORKER || 'http://voice-worker:8790/say' });
  const ingest = createIngest({ store, log, lanIps: process.env.LAN_IPS, obsRemote, memes, rewards, donations, voice });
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
