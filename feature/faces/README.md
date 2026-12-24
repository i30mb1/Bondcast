# Эффекты на лицах

Рвота, радуга, огонь и другое поверх лица в эфире. Пока проба: в приложение не подключено.

## Как устроено

- **Лица** ищет MediaPipe Face Landmarker 1.4.0 с одной моделью на обеих платформах, на процессоре. Android — `MediaPipeFaceFinder`,
  iPhone — Swift-пакет `iosApp/Faces`. Оба отдают 11 точек (`FacePart`).
- **Всё остальное общее** (`commonMain`): слежение и сглаживание (`FaceTracker`), жидкость (`LiquidField`), каталог (`FaceEffects`),
  рисование (`FaceEffectOverlay`) через те же оверлеи, что у мемов и шагов.
- **Новый эффект** — запись в `FaceEffects` из готовых слоёв: `Pour` струя, `Splash` кляксы на камере, `Tint` цвет лица, `OpenMouth`,
  `Sticker` наклейка, `Burst` разлёт картинок, `Beam` луч. Код платформ не меняется.

## Модель

`faces.task` — штатная модель Google, в которой поиск лица заменён на дальний BlazeFace тоже от Google: штатный рассчитан на селфи.
Самое мелкое лицо в кадре 1280×720: штатная — около 180 точек, эта — около 100. Собирает `python feature/faces/model.py`.
Обе части — Apache 2.0.

## Проба на Android

`./gradlew :lab:faces:assembleRelease` ставит отдельное приложение `n7.bondcast.faces`: живая камера, кнопки эффектов, «Точки» — сверка
координат. Замеры — в начале `LabActivity.kt`. Для `--es mode bench` сначала `python feature/faces/model.py --lab`.

## Проба на iPhone

Только на Маке: `.github/workflows/ios-faces.yml` проверяет на симуляторе модель (точки на лице) и рисование всех эффектов.
