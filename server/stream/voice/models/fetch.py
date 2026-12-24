"""
Скачивает модель при сборке образа: python fetch.py mat-tts-v2.txt /models/mat-tts-v2

В списке — страница и коммит, дальше файлы: sha256, размер, имя. Оборвалась связь — продолжает с того же места. Чужой или битый файл
в образ не попадёт. Только стандартная библиотека: слой с моделью стоит до остальных пакетов.
"""
import errno
import hashlib
import http.client
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

HUB = 'https://huggingface.co'
TRIES = 30  # подряд и без единого нового байта, то есть около четверти часа без связи
TIMEOUT_S = 30
CHUNK = 1 << 20


class Refused(Exception):
    """Пробовать снова бесполезно."""


def read_list(path: Path) -> tuple[str, str, list[tuple[str, int, str]]]:
    lines = [line.split() for line in path.read_text(encoding='utf-8').splitlines() if line and not line.startswith('#')]
    repo, commit = lines[0]
    return repo, commit, [(sha, int(size), name) for sha, size, name in lines[1:]]


def fetch(url: str, path: Path, sha: str, progress=lambda done: None, wait=time.sleep) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_name(path.name + '.part')
    failed, spoiled = 0, False
    while True:
        before = _size(part)
        try:
            whole = _continue(url, part, progress)
        except urllib.error.HTTPError as error:
            if error.code == 416:
                part.unlink()  # на диске больше, чем есть на сервере
            elif error.code < 500 and error.code not in (408, 429):
                raise Refused(f'{url}: ответ {error.code}') from error
            whole, reason = False, f'ответ {error.code}'
        except (OSError, http.client.HTTPException) as error:  # OSError — это и URLError, и обрыв посреди файла
            if error.args and error.args[0] == errno.ENOSPC:
                raise Refused(f'{path.name}: No space left on device') from error  # эти слова ищет панель
            whole, reason = False, str(error)
        else:
            reason = 'связь оборвалась'
        if whole:
            if _sha256(part) == sha:
                part.replace(path)
                return
            part.unlink()
            if spoiled:
                raise Refused(f'{path.name}: файл не тот, sha256 не сошлась дважды')
            spoiled = True
            continue
        failed = 0 if _size(part) > before else failed + 1
        if failed >= TRIES:
            raise Refused(f'{path.name}: {reason}')
        print(f'{path.name}: {reason}, продолжаю', flush=True)
        wait(min(30, 2 ** failed))


def _continue(url: str, part: Path, progress) -> bool:
    """Докачать хвост. True — файл весь."""
    have = _size(part)
    request = urllib.request.Request(url, headers={'Range': f'bytes={have}-'} if have else {})
    with urllib.request.urlopen(request, timeout=TIMEOUT_S) as answer:
        if answer.status != 206:
            have = 0  # сервер не умеет с середины
        total = have + int(answer.headers['Content-Length'])
        with part.open('ab' if have else 'wb') as out:
            while chunk := answer.read(CHUNK):
                out.write(chunk)
                have += len(chunk)
                progress(have)
    return have == total


def _size(path: Path) -> int:
    return path.stat().st_size if path.exists() else 0


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as file:
        while chunk := file.read(CHUNK):
            digest.update(chunk)
    return digest.hexdigest()


def main(list_path: str, target: str, hub: str = HUB) -> None:
    repo, commit, files = read_list(Path(list_path))
    total = sum(size for _, size, _ in files)
    ready, shown = 0, -1

    def progress(done: int) -> None:
        nonlocal shown
        percent = (ready + done) * 100 // total
        if percent > shown:
            shown = percent
            print(f'[{percent}%]', flush=True)  # по этим строкам проценты показывает панель

    for sha, size, name in files:
        fetch(f'{hub}/{repo}/resolve/{commit}/{name}', Path(target) / name, sha, progress)
        ready += size
        print(f'готово: {name}', flush=True)


if __name__ == '__main__':
    try:
        main(*sys.argv[1:])
    except Refused as error:
        sys.exit(f'модель не скачалась: {error}')
