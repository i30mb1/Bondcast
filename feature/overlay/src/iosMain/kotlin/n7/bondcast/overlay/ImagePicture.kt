package n7.bondcast.overlay

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextClearRect
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Little
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner

/**
 * Картинка, которую перезаписывают на месте. Пишет и рисует не одновременно: за этим следит зовущий.
 *
 * Только ссылки Core Graphics, без UIImage: обёртку Kotlin отпускает сборщик мусора, а он не видит, что за ней мегабайт
 * пикселей, — у мема в 20 к/с их накопились бы сотни мегабайт.
 */
@OptIn(ExperimentalForeignApi::class)
public class ImagePicture(override val width: Int, override val height: Int) : OverlayPicture {

    private val memory = Memory(bgraContext(width, height))

    @Suppress("unused")
    @OptIn(ExperimentalNativeApi::class)
    private val cleaner = createCleaner(memory) { it.free() }

    /** null — ещё пустая. Действительна до следующего [write]. */
    internal val image: CGImageRef? get() = memory.image

    /** Перерисовать картинкой [from], растянув её на всю площадь. */
    public fun write(from: CGImageRef) {
        // пока жив прежний снимок, рисование сначала скопировало бы под него всю память
        memory.dropImage()
        val area = CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble())
        CGContextClearRect(memory.context, area)
        CGContextDrawImage(memory.context, area, from)
        memory.image = CGBitmapContextCreateImage(memory.context)
    }

    private class Memory(val context: CGContextRef) {
        var image: CGImageRef? = null

        fun dropImage() {
            CGImageRelease(image)
            image = null
        }

        fun free() {
            dropImage()
            CGContextRelease(context)
        }
    }
}

/** Холст в родном для iOS виде: BGRA с предумноженной альфой. */
@OptIn(ExperimentalForeignApi::class)
internal fun bgraContext(width: Int, height: Int): CGContextRef {
    val space = CGColorSpaceCreateDeviceRGB()
    val context = CGBitmapContextCreate(
        data = null,
        width = width.toULong(),
        height = height.toULong(),
        bitsPerComponent = 8u,
        bytesPerRow = 0u,
        space = space,
        bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value or kCGBitmapByteOrder32Little,
    )
    CGColorSpaceRelease(space)
    return checkNotNull(context) { "нет памяти под картинку ${width}x$height" }
}
