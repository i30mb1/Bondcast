package n7.bondcast.faces

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.convert
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import platform.CoreVideo.CVPixelBufferGetBaseAddressOfPlane
import platform.CoreVideo.CVPixelBufferGetBytesPerRowOfPlane
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.CoreVideo.kCVReturnSuccess
import platform.Metal.MTLBlitCommandEncoderProtocol
import platform.Metal.MTLBufferProtocol
import platform.Metal.MTLDeviceProtocol
import platform.Metal.MTLOriginMake
import platform.Metal.MTLResourceStorageModeShared
import platform.Metal.MTLSizeMake
import platform.Metal.MTLTextureProtocol
import platform.posix.memcpy

/**
 * Кадр камеры в своей памяти, общей для процессора и чипа: обе плоскости подряд, строки как у камеры.
 *
 * Сами буферы камеры чипу не даём. Их считанные штуки, а обёртку картинки Kotlin отпускает, когда дойдёт сборщик мусора, — камера встала
 * бы. И рисовать прямо в них нельзя: не успей чип к сроку, он дописывал бы в кадр, который уже ушёл в эфир.
 */
@OptIn(ExperimentalForeignApi::class)
internal class CameraPlanes(device: MTLDeviceProtocol, private val width: Int, private val height: Int) {

    private val row = MetalArtGpu.aligned(width)
    private val lumaSize = row * height
    private val buffer: MTLBufferProtocol = checkNotNull(
        device.newBufferWithLength((lumaSize + lumaSize / 2).convert(), MTLResourceStorageModeShared),
    ) { "нет памяти под кадр $width×$height" }

    fun take(camera: CVPixelBufferRef) = copy(camera, kCVPixelBufferLock_ReadOnly) { ours, theirs, size -> memcpy(ours, theirs, size.convert()) }

    fun give(camera: CVPixelBufferRef) = copy(camera, 0u) { ours, theirs, size -> memcpy(theirs, ours, size.convert()) }

    private inline fun copy(camera: CVPixelBufferRef, lock: ULong, line: (ours: CPointer<ByteVar>, theirs: CPointer<ByteVar>, size: Int) -> Unit) {
        check(CVPixelBufferLockBaseAddress(camera, lock) == kCVReturnSuccess) { "кадр камеры не открылся" }
        try {
            var ours = checkNotNull(buffer.contents()).reinterpret<ByteVar>()
            for (plane in 0uL..1uL) {
                val theirs = checkNotNull(CVPixelBufferGetBaseAddressOfPlane(camera, plane)) { "у кадра нет плоскости $plane" }.reinterpret<ByteVar>()
                val step = CVPixelBufferGetBytesPerRowOfPlane(camera, plane).toLong()
                val lines = if (plane == 0uL) height else height / 2
                for (y in 0 until lines) line((ours + y.toLong() * row)!!, (theirs + y * step)!!, width)
                ours = (ours + lines.toLong() * row)!!
            }
        } finally {
            CVPixelBufferUnlockBaseAddress(camera, lock)
        }
    }

    fun upload(blit: MTLBlitCommandEncoderProtocol, luma: MTLTextureProtocol, chroma: MTLTextureProtocol) {
        blit.copyFromBuffer(buffer, 0u, row.convert(), lumaSize.convert(), luma.whole, luma, 0u, 0u, corner)
        blit.copyFromBuffer(buffer, lumaSize.convert(), row.convert(), (lumaSize / 2).convert(), chroma.whole, chroma, 0u, 0u, corner)
    }

    fun download(blit: MTLBlitCommandEncoderProtocol, luma: MTLTextureProtocol, chroma: MTLTextureProtocol) {
        blit.copyFromTexture(luma, 0u, 0u, corner, luma.whole, buffer, 0u, row.convert(), lumaSize.convert())
        blit.copyFromTexture(chroma, 0u, 0u, corner, chroma.whole, buffer, lumaSize.convert(), row.convert(), (lumaSize / 2).convert())
    }

    private val corner get() = MTLOriginMake(0u, 0u, 0u)
    private val MTLTextureProtocol.whole get() = MTLSizeMake(width, height, 1u)
}
