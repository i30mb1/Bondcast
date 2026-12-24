import json
import socket
import struct
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer

import numpy as np

import app.main as main
from app.sound import RATE, wav


class Fake:
    rate = 24_000
    error = 'CUDA error: unknown error'

    def __init__(self):
        self.said, self.hold, self.fail = [], threading.Event(), ''
        self.hold.set()

    def say(self, text):
        self.said.append(text)
        self.hold.wait(5)
        if self.fail and self.fail in text:
            raise RuntimeError(self.error)
        t = np.arange(self.rate) / self.rate
        return np.concatenate([np.zeros(self.rate), 0.3 * np.sin(2 * np.pi * 200 * t), np.zeros(self.rate)])


class Main(unittest.TestCase):
    def setUp(self):
        self.engine = Fake()
        self.left = []
        self.voice = main.Voice(lambda: self.engine, leave=lambda: self.left.append(1))
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), main.handler(self.voice))
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def ask(self, body, path='/say'):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        request = urllib.request.Request(f'http://127.0.0.1:{self.server.server_port}{path}', data)
        try:
            with urllib.request.urlopen(request, timeout=10) as answer:
                return answer.status, answer.read()
        except urllib.error.HTTPError as error:
            return error.code, b''

    def load(self):
        self.voice.start()
        while not self.voice.ready:
            time.sleep(0.01)

    def test_ещё_грузится(self):
        self.assertEqual(self.ask({'text': 'привет'})[0], 503)

    def test_не_загрузился_говорит_почему_и_пробует_сам(self):
        self.addCleanup(setattr, main, 'RETRY_S', main.RETRY_S)
        main.RETRY_S = 0.2
        seen, fails = [], [RuntimeError('CUDA out of memory. Tried'), ValueError('x')]

        def load():
            seen.append(self.voice.failed)
            if fails:
                raise fails.pop(0)
            return self.engine

        self.voice._load = load
        with self.assertLogs('voice', 'ERROR'):
            self.load()
        self.assertEqual(seen, ['', 'memory', 'other'])
        with urllib.request.urlopen(f'http://127.0.0.1:{self.server.server_port}/health', timeout=10) as answer:
            self.assertEqual(json.load(answer), {'ready': True, 'failed': ''})

    def test_звук_такой_какой_ждёт_телефон(self):
        self.load()
        code, sound = self.ask({'name': 'Макс', 'text': 'привет'})
        self.assertEqual((code, self.engine.said), (200, ['Макс: привет.']))
        self.assertEqual(sound[:4] + sound[8:16], b'RIFFWAVEfmt ')
        self.assertEqual(int.from_bytes(sound[22:24], 'little'), 1)
        self.assertEqual(int.from_bytes(sound[24:28], 'little'), RATE)
        self.assertEqual(int.from_bytes(sound[40:44], 'little'), len(sound) - 44)
        # секунда тишины с каждой стороны обрезана
        self.assertAlmostEqual((len(sound) - 44) / 2 / RATE, 1.1, delta=0.05)

    def test_читать_нечего(self):
        self.load()
        self.assertEqual(self.ask({'text': '🔥🔥'})[0], 204)

    def test_мусор_не_роняет(self):
        self.load()
        for body, code in ((b'{', 400), (b'[]', 400), (b'null', 400), (b'x' * 9000, 413)):
            self.assertEqual(self.ask(body)[0], code)
        self.assertEqual(self.ask({'text': 'а'}, '/other')[0], 404)
        self.assertEqual(self.ask({'text': 'привет'})[0], 200)

    def test_сбой_одной_фразы_не_ломает_следующую(self):
        self.load()
        self.engine.fail = 'раз'
        with self.assertLogs('voice', 'ERROR'):
            self.assertEqual(self.ask({'text': 'раз'})[0], 500)
        self.assertEqual(self.ask({'text': 'два'})[0], 200)
        self.assertEqual(self.left, [])

    def test_голос_сломался_служба_выходит(self):
        self.load()
        self.engine.fail = '.'
        with self.assertLogs('voice', 'ERROR'):
            self.engine.error = 'CUDA out of memory'
            self.ask({'text': 'раз'})
            self.assertEqual(self.left, [])  # память займут и отдадут, голос цел
            self.engine.error = 'CUDA error: unknown error'
            self.ask({'text': 'раз'})
        self.assertEqual(self.left, [1])

    def test_чужие_буквы_и_сбой_подготовки(self):
        self.load()
        self.assertEqual(self.ask({'name': 'Макс', 'text': '你好'})[0], 503)
        self.assertEqual(self.ask({'text': '9' * 309 + 'р'})[0], 200)

        def broken(*_):
            raise OverflowError('тайна')

        self.addCleanup(setattr, main, 'message', main.message)
        main.message = broken
        with self.assertLogs('voice', 'ERROR') as log:
            self.assertEqual(self.ask({'text': 'а'})[0], 500)
        self.assertNotIn('тайна', str(log.output))

    def test_без_дела_не_остывает_а_за_делом_не_мешает(self):
        self.addCleanup(setattr, main, 'IDLE_S', main.IDLE_S)
        main.IDLE_S = 0.6
        self.load()
        for _ in range(5):
            time.sleep(0.2)
            self.ask({'text': 'раз'})
        self.assertEqual(self.engine.said, ['раз.'] * 5)
        time.sleep(1)
        self.assertEqual(self.engine.said[5:], ['Проверка связи.'])
        # сломался, пока никто не просил, — узнаём раньше зрителя
        self.engine.fail = 'связи'
        with self.assertLogs('voice', 'ERROR'):
            time.sleep(0.8)
        self.assertTrue(self.left)

    def test_телефон_на_связи_голос_тёплый(self):
        for name, value in (('WARM_S', 0.3), ('NEAR_S', 0.8)):
            self.addCleanup(setattr, main, name, getattr(main, name))
            setattr(main, name, value)
        self.load()
        time.sleep(0.5)
        self.assertEqual(self.engine.said, [])
        self.assertEqual(self.ask({}, '/soon')[0], 204)
        time.sleep(0.15)
        self.assertEqual(self.engine.said, ['Проверка связи.'])  # остыл — греется сразу
        time.sleep(0.4)
        self.assertEqual(len(self.engine.said), 2)
        time.sleep(1.2)
        # телефон ушёл — больше не греем
        self.assertLessEqual(len(self.engine.said), 3)

    def test_занят(self):
        self.load()
        self.addCleanup(setattr, main, 'WAIT_S', main.WAIT_S)
        main.WAIT_S = 0.1
        self.engine.hold.clear()
        first = threading.Thread(target=self.ask, args=({'text': 'раз'},))
        first.start()
        while not self.engine.said:
            time.sleep(0.01)
        self.assertEqual(self.ask({'text': 'два'})[0], 503)
        self.engine.hold.set()
        first.join()

    def test_спросивший_ушёл_не_дождавшись(self):
        self.load()
        self.addCleanup(setattr, self.server, 'handle_error', self.server.handle_error)
        broken = []
        self.server.handle_error = lambda *_: broken.append(1)
        self.engine.hold.clear()
        with socket.create_connection(('127.0.0.1', self.server.server_port)) as asked:
            asked.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack('ii', 1, 0))
            asked.sendall('POST /say HTTP/1.1\r\nContent-Length: 17\r\n\r\n{"text":"раз"}'.encode())
            while not self.engine.said:
                time.sleep(0.01)
        self.engine.hold.set()
        self.assertEqual(self.ask({'text': 'два'})[0], 200)
        self.assertEqual(broken, [])

    def test_брошенные_просьбы_очередь_не_держат(self):
        self.load()
        self.engine.hold.clear()
        first = threading.Thread(target=self.ask, args=({'text': 'раз'},))
        first.start()
        while not self.engine.said:
            time.sleep(0.01)
        for _ in range(2):
            with socket.create_connection(('127.0.0.1', self.server.server_port)) as asked:
                body = '{"text":"брошено"}'.encode()
                asked.sendall(b'POST /say HTTP/1.1\r\nContent-Length: %d\r\n\r\n' % len(body) + body)
                time.sleep(0.1)
        self.engine.hold.set()
        first.join()
        self.assertEqual(self.ask({'text': 'два'})[0], 200)
        self.assertEqual(self.engine.said, ['раз.', 'два.'])

    def test_громкость_ровная_и_без_хрипа(self):
        t = np.arange(24_000) / 24_000
        for loud in (0.02, 0.9, 3.0):
            x = np.frombuffer(wav(loud * np.sin(2 * np.pi * 220 * t), 24_000)[44:], '<i2') / 32767
            self.assertLessEqual(np.abs(x).max(), 0.9)
            self.assertAlmostEqual(float(np.sqrt((x ** 2).mean())), 0.14, delta=0.02)
        self.assertGreater(len(wav(np.zeros(24_000), 24_000)), 44)


if __name__ == '__main__':
    unittest.main()
