// Тик панели (модуль enhance-obs.js из master) против своего OBS/SRS/воркера. node tick.js <сек>
const { execSync } = require('child_process');
const { OBSWebSocket } = require('D:/AndroidProject/Bondcast/server/stream/panel/node_modules/obs-websocket-js');
const M = require('D:/AndroidProject/Bondcast/server/stream/panel/enhance-obs.js');
const o = new OBSWebSocket();
const call = (t, d) => o.call(t, d);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const secs = Number(process.argv[2] || 90);
const logger = { log: (_, lvl, text) => console.log(`${(Date.now() / 1000).toFixed(2)} ${lvl} ${text}`) };
async function live() {
  const d = await (await fetch('http://127.0.0.1:22985/api/v1/streams/')).json();
  return new Set((d.streams || []).filter((s) => s.publish && s.publish.active).map((s) => s.name));
}
const workerState = () => M.parseWorkerLog(execSync('docker logs --tail 200 rsz-worker 2>&1').toString('utf8')).state;
(async () => {
  await o.connect('ws://127.0.0.1:14455');
  const traced = async (t, d) => {
    const r = await call(t, d);
    if (/^(SetInputSettings|SetInputMute|RemoveInput|CreateInput)$/.test(t)) {
      const { outputDuration } = await call('GetRecordStatus');
      console.log(`${(Date.now() / 1000).toFixed(2)} rec=${(outputDuration / 1000).toFixed(2)} ${t} ${d.inputName}${d.inputSettings && d.inputSettings.input ? ' ' + d.inputSettings.input : ''}${d.inputMuted === false ? ' звук вкл' : ''}`);
    }
    return r;
  };
  const ctl = M.createEnhanceObs({ obsCall: traced, logger });
  const end = Date.now() + secs * 1000;
  let lastWs = null;
  while (Date.now() < end) {
    const ws = workerState();
    if (ws !== lastWs) { logger.log(0, 'info', `воркер: ${ws}`); lastWs = ws; }
    await ctl.tick(async () => ({ source: 'rsz', workerState: workerState(), live: await live() }));
    await sleep(2000);
  }
  await ctl.releaseAll('конец опыта', await live()).catch(() => {});
  await o.disconnect();
})().catch((e) => { console.error('ERR', e); process.exit(1); });
