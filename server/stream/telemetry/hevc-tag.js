// HEVC во FLV подписывают двумя способами. SRS — старым, номером кодека 12, его не было в
// стандарте: VLC 3.0.23 (ffmpeg 7.1) играет такой файл со звуком, но без картинки. В запись
// кладём по стандарту enhanced RTMP, с подписью hvc1. Сам кадр тот же, меняется заголовок.
const VIDEO = 9;
const HEVC = 12;
const FRAME = 1;
const FRAME_NO_SHIFT = 3; // кадр, у которого время показа равно метке
const HEAD = 11;

function standardHevc(type, data) {
  if (type !== VIDEO || (data[HEAD] & 0x8f) !== HEVC || data.length < HEAD + 5 + 4) return data;
  const shift = data.subarray(HEAD + 2, HEAD + 5);
  let packet = data[HEAD + 1];
  if (packet === FRAME && shift.every((b) => b === 0)) packet = FRAME_NO_SHIFT;
  const intro = Buffer.from([0x80 | (data[HEAD] & 0x70) | packet, ...Buffer.from('hvc1'), ...(packet === FRAME ? shift : [])]);
  const out = Buffer.concat([data.subarray(0, HEAD), intro, data.subarray(HEAD + 5)]);
  out.writeUIntBE(out.length - HEAD - 4, 1, 3);
  out.writeUInt32BE(out.length - 4, out.length - 4);
  return out;
}

module.exports = { standardHevc };
