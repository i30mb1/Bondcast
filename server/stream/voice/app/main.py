"""
Озвучка сообщений зрителей. Слушает только сеть контейнеров, наружу не открыта: телефон ходит через контейнер telemetry
(docs/voice.md).

GET  /health → {"ready": true, "failed": ""}; failed: memory — не хватило памяти видеокарты, other — причина в журнале.
POST /say    {"name": "Макс", "text": "привет"} → audio/wav; 204 — читать нечего; 503 — голос ещё грузится, занят
             или не знает этих букв (китайские, арабские): пусть телефон попробует своим.
"""
import gc
import json
import logging
import os
import select
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from app.prep import Unreadable, message
from app.sound import wav

PORT = 8790
MAX_BODY = 8_192
WAIT_S = 5  # очередь длиннее телефону не нужна: он уже прочёл сам
RETRY_S = 300  # память видеокарты чаще всего занята игрой: закроют — голос вернётся сам
WARM_S = 300  # после часа простоя первая фраза шла 2,7 с вместо 0,7: читаем иногда про себя

log = logging.getLogger('voice')


class Voice:
    def __init__(self, load, leave=lambda: os._exit(1)) -> None:
        self._load = load
        self._leave = leave
        self._engine = None
        self.failed = ''
        self._one = threading.Lock()
        self._used = 0.0

    @property
    def ready(self) -> bool:
        return self._engine is not None

    def start(self) -> None:
        threading.Thread(target=self._live, daemon=True).start()

    def _live(self) -> None:
        self._start()
        while True:
            time.sleep(max(0.0, self._used + WARM_S - time.monotonic()))
            self._warm()

    def _start(self) -> None:
        while self._engine is None:
            begin = time.monotonic()
            try:
                engine = self._load()
                self._used = time.monotonic()
                self._engine = engine
                self.failed = ''
                log.info('голос готов за %.0f с', time.monotonic() - begin)
                return
            except Exception as error:
                log.exception('голос не загрузился, попробую ещё раз через %d мин', RETRY_S // 60)
                self.failed = 'memory' if _no_memory(error) else 'other'
            _release()
            time.sleep(RETRY_S)

    def say(self, text: str, gone=lambda: False) -> bytes | None:
        """None — занят, не готов или спросивший ушёл, пока ждал очереди."""
        engine = self._engine
        if engine is None or not self._one.acquire(timeout=WAIT_S):
            return None
        try:
            if gone():
                return None
            begin = time.monotonic()
            sound = wav(engine.say(text), engine.rate)
            # самого текста в журнале нет: его прикладывают к жалобам
            log.info('%d знаков за %.2f с', len(text), time.monotonic() - begin)
            return sound
        except Exception as error:
            if not _no_memory(error):
                self._check(engine)
            raise
        finally:
            self._used = time.monotonic()
            self._one.release()

    def _warm(self) -> None:
        with self._one:
            # пока ждали, могли прочесть настоящую
            if time.monotonic() - self._used >= WARM_S:
                self._check(self._engine)
                self._used = time.monotonic()

    def _check(self, engine) -> None:
        """Виновата фраза или сломался сам голос? После сброса видеодрайвера он в этом процессе уже не оживёт: выходим, Docker поднимет заново."""
        try:
            engine.say('Проверка связи.')
        except Exception as error:
            if not _no_memory(error):
                log.exception('голос сломался, запускаюсь заново')
                self._leave()


def _no_memory(error: Exception) -> bool:
    return 'out of memory' in str(error).lower()


def _release() -> None:
    """Недогруженный голос держал бы память видеокарты, которой и так нет."""
    gc.collect()
    if 'torch' in sys.modules and sys.modules['torch'].cuda.is_available():
        sys.modules['torch'].cuda.empty_cache()


def handler(voice: Voice):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'
        timeout = 20

        def do_GET(self) -> None:
            if self.path == '/health':
                self._answer(200, json.dumps({'ready': voice.ready, 'failed': voice.failed}).encode(), 'application/json')
            else:
                self._answer(404)

        def do_POST(self) -> None:
            length = int(self.headers.get('Content-Length') or 0) if (self.headers.get('Content-Length') or '0').isdigit() else 0
            if not 0 < length <= MAX_BODY:
                self.close_connection = True
                return self._answer(413 if length else 400)
            body = self.rfile.read(length)
            if self.path != '/say':
                return self._answer(404)
            try:
                asked = json.loads(body)
                name, text = str(asked.get('name') or ''), str(asked.get('text') or '')
            except (ValueError, AttributeError):
                return self._answer(400)
            try:
                text = message(text, name)
            except Unreadable:
                return self._answer(503)
            except Exception as error:
                # только вид ошибки: в её описании бывает сам текст
                log.error('текст не подготовился: %s', type(error).__name__)
                return self._answer(500)
            if not text:
                return self._answer(204)
            try:
                sound = voice.say(text, self._gone)
            except Exception:
                log.exception('фраза не прочиталась')
                return self._answer(500)
            if sound is None:
                return self._answer(503)
            self._answer(200, sound, 'audio/wav')

        def _gone(self) -> bool:
            try:
                return bool(select.select([self.connection], [], [], 0)[0]) and not self.connection.recv(1, socket.MSG_PEEK)
            except OSError:
                return True

        def _answer(self, code: int, body: bytes = b'', kind: str = 'text/plain') -> None:
            self.send_response(code)
            if code != 204:
                self.send_header('Content-Type', kind)
                self.send_header('Content-Length', str(len(body)))
            try:
                self.end_headers()
                self.wfile.write(body)
            except ConnectionError:
                self.close_connection = True  # спросивший уже ушёл

        def log_message(self, *_) -> None:
            pass

    return Handler


def main() -> None:
    logging.basicConfig(level=logging.INFO, format='%(asctime)s %(message)s')
    from app.engine import Engine
    voice = Voice(Engine)
    voice.start()
    ThreadingHTTPServer(('0.0.0.0', PORT), handler(voice)).serve_forever()


if __name__ == '__main__':
    main()
