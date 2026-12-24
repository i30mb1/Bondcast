"""Скачивание модели при сборке: обрывы, чужой файл, отказ сервера."""
import hashlib
import importlib.util
import io
import tempfile
import threading
import unittest
from contextlib import redirect_stdout
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MODELS = Path(__file__).resolve().parent.parent / 'models'
spec = importlib.util.spec_from_file_location('fetch', MODELS / 'fetch.py')
fetch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fetch)

DATA = bytes(range(256)) * 4000
SHA = hashlib.sha256(DATA).hexdigest()


class Server(BaseHTTPRequestHandler):
    """Отдаёт не больше piece байт за раз и рвёт связь, как плохая сеть."""

    def do_GET(self):
        plan = self.server.plan
        self.server.asked.append((self.path, self.headers.get('Range')))
        code = plan['codes'].pop(0) if plan['codes'] else 0
        if code:
            self.send_response(code)
            self.send_header('Content-Length', '0')
            return self.end_headers()
        start = int(self.headers['Range'][6:-1]) if 'Range' in self.headers and plan['ranges'] else 0
        self.send_response(206 if start else 200)
        self.send_header('Content-Length', str(len(plan['data']) - start))
        self.end_headers()
        self.wfile.write(plan['data'][start:start + plan['piece']])

    def log_message(self, *_):
        pass


class Fetch(unittest.TestCase):
    def setUp(self):
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), Server)
        self.server.asked = []
        self.server.plan = {'codes': [], 'data': DATA, 'piece': len(DATA), 'ranges': True}
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dir = Path(folder.name)
        self.hub = f'http://127.0.0.1:{self.server.server_port}'
        self.waits = []

    def fetch(self, **plan):
        self.server.plan.update(plan)
        with redirect_stdout(io.StringIO()):
            fetch.fetch(f'{self.hub}/a', self.dir / 'sub/a', SHA, wait=self.waits.append)
        self.assertEqual((self.dir / 'sub/a').read_bytes(), DATA)
        self.assertEqual([p.name for p in (self.dir / 'sub').iterdir()], ['a'])

    def test_обрыв_продолжает_с_того_же_места(self):
        self.fetch(piece=300_000)
        self.assertEqual([r for _, r in self.server.asked], [None, 'bytes=300000-', 'bytes=600000-', 'bytes=900000-'])

    def test_сбой_сервера_пережидает(self):
        self.fetch(codes=[503, 429, 500])
        self.assertEqual(self.waits, [2, 4, 8])

    def test_сервер_не_умеет_с_середины(self):
        (self.dir / 'sub').mkdir()
        (self.dir / 'sub/a.part').write_bytes(b'old')
        self.fetch(ranges=False)

    def test_чужой_файл_не_проходит(self):
        with self.assertRaisesRegex(fetch.Refused, 'sha256'):
            self.fetch(data=b'x' * 100)
        self.assertEqual(list((self.dir / 'sub').iterdir()), [])
        self.assertEqual(len(self.server.asked), 2)

    def test_файла_нет_не_повторяет(self):
        with self.assertRaisesRegex(fetch.Refused, '404'):
            self.fetch(codes=[404])
        self.assertEqual(len(self.server.asked), 1)

    def test_связи_нет_совсем(self):
        with self.assertRaises(fetch.Refused):
            self.fetch(piece=0)
        self.assertEqual(len(self.server.asked), fetch.TRIES)

    def test_вся_модель_с_процентами(self):
        (self.dir / 'list.txt').write_text(f'# имя\r\nwho/what abc\r\n{SHA} {len(DATA)} a.bin\r\n{SHA} {len(DATA)} in/b.bin\r\n', encoding='utf-8')
        out = io.StringIO()
        with redirect_stdout(out):
            fetch.main(str(self.dir / 'list.txt'), str(self.dir / 'to'), self.hub)
        self.assertEqual([p for p, _ in self.server.asked], ['/who/what/resolve/abc/a.bin', '/who/what/resolve/abc/in/b.bin'])
        self.assertIn('[50%]', out.getvalue())
        self.assertIn('[100%]', out.getvalue())

    def test_списки_целые(self):
        for name in ('mat-tts-v2.txt', 'ruaccent.txt'):
            repo, commit, files = fetch.read_list(MODELS / name)
            self.assertRegex(commit, '^[0-9a-f]{40}$')
            self.assertTrue(files and all(len(sha) == 64 and size > 0 for sha, size, _ in files), repo)


if __name__ == '__main__':
    unittest.main()
