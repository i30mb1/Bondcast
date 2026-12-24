"""
Озвучка сообщений зрителей. Слушает только сеть контейнеров, наружу не открыта: телефон ходит через панель.

GET  /health → {"ready": true}
POST /say    {"name": "Макс", "text": "привет"} → audio/wav; 204 — читать нечего; 503 — голос ещё грузится или занят.
"""
import json
import logging
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from app.prep import message
from app.sound import wav

PORT = 8790
MAX_BODY = 8_192
WAIT_S = 5  # очередь длиннее телефону не нужна: он уже прочёл сам

log = logging.getLogger('voice')


class Voice:
    def __init__(self, load) -> None:
        self._load = load
        self._engine = None
        self._one = threading.Lock()

    @property
    def ready(self) -> bool:
        return self._engine is not None

    def start(self) -> None:
        threading.Thread(target=self._start, daemon=True).start()

    def _start(self) -> None:
        begin = time.monotonic()
        try:
            self._engine = self._load()
            log.info('голос готов за %.0f с', time.monotonic() - begin)
        except Exception:
            log.exception('голос не загрузился')

    def say(self, text: str) -> bytes | None:
        """None — занят или не готов."""
        engine = self._engine
        if engine is None or not self._one.acquire(timeout=WAIT_S):
            return None
        try:
            begin = time.monotonic()
            sound = wav(engine.say(text), engine.rate)
            # самого текста в журнале нет: его прикладывают к жалобам
            log.info('%d знаков за %.2f с', len(text), time.monotonic() - begin)
            return sound
        finally:
            self._one.release()


def handler(voice: Voice):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'
        timeout = 20

        def do_GET(self) -> None:
            if self.path == '/health':
                self._answer(200, json.dumps({'ready': voice.ready}).encode(), 'application/json')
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
                text = message(str(asked.get('text') or ''), str(asked.get('name') or ''))
            except (ValueError, AttributeError):
                return self._answer(400)
            if not text:
                return self._answer(204)
            try:
                sound = voice.say(text)
            except Exception:
                log.exception('фраза не прочиталась')
                return self._answer(500)
            if sound is None:
                return self._answer(503)
            self._answer(200, sound, 'audio/wav')

        def _answer(self, code: int, body: bytes = b'', kind: str = 'text/plain') -> None:
            self.send_response(code)
            if code != 204:
                self.send_header('Content-Type', kind)
                self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)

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
