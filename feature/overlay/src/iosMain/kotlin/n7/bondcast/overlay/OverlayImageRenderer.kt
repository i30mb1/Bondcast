package n7.bondcast.overlay

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextClearRect
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextRestoreGState
import platform.CoreGraphics.CGContextSaveGState
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Little
import platform.UIKit.UIImage
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Рисует все оверлеи эфира в прозрачную картинку — на iOS её кладёт поверх камеры HaishinKit
 * (ImageScreenObject). На Android оверлеи рисуются прямо в кадр CameraX; здесь — отдельным слоем,
 * но той же общей отрисовкой и в тех же пикселях кадра.
 *
 * Картинка размером не с кадр, а с общий прямоугольник оверлеев: бейдж шагов занимает около
 * полутора процентов кадра 1080p, и рисовать ради него 8 МБ, гонять их в GPU дважды в секунду и
 * смешивать на каждом кадре эфира по всей площади — зря греть телефон.
 *
 * Не потокобезопасен: зовите с одного потока. Буфер переживает кадры, пока не меняется размер.
 */
@OptIn(ExperimentalForeignApi::class)
public class OverlayImageRenderer(private val compositor: OverlayCompositor) {

    private var context: CGContextRef? = null
    /** Размер буфера — он с бейдж, а не с кадр, и путать их нельзя. */
    private var contextSize = OverlaySize(0, 0)

    /** Слой оверлеев для кадра [width]×[height]; null — рисовать нечего. */
    public fun render(width: Int, height: Int): OverlayImage? {
        if (!compositor.hasOverlays() || width <= 0 || height <= 0) return null
        val frame = OverlaySize(width, height)
        val area = areaOf(compositor.boundsAll(frame), frame) ?: return null
        val ctx = contextFor(area.width, area.height) ?: return null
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
        val cg = CGBitmapContextCreateImage(ctx) ?: return null
        val image = UIImage.imageWithCGImage(cg)
        CGImageRelease(cg)
        return OverlayImage(image, area.left, area.top)
    }

    /**
     * Целый прямоугольник внутри кадра: границы наружу, иначе срезало бы сглаженный край.
     * null в [bounds] — границы неизвестны, берём кадр целиком; null на выходе — рисовать нечего.
     */
    private fun areaOf(bounds: OverlayRect?, frame: OverlaySize): Area? {
        if (bounds == null) return Area(0, 0, frame.width, frame.height)
        val left = floor(bounds.left).toInt().coerceIn(0, frame.width)
        val top = floor(bounds.top).toInt().coerceIn(0, frame.height)
        val right = ceil(bounds.right).toInt().coerceIn(left, frame.width)
        val bottom = ceil(bounds.bottom).toInt().coerceIn(top, frame.height)
        return if (right > left && bottom > top) Area(left, top, right - left, bottom - top) else null
    }

    private class Area(val left: Int, val top: Int, val width: Int, val height: Int)

    public fun release() {
        context?.let { CGContextRelease(it) }
        context = null
    }

    private fun contextFor(width: Int, height: Int): CGContextRef? {
        if (context != null && contextSize.width == width && contextSize.height == height) return context
        release()
        val space = CGColorSpaceCreateDeviceRGB()
        // BGRA с предумноженной альфой — родной формат Core Graphics и Core Image на iOS
        context = CGBitmapContextCreate(
            data = null,
            width = width.toULong(),
            height = height.toULong(),
            bitsPerComponent = 8u,
            bytesPerRow = 0u,
            space = space,
            bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value or kCGBitmapByteOrder32Little,
        )
        CGColorSpaceRelease(space)
        contextSize = OverlaySize(width, height)
        return context
    }
}

/** Слой оверлеев: картинка и её левый верхний угол в пикселях кадра эфира. */
public class OverlayImage(
    public val image: UIImage,
    public val left: Int,
    public val top: Int,
)
