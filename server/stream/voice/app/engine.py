"""Голос, который владелец выбрал на слух 24.12.2026: Mat-TTS v2, мужской, номер 8008."""
import os
import sys
from pathlib import Path

import numpy as np

MODEL = Path(os.environ.get('VOICE_MODEL', '/models/mat-tts-v2'))
STRESS = os.environ.get('VOICE_STRESS', '/models/ruaccent')
SEED, GENDER = 8008, 'male'


class Engine:
    def __init__(self) -> None:
        sys.path.insert(0, str(MODEL))
        import infer
        import ncm_tts.phonemizer as phonemizer
        # модель ударений уже лежит рядом: без явного пути она пошла бы за собой в сеть
        phonemizer.RussianPhonemizer.__init__.__defaults__ = ('turbo3.1', 'cpu', STRESS, 128)
        infer._load_vocos_decoder = lambda *_: _Vocos(MODEL)
        self.rate = infer.SAMPLE_RATE
        self._synth = infer.NCMv31Synthesizer(
            MODEL / 'model.safetensors', config_path=MODEL / 'config.json',
            voice_prior=MODEL / 'weights/voice_prior_gmm.npz', device='cuda', ruaccent_device='cpu',
        )
        # первая фраза всегда медленнее: пусть это будет не фраза зрителя
        self.say('Проверка связи.')

    def say(self, text: str) -> np.ndarray:
        return self._synth.synthesize(text, voice_seed=SEED, gender=GENDER)[0]


class _Vocos:
    """Последний шаг, из картины звука в сам звук. Файл из той же модели, отдельная библиотека не нужна."""

    def __init__(self, model: Path) -> None:
        import onnxruntime
        self._session = onnxruntime.InferenceSession(str(model / 'onnx/vocos.onnx'), providers=['CPUExecutionProvider'])

    def to(self, _):
        return self

    def eval(self):
        return self

    def decode(self, mel):
        import torch
        real, imag = self._session.run(None, {'mel': mel.cpu().numpy().astype(np.float32)})
        return torch.from_numpy(_istft(real[0] + 1j * imag[0]))[None]


def _istft(spec: np.ndarray, size: int = 1024, hop: int = 256) -> np.ndarray:
    frames = np.fft.irfft(spec, n=size, axis=0).T
    window = np.hanning(size + 1)[:-1]
    length = size + hop * (len(frames) - 1)
    out, weight = np.zeros(length), np.zeros(length)
    for i, frame in enumerate(frames):
        out[i * hop:i * hop + size] += frame * window
        weight[i * hop:i * hop + size] += window ** 2
    edge = size // 2
    return (out[edge:-edge] / np.maximum(weight[edge:-edge], 1e-8)).astype(np.float32)
