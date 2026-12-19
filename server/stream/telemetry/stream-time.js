// Время кадра в эфире, как его понимает запись. В MPEG-TS метки 33-битные и раз в 26,5 ч
// начинаются с нуля, а телефон считает их от своего включения: переход может прийтись на
// середину эфира, и для записи это не новый эфир, а те же часы, пошедшие дальше.
const TURN_MS = 2 ** 33 / 90;
// Соседние кадры дальше друг от друга не бывают: скачок больше — уже не переход через ноль.
const NEAR_MS = 60 * 1000;
const AUDIO = 8;
const AAC = 10;
const AVC = 7;
const HEVC = 12;

// last — время последнего кадра без переходов, ts — метка следующего как она пришла.
function unwrap(ts, last) {
  const turned = Math.round(ts + Math.round((last - ts) / TURN_MS) * TURN_MS);
  return turned > ts && Math.abs(turned - last) < NEAR_MS ? turned : ts;
}

// Описание кодека, а не кадр. SRS отдаёт его каждому новому зрителю с меткой того мига,
// когда получил, — у H.264 это начало эфира, хоть бы зритель пришёл через три часа.
function isCodecConfig(type, data) {
  const [head, packet] = [data[11], data[12]];
  if (type === AUDIO) return head >> 4 === AAC && packet === 0;
  if (head & 0x80) return (head & 0x0f) === 0; // enhanced RTMP
  return [AVC, HEVC].includes(head & 0x0f) && packet === 0;
}

module.exports = { unwrap, isCodecConfig };
