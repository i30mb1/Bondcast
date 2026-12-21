// Своя копия OBS (порт 14455). node obs.js setup <url> <inner|none> | start | stop | watch <сек>
const { OBSWebSocket } = require('D:/AndroidProject/Bondcast/server/stream/panel/node_modules/obs-websocket-js');
const o = new OBSWebSocket();
const call = (t, d) => o.call(t, d);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
(async () => {
  await o.connect('ws://127.0.0.1:14455');
  const cmd = process.argv[2];
  if (cmd === 'setup') {
    await call('SetCurrentProgramScene', { sceneName: 'Эфир' });
    await call('SetInputSettings', { inputName: 'Камера', inputSettings: { input: process.argv[3] } });
    const { sceneItems } = await call('GetSceneItemList', { sceneName: 'Эфир' });
    for (const it of sceneItems) {
      const t = process.argv[4] === 'none'
        ? { boundsType: 'OBS_BOUNDS_NONE', scaleX: 1, scaleY: 1, positionX: 0, positionY: 0, alignment: 5 }
        : { boundsType: 'OBS_BOUNDS_SCALE_INNER', boundsWidth: 1920, boundsHeight: 1080, positionX: 0, positionY: 0, alignment: 5, boundsAlignment: 0 };
      await call('SetSceneItemTransform', { sceneName: 'Эфир', sceneItemId: it.sceneItemId, sceneItemTransform: t });
    }
    console.log(JSON.stringify((await call('GetSceneItemList', { sceneName: 'Эфир' })).sceneItems.map((i) => [i.sourceName, i.sceneItemEnabled])));
  } else if (cmd === 'start') console.log(JSON.stringify(await call('StartRecord')));
  else if (cmd === 'stop') console.log(JSON.stringify(await call('StopRecord')));
  else if (cmd === 'watch') {
    const { sceneItems } = await call('GetSceneItemList', { sceneName: 'Эфир' });
    const items = sceneItems.map((i) => [i.sceneItemId, i.sourceName]);
    const end = Date.now() + Number(process.argv[3]) * 1000;
    let last = '';
    while (Date.now() < end) {
      const parts = [];
      for (const [id, name] of items) {
        const t = (await call('GetSceneItemTransform', { sceneName: 'Эфир', sceneItemId: id })).sceneItemTransform;
        const m = await call('GetMediaInputStatus', { inputName: name }).catch(() => ({ mediaState: '-' }));
        parts.push(`${name}:${t.sourceWidth}x${t.sourceHeight}->${Math.round(t.width)}x${Math.round(t.height)}:${m.mediaState}`);
      }
      const { outputDuration } = await call('GetRecordStatus');
      const line = parts.join(' ');
      if (line !== last) console.log(`${(Date.now() / 1000).toFixed(2)} rec=${(outputDuration / 1000).toFixed(2)} ${line}`);
      last = line;
      await sleep(100);
    }
  }
  await o.disconnect();
})().catch((e) => { console.error('ERR', e.message); process.exit(1); });
