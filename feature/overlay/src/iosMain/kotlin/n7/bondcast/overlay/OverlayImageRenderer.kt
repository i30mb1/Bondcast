package n7.bondcast.overlay

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGBitmapContextGetBytesPerRow
import platform.CoreGraphics.CGBitmapContextGetData
import platform.CoreGraphics.CGContextClearRect
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextRestoreGState
import platform.CoreGraphics.CGContextSaveGState
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGRectMake
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Рисует все оверлеи эфира на прозрачный холст — на iOS его впечатывает в кадр камеры Swift (OverlayStamp). На Android
 * оверлеи рисуются прямо в кадр CameraX; здесь — отдельным слоем, но той же общей отрисовкой и в тех же пикселях кадра.
 *
 * Холст размером не с кадр, а с общий прямоугольник оверлеев: бейдж шагов занимает около полутора процентов кадра 1080p,
 * и рисовать ради него 8 МБ и смешивать их на каждом кадре эфира — зря греть телефон.
 *
 * Не потокобезопасен: зовите с одного потока. Холст переживает кадры, пока не меняется размер.
 */
@OptIn(ExperimentalForeignApi::class)
public class OverlayImageRenderer(private val compositor: OverlayCompositor) {

    private var context: CGContextRef? = null

    /** Размер холста — он с бейдж, а не с кадр, и путать их нельзя. */
    private var contextSize = OverlaySize(0, 0)

    /** Слой оверлеев для кадра [width]×[height]; null — рисовать нечего. Действителен до следующего вызова. */
    public fun render(width: Int, height: Int): OverlayImage? {
        if (!compositor.hasOverlays() || width <= 0 || height <= 0) return null
        val frame = OverlaySize(width, height)
        val area = areaOf(compositor.boundsAll(frame), frame) ?: return null
        val ctx = contextFor(area.width, area.height)
        CGContextClearRect(ctx, CGRectMake(0.0, 0.0, area.width.toDouble(), area.height.toDouble()))
        CGContextSaveGState(ctx)
        // ноль сверху слева, Y вниз — как у android.graphics.Canvas, под который написаны оверлеи
        CGContextTranslateCTM(ctx, 0.0, area.height.toDouble())
        CGContextScaleCTM(ctx, 1.0, -1.0)
        // холст — только кусок кадра, а оверлеи рисуют в координатах всего кадра
        CGContextTranslateCTM(ctx, -area.left.toDouble(), -area.top.toDouble())
        // кадр уже повернут мостом в горизонталь и не зеркален — поворачивать оверлей не нужно
        compositor.drawAll(OverlayFrame(IosOverlayCanvas(ctx), frame, rotationDegrees = 0, isMirror = false))
        CGContextRestoreGState(ctx)
        val pixels = CGBitmapContextGetData(ctx) ?: return null
        return OverlayImage(pixels, CGBitmapContextGetBytesPerRow(ctx).toInt(), area.width, area.height, area.left, area.top)
    }

    /**
     * Целый прямоугольник внутри кадра: границы наружу, иначе срезало бы сглаженный край. И чётные: цвет в кадре эфира один
     * на два пикселя, и сдвинутую на пиксель картинку пришлось бы перерисовывать.
     * null в [bounds] — границы неизвестны, берём кадр целиком; null на выходе — рисовать нечего.
     */
    private fun areaOf(bounds: OverlayRect?, frame: OverlaySize): Area? {
        if (bounds == null) return Area(0, 0, frame.width, frame.height)
        val left = floor(bounds.left).toInt().coerceIn(0, frame.width) / 2 * 2
        val top = floor(bounds.top).toInt().coerceIn(0, frame.height) / 2 * 2
        val right = ((ceil(bounds.right).toInt() + 1) / 2 * 2).coerceIn(left, frame.width)
        val bottom = ((ceil(bounds.bottom).toInt() + 1) / 2 * 2).coerceIn(top, frame.height)
        return if (right > left && bottom > top) Area(left, top, right - left, bottom - top) else null
    }

    private class Area(val left: Int, val top: Int, val width: Int, val height: Int)

    public fun release() {
        CGContextRelease(context)
        context = null
    }

    private fun contextFor(width: Int, height: Int): CGContextRef {
        val size = OverlaySize(width, height)
        context?.let { if (contextSize == size) return it }
        release()
        return bgraContext(width, height).also {
            context = it
            contextSize = size
        }
    }
}

/**
 * Слой оверлеев: BGRA с предумноженной альфой, строки по [rowBytes] байт сверху вниз, и левый верхний угол слоя в пикселях
 * кадра эфира. Без UIImage — по той же причине, что и [ImagePicture].
 */
@OptIn(ExperimentalForeignApi::class)
public class OverlayImage(
    public val pixels: COpaquePointer,
    public val rowBytes: Int,
    public val width: Int,
    public val height: Int,
    public val left: Int,
    public val top: Int,
)
