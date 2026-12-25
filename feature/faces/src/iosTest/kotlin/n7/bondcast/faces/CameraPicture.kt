package n7.bondcast.faces

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreVideo.CVBufferSetAttachment
import platform.CoreVideo.CVPixelBufferCreate
import platform.CoreVideo.CVPixelBufferGetBaseAddressOfPlane
import platform.CoreVideo.CVPixelBufferGetBytesPerRowOfPlane
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.CVPixelBufferRefVar
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVAttachmentMode_ShouldPropagate
import platform.CoreVideo.kCVImageBufferYCbCrMatrixKey
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
import platform.CoreVideo.kCVReturnSuccess
import platform.Foundation.writeToFile
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.posix.memcpy
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Кадр «от камеры» для тестов: NV12, строки сверху вниз. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class CameraPicture(
    val width: Int,
    val height: Int,
    format: UInt = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
    matrix: CFStringRef? = null,
) {
    val buffer: CVPixelBufferRef = memScoped {
        val made = alloc<CVPixelBufferRefVar>()
        assertEquals(kCVReturnSuccess, CVPixelBufferCreate(null, width.convert(), height.convert(), format, null, made.ptr))
        assertNotNull(made.value)
    }

    init {
        if (matrix != null) CVBufferSetAttachment(buffer, kCVImageBufferYCbCrMatrixKey, matrix, kCVAttachmentMode_ShouldPropagate)
    }

    fun release() = CFRelease(buffer)

    /** Яркость всех точек, за ней пары цвета. */
    fun bytes(): ByteArray = ByteArray(width * height * 3 / 2).also { all -> lines(all) { ours, theirs -> memcpy(ours, theirs, width.convert()) } }

    fun fill(bytes: ByteArray) = lines(bytes) { ours, theirs -> memcpy(theirs, ours, width.convert()) }

    private inline fun lines(all: ByteArray, copy: (ours: CPointer<ByteVar>, theirs: CPointer<ByteVar>) -> Unit) {
        CVPixelBufferLockBaseAddress(buffer, 0u)
        all.usePinned { pinned ->
            for (plane in 0..1) {
                val base = assertNotNull(CVPixelBufferGetBaseAddressOfPlane(buffer, plane.convert())).reinterpret<ByteVar>()
                val row = CVPixelBufferGetBytesPerRowOfPlane(buffer, plane.convert()).toLong()
                for (y in 0 until (height shr plane)) copy(pinned.addressOf((plane * height + y) * width), assertNotNull(base + y * row))
            }
        }
        CVPixelBufferUnlockBaseAddress(buffer, 0u)
    }

    companion object {
        /** Из RGB по точкам, BT.709 с узким размахом — обычный кадр iPhone. */
        fun bytesOf(width: Int, height: Int, color: (x: Int, y: Int) -> FloatArray): ByteArray {
            val all = ByteArray(width * height * 3 / 2)
            for (y in 0 until height) for (x in 0 until width) {
                val c = Yuv.of(color(x, y))
                all[y * width + x] = c[0].toInt().toByte()
                if (x % 2 == 0 && y % 2 == 0) for (i in 0..1) all[width * height + y / 2 * width + x + i] = c[1 + i].toInt().toByte()
            }
            return all
        }

        /** Для глаз. */
        fun save(bytes: ByteArray, width: Int, height: Int, path: String) {
            val pixels = ByteArray(width * height * 4)
            for (y in 0 until height) for (x in 0 until width) {
                val rgb = Yuv.rgb(bytes, width, height, x, y)
                for (i in 0..2) pixels[(y * width + x) * 4 + i] = (rgb[i] * 255 + .5f).toInt().toByte()
            }
            pixels.usePinned {
                val context = CGBitmapContextCreate(
                    it.addressOf(0), width.convert(), height.convert(), 8u, (width * 4).convert(),
                    CGColorSpaceCreateDeviceRGB(), CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
                )
                UIImagePNGRepresentation(UIImage.imageWithCGImage(CGBitmapContextCreateImage(context)))?.writeToFile(path, atomically = false)
            }
        }
    }
}

/** BT.709 с узким размахом, посчитанный отдельно от шейдеров. */
internal object Yuv {
    fun of(c: FloatArray): FloatArray {
        val y = .2126f * c[0] + .7152f * c[1] + .0722f * c[2]
        return floatArrayOf(16.5f + 219 * y, 128.5f + 224 * (c[2] - y) / 1.8556f, 128.5f + 224 * (c[0] - y) / 1.5748f)
    }

    fun rgb(bytes: ByteArray, width: Int, height: Int, x: Int, y: Int): FloatArray {
        val chroma = width * height + y / 2 * width + x / 2 * 2
        val l = ((bytes[y * width + x].toInt() and 255) - 16) / 219f
        val cb = ((bytes[chroma].toInt() and 255) - 128) / 224f
        val cr = ((bytes[chroma + 1].toInt() and 255) - 128) / 224f
        val r = l + 1.5748f * cr
        val b = l + 1.8556f * cb
        return floatArrayOf(r, (l - .2126f * r - .0722f * b) / .7152f, b).map { it.coerceIn(0f, 1f) }.toFloatArray()
    }
}
