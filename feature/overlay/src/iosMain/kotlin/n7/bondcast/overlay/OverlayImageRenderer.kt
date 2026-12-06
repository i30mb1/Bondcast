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

/**
 * Рисует все оверлеи эфира в прозрачную картинку размером с кадр — на iOS её кладёт поверх
 * камеры HaishinKit (ImageScreenObject). На Android оверлеи рисуются прямо в кадр CameraX;
 * здесь — отдельным слоем, но той же общей отрисовкой и в тех же пикселях кадра.
 *
 * Не потокобезопасен: зовите с одного потока. Буфер один на весь размер, между кадрами очищается.
 */
@OptIn(ExperimentalForeignApi::class)
public class OverlayImageRenderer(private val compositor: OverlayCompositor) {

    private var context: CGContextRef? = null
    private var size = OverlaySize(0, 0)

    /** Слой оверлеев для кадра [width]×[height]; null — рисовать нечего. */
    public fun render(width: Int, height: Int): UIImage? {
        if (!compositor.hasOverlays() || width <= 0 || height <= 0) return null
        val ctx = contextFor(width, height) ?: return null
        CGContextClearRect(ctx, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()))
        CGContextSaveGState(ctx)
        // ноль сверху слева, Y вниз — как у android.graphics.Canvas, под который написаны оверлеи
        CGContextTranslateCTM(ctx, 0.0, height.toDouble())
        CGContextScaleCTM(ctx, 1.0, -1.0)
        // кадр уже повернут мостом в горизонталь и не зеркален — поворачивать оверлей не нужно
        compositor.drawAll(OverlayFrame(IosOverlayCanvas(ctx), size, rotationDegrees = 0, isMirror = false))
        CGContextRestoreGState(ctx)
        val cg = CGBitmapContextCreateImage(ctx) ?: return null
        val image = UIImage.imageWithCGImage(cg)
        CGImageRelease(cg)
        return image
    }

    public fun release() {
        context?.let { CGContextRelease(it) }
        context = null
    }

    private fun contextFor(width: Int, height: Int): CGContextRef? {
        if (context != null && size.width == width && size.height == height) return context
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
        size = OverlaySize(width, height)
        return context
    }
}
