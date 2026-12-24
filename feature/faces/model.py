"""Собрать faces.task: штатная модель MediaPipe, в которой поиск лица заменён на дальний BlazeFace.

python feature/faces/model.py         — модель приложения
python feature/faces/model.py --lab   — ещё штатная и «sparse» для сравнения в :lab:faces

Обе части — Google, Apache 2.0. Файлы внутри лежат без сжатия: сжатые MediaPipe не читает.
"""
import hashlib, io, pathlib, sys, urllib.request, zipfile

STOCK = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"
HUB = "https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range"
FULL = (HUB + "/resolve/main/blaze_face_full_range.tflite", "3698b18f063835bc609069ef052228fbe86d9c9a6dc8dcb7c7c2d69aed2b181b")
SPARSE = (HUB + "-Sparse/resolve/main/blaze_face_full_range_sparse.tflite", "2c3728e6da56f21e21a320433396fb06d40d9088f2247c05e5635a688d45dfe1")


def load(url):
    with urllib.request.urlopen(url) as reply:
        return reply.read()


def build(stock, detector, target):
    url, sha = detector
    data = load(url)
    assert hashlib.sha256(data).hexdigest() == sha, "поиск лица скачался не тот"
    with zipfile.ZipFile(io.BytesIO(stock)) as source, zipfile.ZipFile(target, "w", zipfile.ZIP_STORED) as out:
        for name in source.namelist():
            out.writestr(zipfile.ZipInfo(name), data if name == "face_detector.tflite" else source.read(name))
    print(target, target.stat().st_size)


here = pathlib.Path(__file__).resolve().parent
stock = load(STOCK)
build(stock, FULL, here / "src/androidMain/assets/faces.task")
if "--lab" in sys.argv:
    lab = here.parent.parent / "lab/faces/src/main/assets"
    lab.mkdir(parents=True, exist_ok=True)
    build(stock, SPARSE, lab / "sparse.task")
    (lab / "stock.task").write_bytes(stock)
