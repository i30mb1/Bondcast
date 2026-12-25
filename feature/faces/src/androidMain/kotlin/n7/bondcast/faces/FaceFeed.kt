package n7.bondcast.faces

import android.graphics.Bitmap
import android.opengl.GLES30
import java.nio.ByteBuffer

/**
 * Кадр для модели — уменьшенная копия того, что рисует видеочип. Третий поток камере не нужен, кадр уже стоит прямо, и работает это при
 * любой камере, даже когда их две.
 *
 * Читать видеопамять сразу — остановить видеочип и ждать. Поэтому копия заказывается в одном кадре, а забирается в следующем. Заказываем
 * каждый кадр, даже когда модель занята: освободится она к следующему, и лицо найдётся на каждом, а не через один. Не успела — пропустим. Живёт в одном контексте GL, [offer] и [forget] зовёт его поток.
 */
internal class FaceFeed(private val model: FaceModel<Bitmap>) {

    private var size: ModelSize? = null
    private var width = 0
    private var height = 0
    private var texture = 0
    private var frame = 0
    private var buffer = 0
    private var source = 0

    /** Время заказанного кадра, 0 — ничего не заказано. */
    private var orderedNs = 0L

    fun offer(picture: Int, fullWidth: Int, fullHeight: Int, timeNs: Long) {
        if (orderedNs != 0L) take()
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
    }

    private fun take() {
        val time = orderedNs
        orderedNs = 0L
        model.offer(checkNotNull(size).scale, time, ::read)
    }

    /** Как бы ни кончилось, буфер возвращаем: иначе следующий снимок в него не ляжет, а чужое чтение уйдёт сюда. */
    private fun read(last: Bitmap?): Bitmap? {
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
        try {
            val pixels = GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, width * height * 4, GLES30.GL_MAP_READ_BIT) as? ByteBuffer
                ?: return null
            try {
                val picture = last?.takeIf { it.width == width && it.height == height }
                    ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                return picture.apply { copyPixelsFromBuffer(pixels) }
            } finally {
                GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
            }
        } finally {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        }
    }

    private fun resize(fullWidth: Int, fullHeight: Int) {
        val old = size
        if (old != null && old.isFor(fullWidth, fullHeight)) return
        val new = ModelSize(fullWidth, fullHeight)
        if (old == null || new.width != width || new.height != height) {
            forget()
            width = new.width
            height = new.height
            make()
        }
        size = new
    }

    private fun make() {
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

    /** Контекст исчезает или кадр сменил размер. */
    fun forget() {
        if (width == 0) return
        GLES30.glDeleteFramebuffers(2, intArrayOf(frame, source), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(buffer), 0)
        size = null
        width = 0
        height = 0
        orderedNs = 0L
    }
}
