"""Английское слово русскими буквами: произношение — из словаря, ударение отмечено плюсом перед гласной."""
import gzip
import re
from functools import lru_cache
from pathlib import Path

DATA = Path(__file__).resolve().parent.parent / 'data' / 'english.tsv.gz'

VOWELS = {'AA': 'а', 'AE': 'э', 'AH': 'а', 'AO': 'о', 'AW': 'ау', 'AY': 'ай', 'EH': 'е', 'ER': 'ёр', 'EY': 'ей',
          'IH': 'и', 'IY': 'и', 'OW': 'оу', 'OY': 'ой', 'UH': 'у', 'UW': 'у'}
CONSONANTS = {'B': 'б', 'CH': 'ч', 'D': 'д', 'DH': 'з', 'F': 'ф', 'G': 'г', 'HH': 'х', 'JH': 'дж', 'K': 'к', 'L': 'л',
              'M': 'м', 'N': 'н', 'NG': 'нг', 'P': 'п', 'R': 'р', 'S': 'с', 'SH': 'ш', 'T': 'т', 'TH': 'с', 'V': 'в',
              'W': 'в', 'Y': 'й', 'Z': 'з', 'ZH': 'ж'}
IOTATED = {'у': 'ю', 'а': 'я', 'о': 'ё', 'е': 'е', 'э': 'е', 'и': 'и'}
LETTERS = dict(zip('abcdefghijklmnopqrstuvwxyz', (
    'эй', 'би', 'си', 'ди', 'и', 'эф', 'джи', 'эйч', 'ай', 'джей', 'кей', 'эл', 'эм', 'эн', 'оу', 'пи', 'кью', 'ар',
    'эс', 'ти', 'ю', 'ви', 'дабл ю', 'икс', 'уай', 'зет')))


@lru_cache(maxsize=1)
def words() -> dict[str, str]:
    with gzip.open(DATA, 'rt', encoding='utf-8') as file:
        return dict(line.rstrip('\n').split('\t') for line in file)


def spoken(word: str) -> str | None:
    """None — такого слова в словаре нет."""
    lower = word.lower()
    sounds = words().get(lower)
    if sounds is None:
        return None
    out = ''
    parts = sounds.split()
    for i, part in enumerate(parts):
        name, stress = part.rstrip('012'), part[-1:]
        if name not in VOWELS:
            if name == 'Y' and i + 1 < len(parts) and parts[i + 1].rstrip('012') in VOWELS:
                continue
            out += CONSONANTS[name]
            continue
        text = VOWELS[name]
        # безударный неясный звук пишется как в самом слове: «дискорд», а не «дискард»
        if name == 'AH' and stress == '0':
            text = 'е' if i and re.search(r'e[nlmtsd]?$', lower) and i >= len(parts) - 2 else 'а'
        if name == 'ER' and stress == '0':
            text = 'ер'
        previous = parts[i - 1] if i else ''
        if previous == 'Y':
            text = IOTATED.get(text[0], text[0]) + text[1:]
        elif not out and text[0] in 'её':
            text = 'э' + text[1:]
        elif previous in ('SH', 'ZH', 'CH', 'JH') and text[0] == 'ё':
            text = 'о' + text[1:]
        out += ('+' if stress == '1' else '') + text
    out = re.sub('нг(?=[кг])', 'н', out)
    return out if out.count('+') == 1 else out.replace('+', '', out.count('+') - 1)


def by_letters(word: str) -> str:
    return ' '.join(LETTERS[c] for c in word.lower() if c in LETTERS)
