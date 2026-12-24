package n7.bondcast.faces

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import n7.bondcast.overlay.ImagePicture
import n7.bondcast.overlay.OverlayPicture
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.kCGBitmapByteOrder32Little

/** Int с ARGB в памяти iPhone лежит как BGRA — родной вид Core Graphics, переставлять ничего не надо. */
@OptIn(ExperimentalForeignApi::class)
internal actual class PixelPicture actual constructor(private val width: Int, private val height: Int) {

    private val target = ImagePicture(width, height)

    actual val picture: OverlayPicture get() = target

    actual fun write(pixels: IntArray) {
        pixels.usePinned { pinned ->
            val space = CGColorSpaceCreateDeviceRGB()
            val context = CGBitmapContextCreate(
                data = pinned.addressOf(0),
                width = width.convert(),
                height = height.convert(),
                bitsPerComponent = 8u,
                bytesPerRow = (width * 4).convert(),
                space = space,
                bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value or kCGBitmapByteOrder32Little,
            )
            CGColorSpaceRelease(space)
            val image = CGBitmapContextCreateImage(context)
            if (image != null) target.write(image)
            CGImageRelease(image)
            CGContextRelease(context)
        }
    }
}
