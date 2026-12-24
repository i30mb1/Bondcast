package n7.bondcast.overlay

/**
 * Холст оверлея — ровно то, что нужно оверлеям эфира, и ничего больше.
 *
 * Свой интерфейс, а не `android.graphics.Canvas`: оверлеи (бейдж шагов и будущие) — общий код,
 * а рисуют они на Android в кадр CameraX, на iOS — в CVPixelBuffer через Core Graphics.
 * Цвета — ARGB в Int, как `android.graphics.Color`; координаты — пиксели буфера.
 */
public interface OverlayCanvas {

    /** Запомнить преобразование; вернуть уровень для [restoreToCount]. */
    public fun save(): Int

    public fun restoreToCount(count: Int)

    /** Поворот по часовой стрелке на [degrees] вокруг ([px], [py]). */
    public fun rotate(degrees: Float, px: Float, py: Float)

    /** Масштаб вокруг ([px], [py]); `sx = -1` — зеркало по горизонтали. */
    public fun scale(sx: Float, sy: Float, px: Float, py: Float)

    public fun fillRect(left: Float, top: Float, right: Float, bottom: Float, color: Int)

    public fun fillRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, color: Int)

    public fun strokeRoundRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        strokeWidth: Float,
        color: Int,
    )

    public fun fillOval(left: Float, top: Float, right: Float, bottom: Float, color: Int)

    /** Ширина строки при кегле [sizePx]. */
    public fun measureText(text: String, sizePx: Float, bold: Boolean): Float

    /**
     * Чернильные границы строки по вертикали относительно базовой линии (верх отрицательный):
     * по ним центруют цифры — у них нет выносных элементов, и центровка по ascent/descent сажает их вниз.
     */
    public fun inkVerticalBounds(text: String, sizePx: Float, bold: Boolean): InkBounds

    /** Строка с базовой линией на [y]; [centerX] — центр строки по горизонтали. */
    public fun drawTextCentered(text: String, centerX: Float, y: Float, sizePx: Float, bold: Boolean, color: Int)

    /** Картинка целиком, растянутая в прямоугольник со сглаживанием. */
    public fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float)

    /** То же, но полупрозрачно. @param alpha 0 — не видно, 1 — как есть. */
    public fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float, alpha: Float): Unit =
        drawPicture(picture, left, top, right, bottom)
}

/** Рисует картинку заранее, чтобы на каждом кадре эфира её оставалось только наложить. Зовите с одного потока. */
public interface OverlayPainter {
    /** Ширина строки — та же, что будет у [OverlayCanvas] в [paint]. */
    public fun measureText(text: String, sizePx: Float, bold: Boolean): Float

    /** Прозрачный холст, ноль сверху слева. */
    public fun paint(width: Int, height: Int, draw: (OverlayCanvas) -> Unit): OverlayPicture
}

public expect fun overlayPainter(): OverlayPainter

/** Готовая к рисованию картинка своей платформы: Android — `BitmapPicture`, iOS — `ImagePicture`. */
public interface OverlayPicture {
    public val width: Int
    public val height: Int
}

public data class InkBounds(public val top: Float, public val bottom: Float) {
    public val centerY: Float get() = (top + bottom) / 2f
}

/** ARGB-цвет, как `android.graphics.Color.argb`. */
public fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
    (alpha and 0xFF shl 24) or (red and 0xFF shl 16) or (green and 0xFF shl 8) or (blue and 0xFF)

public const val WHITE: Int = -0x1
