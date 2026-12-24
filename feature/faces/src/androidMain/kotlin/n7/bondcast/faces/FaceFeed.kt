package n7.bondcast.faces

import android.graphics.Bitmap
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Кадр для модели — уменьшенная копия того, что рисует видеочип. Третий поток камере не нужен, кадр уже стоит прямо, и работает это при
 * любой камере, даже когда их две.
 *
 * Читать видеопамять сразу — остановить видеочип и ждать. Поэтому копия заказывается в одном кадре, а забирается в следующем; модель
 * занята — кадр пропускается. [offer] и [release] зовёт поток GL.
 */
internal class FaceFeed(
    private val finder: () -> FaceFinder,
    private val onFaces: (faces: List<Face>, timeNs: Long, tookMs: Float) -> Unit,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
) {
    private var width = 0
    private var height = 0
    private var texture = 0
    private var frame = 0
    private var buffer = 0
    private var source = 0

    /** Время заказанного кадра, 0 — ничего не заказано. */
    private var orderedNs = 0L
    private var frameWidth = 0
    private var bitmap: Bitmap? = null
    private val isBusy = AtomicBoolean(false)

    /** Живёт в потоке модели: создать её — десятки миллисекунд, а звать можно только с одного потока. */
    private var opened: FaceFinder? = null

    fun offer(picture: Int, fullWidth: Int, fullHeight: Int, timeNs: Long) {
        if (orderedNs != 0L) take()
        if (isBusy.get()) return
        resize(fullWidth, fullHeight)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source)
        GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, picture, 0)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, frame)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        // заодно переворот: у GL первая строка — нижняя, у картинки — верхняя
        GLES30.glBlitFramebuffer(0, 0, fullWidth, fullHeight, 0, height, width, 0, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_LINEAR)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, frame)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        orderedNs = timeNs
        frameWidth = fullWidth
    }

    private fun take() {
        val time = orderedNs
        orderedNs = 0L
        if (!isBusy.compareAndSet(false, true)) return
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
        val pixels = GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, width * height * 4, GLES30.GL_MAP_READ_BIT) as? ByteBuffer
        val picture = bitmap?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        if (pixels != null) {
            picture.copyPixelsFromBuffer(pixels)
            GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
        }
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        if (pixels == null) {
            isBusy.set(false)
            return
        }
        val scale = frameWidth.toFloat() / width
        worker.execute {
            try {
                val from = System.nanoTime()
                val faces = (opened ?: finder().also { opened = it }).find(picture, time).map { it.scaled(scale) }
                onFaces(faces, time, (System.nanoTime() - from) / 1e6f)
            } finally {
                isBusy.set(false)
            }
        }
    }

    private fun resize(fullWidth: Int, fullHeight: Int) {
        val scale = minOf(1f, LONG_SIDE / maxOf(fullWidth, fullHeight).toFloat())
        val newWidth = (fullWidth * scale).toInt()
        val newHeight = (fullHeight * scale).toInt()
        if (newWidth == width && newHeight == height) return
        forget()
        width = newWidth
        height = newHeight
        val names = IntArray(2)
        GLES30.glGenFramebuffers(2, names, 0)
        frame = names[0]
        source = names[1]
        GLES30.glGenTextures(1, names, 0)
        texture = names[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        GLES30.glGenBuffers(1, names, 0)
        buffer = names[0]
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, width * height * 4, null, GLES30.GL_STREAM_READ)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
    }

    private fun forget() {
        if (width == 0) return
        GLES30.glDeleteFramebuffers(2, intArrayOf(frame, source), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(buffer), 0)
        width = 0
        height = 0
        orderedNs = 0L
    }

    fun release() {
        forget()
        worker.execute {
            opened?.close()
            opened = null
        }
        worker.shutdown()
    }

    private companion object {
        /** Хватает лицу в сотню точек, а копировать вдвое меньше, чем 720p. */
        const val LONG_SIDE = 960f
    }
}
