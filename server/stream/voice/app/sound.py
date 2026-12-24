"""Звук для динамика телефона: WAV PCM s16le, моно, 48 кГц, той же громкости, что мемы."""
import struct

import numpy as np

RATE = 48_000
TARGET = 0.14  # средняя громкость речи, около −17 дБ
PEAK = 0.89
SILENCE = 0.03  # доля от самого громкого места


def wav(samples: np.ndarray, rate: int) -> bytes:
    data = (_level(_trim(_resample(samples.astype(np.float32), rate), RATE)) * 32767).astype('<i2').tobytes()
    head = b'RIFF' + struct.pack('<I', 36 + len(data)) + b'WAVEfmt ' + struct.pack('<IHHIIHH', 16, 1, 1, RATE, RATE * 2, 2, 16)
    return head + b'data' + struct.pack('<I', len(data)) + data


def _resample(x: np.ndarray, rate: int) -> np.ndarray:
    if rate == RATE:
        return x
    from math import gcd

    from scipy.signal import resample_poly
    g = gcd(RATE, rate)
    return resample_poly(x, RATE // g, rate // g)


def _trim(x: np.ndarray, rate: int) -> np.ndarray:
    """Тишина по краям задерживает очередь; 60 мс оставляем, чтобы слово не обрубило."""
    loud = np.flatnonzero(np.abs(x) > SILENCE * np.abs(x).max(initial=0))
    if loud.size == 0:
        return x[:rate // 10]
    pad = rate * 60 // 1000
    x = x[max(0, loud[0] - pad):loud[-1] + pad].copy()
    ramp = min(len(x) // 2, rate // 200)
    x[:ramp] *= np.linspace(0, 1, ramp)
    x[-ramp:] *= np.linspace(1, 0, ramp)
    return x


def _level(x: np.ndarray) -> np.ndarray:
    speech = x[np.abs(x) > SILENCE * np.abs(x).max(initial=0)]
    if speech.size == 0:
        return x
    x = x * (TARGET / float(np.sqrt(np.mean(speech ** 2))))
    # громкие слоги мягко прижимаем: простое деление на пик сделало бы тише всю фразу
    over = np.abs(x) > PEAK * 0.7
    knee = PEAK * 0.7
    x[over] = np.sign(x[over]) * (knee + (PEAK - knee) * np.tanh((np.abs(x[over]) - knee) / (PEAK - knee)))
    return x
