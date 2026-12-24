"""Сообщение из чата → текст, который голос прочтёт верно. Мат и ссылки к этому времени уже убрал телефон."""
import re
import unicodedata
from functools import lru_cache
from pathlib import Path

from num2words import num2words

from app.english import by_letters, spoken

WORDS = Path(__file__).resolve().parent.parent / 'data' / 'words.tsv'
MAX_CHARS = 220
MAX_NAME = 40  # ник по буквам — «дабл ю дабл ю…» — вытеснил бы само сообщение

MONTHS = 'января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря'
MONEY = {'₽': ('рубль', 'рубля', 'рублей'), 'руб': ('рубль', 'рубля', 'рублей'), 'р': ('рубль', 'рубля', 'рублей'),
         'rub': ('рубль', 'рубля', 'рублей'), '$': ('доллар', 'доллара', 'долларов'), 'usd': ('доллар', 'доллара', 'долларов'),
         '€': ('+евро',) * 3, 'eur': ('+евро',) * 3, '₴': ('гривна', 'гривны', 'гривен'), 'uah': ('гривна', 'гривны', 'гривен'),
         '₸': ('тенг+е',) * 3, 'kzt': ('тенг+е',) * 3, 'тг': ('тенг+е',) * 3, 'byn': ('белорусский рубль', 'белорусских рубля', 'белорусских рублей')}
UNITS = {'км': ('километр', 'километра', 'километров'), 'м': ('метр', 'метра', 'метров'), 'кг': ('килограмм', 'килограмма', 'килограммов'),
         'мин': ('минута', 'минуты', 'минут'), 'сек': ('секунда', 'секунды', 'секунд'), 'ч': ('час', 'часа', 'часов'),
         'гб': ('гигабайт', 'гигабайта', 'гигабайт'), 'мб': ('мегабайт', 'мегабайта', 'мегабайт'), '%': ('процент', 'процента', 'процентов'), '°': ('градус', 'градуса', 'градусов'),
         'fps': ('кадр в секунду', 'кадра в секунду', 'кадров в секунду')}
CURRENCY = r'(?:[₽$€₴₸]|(?:р|руб\w*|rub|usd|eur|uah|kzt|byn|тг|доллар\w*|бакс\w*|евро|грив\w*|тенге)(?!\w))'
MEASURE = rf'(?:{CURRENCY}|[%°]|(?:{"|".join(unit for unit in UNITS if unit[-1].isalpha())})(?!\w))'
# С ними «одна» и «две», а не «один» и «два»
FEMALE = r'(?:минут(?:к|очк)?|секунд(?:к|очк)?|недел(?:ьк)?|тысяч|штук|гривн|копейк|сери|игр|катк|песн|пар)([аяуюыие]|[ое]й)'
# Голос знает только русские буквы, остальные молча пропускает
UKRAINIAN = str.maketrans({'і': 'и', 'ї': 'йи', 'є': 'е', 'ґ': 'г', 'І': 'И', 'Ї': 'ЙИ', 'Є': 'Е', 'Ґ': 'Г'})
SMILES = r'(?i)<3+(?!\d)|(?<!\w)(?:x[dд]+|х(?:d+|д))(?!\w)|[:;]-?[dpд](?!\w)|(?<!\w)[:;]-?3(?!\d)'
# Русское имя латиницей: Masha, dimon, sasha_k
TRANSLIT = (('shch', 'щ'), ('sch', 'щ'), ('yo', 'ё'), ('zh', 'ж'), ('kh', 'х'), ('ts', 'ц'), ('ch', 'ч'), ('sh', 'ш'), ('yu', 'ю'),
            ('ya', 'я'), ('ck', 'к'), ('ph', 'ф'), ('oo', 'у'), ('ee', 'и'))
TRANSLIT_ONE = dict(zip('abcdefghiklmnopqrstuvwyz', 'абкдефгхиклмнопкрстуввиз'), j='дж', x='кс')

NUMBER = r'\d+(?:[.,]\d+)?'


class Unreadable(Exception):
    """Буквы не русские и не английские: голос издал бы бессмысленный звук."""


@lru_cache(maxsize=1)
def known() -> dict[str, str]:
    lines = WORDS.read_text(encoding='utf-8').splitlines()
    return dict(line.split('\t') for line in lines if line and not line.startswith('#'))


def message(text: str, name: str = '') -> str:
    """«Имя: текст». Пустая строка — читать нечего."""
    who = nick(name)
    if who and not _readable(who) and text.strip():
        who = ''
    body = _text(text, MAX_CHARS - len(who) - 2)
    if (body or who) and not _readable(body or who):
        raise Unreadable
    return f'{who}: {body}' if who and body else body or who


def _readable(text: str) -> bool:
    return bool(re.search('[а-щыэюяё]', text.lower()))


def nick(name: str) -> str:
    """xX_NightWolf_2007_Xx → найт вулф: украшения и цифры в нике никто вслух не произносит."""
    name = _letters(name.replace('№', ' '))
    name = re.sub(r'(?i)^x+[_\W]+|[_\W]+x+$', '', name)
    name = re.sub(r'(?<=[a-zа-яё])(?=[A-ZА-ЯЁ])', ' ', name)
    parts = re.findall(r'[^\W\d_]+', name)
    # одинокая буква в хвосте — фамилия или украшение
    parts = [part for part in parts if len(part) > 1 or len(parts) == 1][:4]
    if not parts:
        return _numbers(' '.join(re.findall(r'\d{1,6}', name)[:1]))
    return _cut(' '.join(_word(part) for part in parts), MAX_NAME)


def _letters(text: str) -> str:
    """Буквы и знаки к одному виду. «Круууто» → «круто»: три и больше одинаковых букв подряд бывают только ради крика."""
    text = unicodedata.normalize('NFKC', text).translate(UKRAINIAN)
    return re.sub(r'([^\W\d_])\1{2,}', r'\1', text)


def _cut(text: str, limit: int) -> str:
    return text if len(text) <= limit else text[:limit].rsplit(' ', 1)[0].rstrip(' ,;:-—+')


def _text(text: str, limit: int) -> str:
    # без замены «№» превратился бы в латинское No
    text = _letters(text.replace('№', ' номер ')).replace('−', '-')
    # плюс у голоса — знак ударения, поэтому чужие плюсы убираем первыми
    text = re.sub(r'\+(?=\s*\d)', ' плюс ', text).replace('+', ' ')
    text = re.sub(r'(?i)(?:https?://|www\.)\S+', ' ', text)
    text = re.sub(r'@(\w+)', lambda m: nick(m[1]), text)
    text = re.sub(SMILES, ' ', text)
    text = ''.join(c if c.isalnum() or c in ' .,!?:;-—…%°₽$€₴₸"«»()/\'' else ' ' for c in text)
    text = re.sub(r'[()]{2,}|[:;]-?[()]+|(?<=\s)[)(]+', ' ', text)
    text = _laugh(text)
    text = re.sub(r'(?i)\bи др\b\.?', 'и другие', text)
    text = _numbers(text)
    # заглавными кричат, а не сокращают; короткое целиком заглавное слово среди обычных оставляем сокращением
    text = re.sub(r"[A-Za-z][A-Za-z']*(?:-[A-Za-z]+)*|[А-Яа-яЁё]+", lambda m: _word(m[0]), text)
    text = re.sub(r'\s+([.,!?:;…])', r'\1', text)
    text = re.sub(r'([.,!?:;…])(?:\s*[.,!?:;…])+', lambda m: '?' if '?' in m[0] else '!' if '!' in m[0] else m[1], text)
    text = re.sub(r'\s+', ' ', text).strip(' ,;:-—')
    text = _cut(text, limit)
    if text and not re.search(r'\w', text):
        return ''
    return text + '.' if text and text[-1] not in '.!?…' else text


def _laugh(text: str) -> str:
    text = re.sub(r'(?i)\b[аa]?(?:[хx]+[аaеeпp]+){2,}[хx]*\b', 'ахах+аха', text)
    return re.sub(r'(?i)\b(?:ha){2,}h?\b', 'ахах+аха', text)


def _word(word: str) -> str:
    if '+' in word:
        return word
    lower = word.lower()
    if lower in known():
        return known()[lower]
    if re.fullmatch(r'[А-Яа-яЁё]+', word):
        return lower if len(word) > 1 and word.isupper() else word
    if not re.search('[A-Za-z]', word):
        return word
    if '-' in word or "'" in word:
        return ' '.join(_word(part) for part in re.split(r"[-']", word) if part)
    parts = re.findall(r'[A-Z]+(?![a-z])|[A-Z]?[a-z]+', word)
    if len(parts) > 1:
        return ' '.join(_word(part) for part in parts)
    if word.isupper() and len(word) <= 3 or len(word) == 1 or not re.search('[aeiouy]', lower):
        return by_letters(word)
    return spoken(lower) or translit(lower)


def translit(word: str) -> str:
    for latin, russian in TRANSLIT:
        word = word.replace(latin, russian)
    return ''.join(TRANSLIT_ONE.get(c, c) for c in word)


def _numbers(text: str) -> str:
    text = re.sub(rf'(?i)([$€])\s*({NUMBER})', r'\2 \1', text)
    text = re.sub(rf'(?i)(?<![\d.,])(?<!в )(\d{{1,2}})\.(\d{{1,2}})(?:\.((?:19|20)\d\d|\d\d)(?:\s*г(?:ода?)?(?!\w)\.?)?)?(?!\d|[.,]\d|\s*{MEASURE})', _calendar, text)
    # номер телефона или карты кусками; сплошной отсеет _say
    text = re.sub(r'(?:плюс )?(?<!\d)\d(?:[ ()—.-]*\d){9,}', lambda m: m[0] if m[0].isdigit() else ' длинное число ', text)
    text = re.sub(r'(^|\s)-(?=\d)', r'\1минус ', text)
    text = re.sub(r'(?<=\d)[ \u00a0\u2009\u202f](?=\d{3}(?!\d))', '', text)
    text = re.sub(r'(?<![\d.,])[1-9]\d{0,2}([.,])\d{3}(?:\1\d{3})*(?!\d|[.,]\d)', lambda m: m[0].replace(m[1], ''), text)
    text = re.sub(rf'(?i)\b(\d{{1,2}})\s+({MONTHS})\b', lambda m: f'{_date(int(m[1]))} {m[2]}', text)
    text = re.sub(r'\b([01]?\d|2[0-3]):([0-5]\d)\b', lambda m: _say(int(m[1])) + ' ' + _minutes(m[2]), text)
    text = re.sub(r'\b(\d{1,3})\s*[:]\s*(\d{1,3})\b', lambda m: f'{_say(int(m[1]))} {_say(int(m[2]))}', text)
    # «10к» — тысячи, а «в 5 к метро» — предлог
    text = re.sub(rf'(?i)({NUMBER})(?:[кk](?!\w)|\s+[кk](?=\s*(?:$|[.,!?]|{CURRENCY})))', lambda m: _thousands(m[1]), text)
    for table in (MONEY, UNITS):
        for sign, forms in table.items():
            end = r'(?!\w)' if sign[-1].isalpha() else ''
            dot = r'\.?' if sign in ('р', 'руб') else ''
            text = re.sub(rf'(?i)({NUMBER})\s*{re.escape(sign)}{end}{dot}', lambda m, f=forms: _count(m[1], f) + ' ', text)
    text = re.sub(r'(?i)(?<![\d.,])([234])-?х\b', lambda m: {'2': 'двух', '3': 'трёх', '4': 'четырёх'}[m[1]], text)
    text = re.sub(r'(?i)\b(\d{1,4})-?(й|я|е|го|му|м|х|ый|ая|ое|ого|ому)\b', lambda m: _ordinal(int(m[1]), m[2].lower()), text)
    # буквы, прилипшие к цифрам: E1, x2, 17Pro
    text = re.sub(r'(?<=[^\W\d_])-?(?=\d)|(?<=\d)(?=[^\W\d_])', ' ', text)
    text = re.sub(rf'(?i)(?<![\d.,])(\d+)(?=\s+{FEMALE}\b)', lambda m: _agree(_say(m[1]), m[2].lower()), text)
    return re.sub(NUMBER, lambda m: _say(m[0]), text)


def _say(number) -> str:
    text = str(number).replace(',', '.')
    if '.' in text:
        whole, part = text.split('.')
        return f'{_say(int(whole))} и {_minutes(part) if len(part) == 2 else _say(part)}' if len(part) <= 2 else ' '.join(_say(int(d)) for d in whole + part)
    # длинное — это номер телефона или карты: по цифрам, и вслух их лучше не читать целиком
    if len(text) > 9:
        return 'длинное число'
    said = num2words(int(text), lang='ru')
    return re.sub(r'^одна тысяча(?= )', 'тысяча', said)


def _count(number: str, forms: tuple[str, str, str]) -> str:
    number = number.replace(',', '.')
    if '.' in number and number.split('.')[1].strip('0'):
        return f'{_say(number)} {forms[1]}'
    n = int(number.split('.')[0])
    tail = n % 100
    form = forms[2 if 11 <= tail <= 14 or tail % 10 in (0, 5, 6, 7, 8, 9) else 0 if tail % 10 == 1 else 1]
    female = re.fullmatch(FEMALE, form)
    return f'{_agree(_say(n), female[1]) if female else _say(n)} {form}'


def _agree(said: str, ending: str) -> str:
    """Одна минута, одну минуту, одной минуты, две минуты: род и падеж — по окончанию слова."""
    if ending in 'ыи':
        said = re.sub(r'\bдва$', 'две', said)
    return re.sub(r'\bодин$', 'одна' if ending in 'ая' else 'одну' if ending in 'ую' else 'одной', said)


def _thousands(number: str) -> str:
    whole, _, part = number.replace(',', '.').partition('.')
    return f'{whole}{part:0<3}' if len(part) <= 3 else number


def _calendar(m: re.Match) -> str:
    """24.12.2026, 24.12.26, 24.12. А 1.05 — просто число."""
    day, month, year = m.groups()
    if not (1 <= int(day) <= 31 and 1 <= int(month) <= 12) or len(year or '') < 4 and len(day + month) < 4:
        return m[0]
    said = f'{_date(int(day))} {MONTHS.split("|")[int(month) - 1]}'
    return f'{said} {_ordinal(int(year), "го")} года' if year else said


def _date(day: int) -> str:
    return _ordinal(day, 'е') if 1 <= day <= 31 else _say(day)


def _minutes(text: str) -> str:
    return 'ноль ноль' if text == '00' else f'ноль {_say(int(text))}' if text[0] == '0' else _say(int(text))


def _ordinal(n: int, ending: str) -> str:
    base = num2words(n, lang='ru', to='ordinal')
    if ending in ('й', 'ый'):
        return base
    soft = base.endswith('третий')
    stem = base[:-2]
    new = {'я': 'ья' if soft else 'ая', 'е': 'ье' if soft else 'ое', 'го': 'ьего' if soft else 'ого', 'му': 'ьему' if soft else 'ому',
           'м': 'ьем' if soft else 'ом', 'х': 'ьих' if soft else 'ых'}
    key = {'ая': 'я', 'ое': 'е', 'ого': 'го', 'ому': 'му'}.get(ending, ending)
    return stem + new[key]
