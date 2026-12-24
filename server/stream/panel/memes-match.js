// Какой награде подходит файл — по именам. Правила — docs/memes.md, «Панель».
const EXT_RE = /\.(mp3|wav|ogg|oga|opus|m4a|png|jpe?g|webp|gif|mp4|m4v|mov|webm)$/i;

const baseName = (name) => String(name).replace(EXT_RE, '');

// NFKC — первым: macOS хранит «й» и «ё» двумя знаками. FE0F и 20E3 — хвосты эмодзи.
function words(title) {
  return String(title).normalize('NFKC').toLowerCase().replace(/ё/g, 'е').replace(/[\uFE0F\u20E3]/g, '').match(/[\p{L}\p{N}\p{M}]+/gu) || [];
}

const withoutNumber = (list) => (list.length > 1 && /^\d+$/.test(list[0]) ? list.slice(1) : list);
const fullKey = (title) => words(title).join('');

function distance(a, b) {
  let row = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    row = next;
  }
  return row[b.length];
}

function alike(a, b) {
  const [x, y] = [a.join(''), b.join('')];
  const short = Math.min(x.length, y.length);
  if (short < 4) return false;
  // «вжух финал 2» — это «Вжух», но «вжухнуть» — уже нет: сравниваем целыми словами.
  const inside = (small, big) => ` ${big.join(' ')} `.includes(` ${small.join(' ')} `);
  if (inside(a, b) || inside(b, a)) return true;
  // Панель сверяет сотни файлов при каждом опросе страницы, а разная длина решает и без сравнения букв.
  if (Math.abs(x.length - y.length) > 3) return false;
  return distance(x, y) <= Math.min(3, Math.max(1, Math.floor(Math.max(x.length, y.length) / 5)));
}

// { reward: id | null, exact, several } — several: подходят сразу несколько наград, выбирать должен человек.
function findReward(name, rewards) {
  const file = words(baseName(name));
  const none = { reward: null, exact: false, several: false };
  if (!file.length) return none;
  const fileShort = withoutNumber(file);
  const list = rewards.map((r) => ({ id: r.id, full: words(r.title) })).filter((r) => r.full.length);
  const same = (a, b) => a.join('') === b.join('');
  const tiers = [
    (r) => same(file, r.full),
    (r) => same(fileShort, r.full),
    (r) => same(fileShort, withoutNumber(r.full)),
  ];
  for (const fits of tiers) {
    const found = list.filter(fits);
    if (found.length) return found.length === 1 ? { reward: found[0].id, exact: true, several: false } : { ...none, several: true };
  }
  const found = list.filter((r) => alike(fileShort, withoutNumber(r.full)));
  return found.length === 1 ? { reward: found[0].id, exact: false, several: false } : { ...none, several: found.length > 1 };
}

module.exports = { findReward, baseName, fullKey };
