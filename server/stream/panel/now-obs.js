// Карточка «Сейчас», часть про OBS: почему он не отвечает и что не так с камерой в нём. Чистые функции.
// Причину знает связь (obs-link.js), камеру — obs-camera.js; здесь только слова и одна кнопка.
const LAUNCH = { action: 'launch-obs', label: 'Запустить OBS' };
const CONNECT = { action: 'launch-obs', label: 'Подключить OBS' };
const camera = (label) => ({ action: 'add-camera', label });

const LINK_BUSY = ['waiting', 'working', 'close', 'opening'];
// Открытую сцену смотрим раз в несколько секунд, а после обрыва прежняя возвращается сама: сразу тревогу не поднимаем.
const AWAY_MS = 6 * 1000;
// Телефон только вышел в эфир или вернулся — OBS подхватывает картинку за секунды.
const DARK_MS = 10 * 1000;

// Что мешает: closed, disabled, password или unknown. Закрыт точно (sure) или порт просто молчит — разные слова.
function whyNoObs({ obs, link }) {
  if (obs.link === 'password') return { state: 'password', sure: true };
  return link || { state: 'closed', sure: false };
}

function obsTrouble(f) {
  const why = whyNoObs(f);
  const { step, text } = why.link || {};
  // Кнопку уже нажали: дальше ведёт скрипт на компьютере, его слова важнее общих.
  if (LINK_BUSY.includes(step)) return { id: 'obs-linking', tone: 'wait', title: 'Подключаю OBS', text };
  const say = (id, title, words, button) => ({ id, tone: 'bad', title, text: text || words, button });
  if (why.state === 'disabled') return say('obs-refuses', 'OBS не пускает панель', 'Закрой OBS и нажми кнопку, остальное сделаю сам', CONNECT);
  if (why.state === 'password') return say('obs-refuses', 'OBS не пускает панель', 'Нажми кнопку, остальное сделаю сам', CONNECT);
  if (why.state === 'closed' && why.sure) return say('obs-closed', 'Телефон в эфире, а OBS закрыт', 'Без него зрители тебя не видят', LAUNCH);
  if (why.state === 'closed') return say('obs-silent', 'Телефон в эфире, а OBS не отвечает', 'Он закрыт или не пускает панель', CONNECT);
  return say('obs-hung', 'Телефон в эфире, а OBS не отвечает', 'Если он завис, закрой и открой снова', CONNECT);
}

// Камеры в OBS нет, она сломана, спрятана или не в той сцене. null — всё в порядке или не знаем.
function cameraTrouble({ camera: cam, obs, live, placeholder }, sending) {
  if (!cam) return null;
  const tone = obs.streaming ? 'bad' : 'wait';
  if (cam.state === 'none') {
    if (cam.reason) {
      return {
        id: 'camera-broken', tone, title: 'Камера в OBS не покажет картинку', button: camera('Исправить'),
        text: cam.reason === 'old_address' ? 'В ней старый адрес компьютера' : 'В ней другое имя эфира',
      };
    }
    const base = { id: 'no-camera', tone, title: 'Осталось добавить камеру в OBS' };
    if (cam.fallback) return { ...base, id: 'no-camera-cover', text: 'Сейчас в OBS открыта заставка. Открой другую сцену' };
    return { ...base, text: obs.streaming ? `${sending}, но без твоей камеры` : 'Появится в открытой сцене', button: camera('Добавить') };
  }
  if (cam.state !== 'ready') return null;
  if (cam.hidden) {
    return {
      id: 'camera-hidden', tone: 'wait', title: 'Камера в OBS скрыта',
      text: cam.inside ? `Включи её глазик внутри «${cam.inside}»` : 'Картинку с телефона не видно', button: cam.inside ? null : camera('Показать'),
    };
  }
  if (cam.cover) {
    // Заглушку показал переключатель: он следит за одним эфиром, и это бывает не тот, что сейчас идёт.
    const other = typeof placeholder === 'string' && live && placeholder !== live.name;
    return {
      id: 'camera-cover', tone: 'wait', title: 'Вместо камеры сейчас заглушка',
      text: other ? `Она ждёт эфир «${placeholder}». Выбери свой в «Заглушке при обрыве»` : 'Связь слабая. Камера вернётся сама',
    };
  }
  if (cam.dark) {
    return { id: 'camera-dark', tone, title: 'Камера в OBS без картинки', text: 'Подожди немного. Не появится — открой в OBS свойства камеры и нажми «ОК»' };
  }
  if (cam.away && obs.streaming) {
    return { id: 'camera-away', tone: 'wait', title: 'Камеры сейчас нет в кадре', text: cam.fallback ? 'В OBS открыта заставка' : `Она в сцене «${cam.scene}», а открыта другая` };
  }
  return null;
}

// Звено «OBS» в цепочке: [цвет, слово].
function obsNote(f, id) {
  const { obs, live } = f;
  if (!obs || obs.link === 'wait') return ['off', 'проверяю'];
  if (obs.link === 'ok') {
    if (['no-camera', 'no-camera-cover', 'camera-broken'].includes(id)) return ['wait', 'нет камеры'];
    if (id === 'camera-dark') return ['wait', 'нет картинки'];
    if (id === 'camera-cover') return ['wait', 'заглушка'];
    return id === 'camera-hidden' || id === 'camera-away' ? ['wait', 'камеры не видно'] : ['ok', 'открыт'];
  }
  if (id === 'obs-linking') return ['wait', 'подключаю'];
  const why = whyNoObs(f);
  const word = why.state === 'disabled' || why.state === 'password' ? 'не пускает' : why.state === 'closed' && why.sure ? 'закрыт' : 'не отвечает';
  return [live ? 'bad' : 'off', word];
}

// Камеры не видно — только если это длится. inCover — заглушку показал сам переключатель сцен (cover), иначе сцену
// сменил человек (away); dark — камера на месте, а картинки в ней нет.
function createAway({ now = Date.now }) {
  const since = {};
  const lasts = (key, on, ms) => {
    since[key] = on ? since[key] || now() : 0;
    return on && now() - since[key] >= ms;
  };
  return (cam, inCover) => {
    if (!cam) return cam;
    const out = cam.state === 'ready' && !cam.here;
    return {
      ...cam,
      away: lasts('away', out && !inCover, AWAY_MS),
      cover: lasts('cover', out && Boolean(inCover), AWAY_MS),
      dark: lasts('dark', cam.state === 'ready' && Boolean(cam.dark), DARK_MS),
    };
  };
}

module.exports = { obsTrouble, cameraTrouble, obsNote, createAway };
