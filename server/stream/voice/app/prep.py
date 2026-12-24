"""Сообщение из чата → текст, который голос прочтёт верно. Мат и ссылки к этому времени уже убрал телефон."""
import re
import unicodedata
from functools import lru_cache
from pathlib import Path

from num2words import num2words

from app.english import by_letters, spoken

WORDS = Path(__file__).resolve().parent.parent / 'data' / 'words.tsv'
MAX_CHARS = 220

MONTHS = 'января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря'
MONEY = {'₽': ('рубль', 'рубля', 'рублей'), 'руб': ('рубль', 'рубля', 'рублей'), 'р': ('рубль', 'рубля', 'рублей'),
         'rub': ('рубль', 'рубля', 'рублей'), '$': ('доллар', 'доллара', 'долларов'), 'usd': ('доллар', 'доллара', 'долларов'),
         '€': ('+евро',) * 3, 'eur': ('+евро',) * 3, '₴': ('гривна', 'гривны', 'гривен'), 'uah': ('гривна', 'гривны', 'гривен'),
         '₸': ('тенг+е',) * 3, 'kzt': ('тенг+е',) * 3, 'byn': ('белорусский рубль', 'белорусских рубля', 'белорусских рублей')}
UNITS = {'км': ('километр', 'километра', 'километров'), 'м': ('метр', 'метра', 'метров'), 'кг': ('килограмм', 'килограмма', 'килограммов'),
         'мин': ('минута', 'минуты', 'минут'), 'сек': ('секунда', 'секунды', 'секунд'), 'ч': ('час', 'часа', 'часов'),
         'гб': ('гигабайт', 'гигабайта', 'гигабайт'), '%': ('процент', 'процента', 'процентов'), '°': ('градус', 'градуса', 'градусов'),
         'fps': ('кадр в секунду', 'кадра в секунду', 'кадров в секунду')}
FEMALE = {'минута', 'секунда', 'гривна', 'тысяча', 'штука', 'неделя'}
# Русское имя латиницей: Masha, dimon, sasha_k
TRANSLIT = (('shch', 'щ'), ('sch', 'щ'), ('yo', 'ё'), ('zh', 'ж'), ('kh', 'х'), ('ts', 'ц'), ('ch', 'ч'), ('sh', 'ш'), ('yu', 'ю'),
            ('ya', 'я'), ('ck', 'к'), ('ph', 'ф'), ('oo', 'у'), ('ee', 'и'))
TRANSLIT_ONE = dict(zip('abcdefghijklmnopqrstuvwxyz', 'абкдефгхиджклмнопкрстуввксиз'.replace('дж', 'j')))
TRANSLIT_ONE.update(j='дж', x='кс', y='и')

NUMBER = r'\d+(?:[.,]\d+)?'


@lru_cache(maxsize=1)
def known() -> dict[str, str]:
    lines = WORDS.read_text(encoding='utf-8').splitlines()
    return dict(line.split('\t') for line in lines if line and not line.startswith('#'))


def message(text: str, name: str = '') -> str:
    """«Имя: текст». Пустая строка — читать нечего."""
    body = _text(text)
    who = nick(name) if name.strip() else ''
    if who and body:
        return f'{who}: {body}'
    return body or who


def nick(name: str) -> str:
    """xX_NightWolf_2007_Xx → найт вулф: украшения и цифры в нике никто вслух не произносит."""
    name = unicodedata.normalize('NFKC', name)
    name = re.sub(r'(?i)^x+[_\W]+|[_\W]+x+$', '', name)
    name = re.sub(r'(?<=[a-zа-яё])(?=[A-ZА-ЯЁ])', ' ', name)
    parts = re.findall(r'[^\W\d_]+', name)
    # одинокая буква в хвосте — фамилия или украшение
    parts = [part for part in parts if len(part) > 1 or len(parts) == 1][:4]
    if not parts:
        return _numbers(' '.join(re.findall(r'\d{1,6}', name)[:1]))
    return ' '.join(_word(part) for part in parts)


def _text(text: str) -> str:
    text = unicodedata.normalize('NFKC', text).replace('−', '-')
    # плюс у голоса — знак ударения, поэтому чужие плюсы убираем первыми
    text = re.sub(r'\+(?=\s*\d)', ' плюс ', text).replace('+', ' ')
    text = re.sub(r'(?i)(?:https?://|www\.)\S+', ' ', text)
    text = re.sub(r'@(\w+)', lambda m: nick(m[1]), text)
    text = ''.join(c if c.isalnum() or c in ' .,!?:;-—…%°₽$€₴₸"«»()/\'' else ' ' for c in text)
    text = re.sub(r'[()]{2,}|[:;]-?[()]+|(?<=\s)[)(]+', ' ', text)
    # «круууто» → «круто»: три и больше одинаковых букв подряд бывают только ради крика
    text = re.sub(r'([^\W\d_])\1{2,}', r'\1', text)
    text = _laugh(text)
    text = _numbers(text)
    # заглавными кричат, а не сокращают; короткое целиком заглавное слово среди обычных оставляем сокращением
    text = re.sub(r"[A-Za-z][A-Za-z']*(?:-[A-Za-z]+)*|[А-Яа-яЁё]+", lambda m: _word(m[0]), text)
    text = re.sub(r'\s+([.,!?:;…])', r'\1', text)
    text = re.sub(r'([.,!?:;…])(?:\s*[.,!?:;…])+', lambda m: '?' if '?' in m[0] else '!' if '!' in m[0] else m[1], text)
    text = re.sub(r'\s+', ' ', text).strip(' ,;:-—')
    if len(text) > MAX_CHARS:
        text = text[:MAX_CHARS].rsplit(' ', 1)[0].rstrip(' ,;:-—')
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
    text = re.sub(r'(?<=\d)[ \u00a0\u2009\u202f](?=\d{3}(?!\d))', '', text)
    text = re.sub(rf'(?i)\b(\d{{1,2}})\s+({MONTHS})\b', lambda m: f'{_date(int(m[1]))} {m[2]}', text)
    text = re.sub(r'\b([01]?\d|2[0-3]):([0-5]\d)\b', lambda m: _say(int(m[1])) + ' ' + _minutes(m[2]), text)
    text = re.sub(r'\b(\d{1,3})\s*[:]\s*(\d{1,3})\b', lambda m: f'{_say(int(m[1]))} {_say(int(m[2]))}', text)
    text = re.sub(rf'(?i)({NUMBER})\s*[кk](?=\s|$|[.,!?])', lambda m: _count(m[1], ('тысяча', 'тысячи', 'тысяч')), text)
    for table in (MONEY, UNITS):
        for sign, forms in table.items():
            end = r'(?!\w)' if sign[-1].isalpha() else ''
            dot = r'\.?' if sign in ('р', 'руб') else ''
            text = re.sub(rf'(?i)({NUMBER})\s*{re.escape(sign)}{end}{dot}', lambda m, f=forms: _count(m[1], f) + ' ', text)
    text = re.sub(r'(?i)\b(\d{1,4})-?(й|я|е|го|му|м|х|ый|ая|ое|ого|ому)\b', lambda m: _ordinal(int(m[1]), m[2].lower()), text)
    text = re.sub(r'(^|\s)-(?=\d)', r'\1минус ', text)
    # буквы, прилипшие к цифрам: E1, x2, 17Pro
    text = re.sub(r'(?<=[^\W\d_])-?(?=\d)|(?<=\d)(?=[^\W\d_])', ' ', text)
    return re.sub(NUMBER, lambda m: _say(m[0]), text)


def _say(number) -> str:
    text = str(number).replace(',', '.')
    if '.' in text:
        whole, part = text.split('.')
        return f'{_say(int(whole))} и {_say(int(part))}' if len(part) <= 2 else ' '.join(_say(int(d)) for d in whole + part)
    # длинное — это номер телефона или карты: по цифрам, и вслух их лучше не читать целиком
    if len(text) > 9:
        return 'длинное число'
    said = num2words(int(text), lang='ru')
    return re.sub(r'^одна тысяча(?= )', 'тысяча', said)


def _count(number: str, forms: tuple[str, str, str]) -> str:
    number = number.replace(',', '.')
    if '.' in number and number.split('.')[1].strip('0'):
        return f'{_say(number)} {forms[1]}'
    n = int(float(number))
    said = _say(n)
    if forms[0] in FEMALE:
        said = re.sub(r'\bодин$', 'одна', re.sub(r'\bдва$', 'две', said))
    if n == 1 and forms[0] == 'тысяча':
        return 'тысяча'
    tail = n % 100
    form = 2 if 11 <= tail <= 14 or tail % 10 in (0, 5, 6, 7, 8, 9) else 0 if tail % 10 == 1 else 1
    return f'{said} {forms[form]}'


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
