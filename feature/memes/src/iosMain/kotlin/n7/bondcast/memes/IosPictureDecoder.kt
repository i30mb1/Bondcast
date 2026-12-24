package n7.bondcast.memes

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import n7.bondcast.overlay.ImagePicture
import n7.bondcast.overlay.OverlayPicture
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.ImageIO.CGImageSourceCreateImageAtIndex
import platform.ImageIO.CGImageSourceCreateWithData

/** Системный распаковщик: WebP с прозрачностью iOS понимает с 14-й версии. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosPictureDecoder : PictureDecoder {

    override fun blank(width: Int, height: Int): OverlayPicture = ImagePicture(width, height)

    override fun decode(bytes: ByteArray, length: Int, into: OverlayPicture): Boolean = autoreleasepool {
        val data = dataOf(bytes, length) ?: return false
        try {
            val image = firstImage(data) ?: return false
            try {
                // размер известен до распаковки: кадр крупнее обещанного память не займёт
                val isPromised = CGImageGetWidth(image).toInt() == into.width && CGImageGetHeight(image).toInt() == into.height
                if (isPromised) (into as ImagePicture).write(image)
                isPromised
            } finally {
                CGImageRelease(image)
            }
        } finally {
            CFRelease(data)
        }
    }

    private fun dataOf(bytes: ByteArray, length: Int): CFDataRef? {
        if (length !in 1..bytes.size) return null
        return bytes.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), length.convert()) }
    }

    private fun firstImage(data: CFDataRef): CGImageRef? {
        val source = CGImageSourceCreateWithData(data, null) ?: return null
        return try {
            CGImageSourceCreateImageAtIndex(source, 0u, null)
        } finally {
            CFRelease(source)
        }
    }
}
