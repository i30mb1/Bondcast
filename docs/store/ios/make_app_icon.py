"""Иконка App Store 1024×1024 — та же картинка, что у Android (ic_launcher_foreground).

Перерисовка, а не растяжение: на Android иконка лежит растром 432 px, в 1024 она была бы мыльной.
Координаты сняты с ic_launcher_foreground.webp (432 px = 108 dp), кадр — видимая зона
адаптивной иконки, центральные 72 dp: ровно то, что человек видит на Android.

    python docs/store/ios/make_app_icon.py
"""
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

SIZE = 1024
SS = 4  # сглаживание: рисуем в 4 раза крупнее и уменьшаем
CROP0, CROP = 72, 288  # видимая зона адаптивной иконки в координатах 432 px

BLUE = (59, 130, 246)
LINE = (35, 77, 146)  # синий на половинной прозрачности поверх тёмного фона — как в оригинале


def k(v: float) -> float:
    """Координата 432-px оригинала → пиксель холста со сглаживанием."""
    return (v - CROP0) * SIZE * SS / CROP


def background(n: int) -> Image.Image:
    # радиальный градиент: светлее у левого верхнего угла, к краям почти чёрный
    y, x = np.mgrid[0:n, 0:n] / n
    d = np.clip(np.hypot(x - 0.22, y - 0.18) / 0.95, 0, 1)
    top, bottom = np.array([34, 34, 36]), np.array([10, 10, 11])
    rgb = top + (bottom - top) * d[..., None]
    return Image.fromarray(rgb.astype(np.uint8), "RGB")


def main() -> None:
    n = SIZE * SS
    img = background(n)
    draw = ImageDraw.Draw(img)
    dots = [(135, 148.5), (121, 215.5), (134.5, 282.5)]
    joint = (208, 215.5)
    for dx, dy in dots:
        draw.line([(k(dx), k(dy)), (k(joint[0]), k(joint[1]))], fill=LINE, width=round(5.5 * SIZE * SS / CROP))
    for dx, dy in dots:
        r = 15.5 * SIZE * SS / CROP
        draw.ellipse([k(dx) - r, k(dy) - r, k(dx) + r, k(dy) + r], fill=BLUE)
    draw.polygon([(k(211), k(167.5)), (k(211), k(263.5)), (k(298.5), k(215.5))], fill=BLUE)
    out = Path(__file__).resolve().parents[3] / "iosApp/Bondcast/Assets.xcassets/AppIcon.appiconset/AppIcon.png"
    # App Store не принимает прозрачность в иконке — сохраняем RGB
    img.resize((SIZE, SIZE), Image.LANCZOS).save(out, "PNG")
    print(out)


if __name__ == "__main__":
    main()
