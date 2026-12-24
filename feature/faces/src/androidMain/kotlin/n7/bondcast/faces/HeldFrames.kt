package n7.bondcast.faces

import android.opengl.GLES30

/** Последние кадры камеры в видеопамяти: [FrameDelay] говорит, какой из них показать. Живёт в одном контексте GL. */
internal class HeldFrames {

    private val textures = IntArray(SLOTS)
    private val frames = IntArray(SLOTS)
    private val times = LongArray(SLOTS)
    private var width = 0
    private var height = 0
    private var source = 0
    private var made = 0
    private var count = 0

    /** По две картинки за вызов: все сразу камера заметит. @return всё готово. */
    fun prepare(newWidth: Int, newHeight: Int): Boolean {
        if (newWidth != width || newHeight != height) {
            release()
            width = newWidth
            height = newHeight
            source = newName(GLES30::glGenFramebuffers)
        }
        repeat(2) { if (made < SLOTS) make(made++) }
        return made == SLOTS
    }

    private fun make(i: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        textures[i] = newTexture(width, height, GLES30.GL_RGBA8, 1, GLES30.GL_CLAMP_TO_EDGE)
        frames[i] = newName(GLES30::glGenFramebuffers)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frames[i])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, textures[i], 0)
    }

    fun put(picture: Int, timeNs: Long) {
        val slot = count++ % SLOTS
        times[slot] = timeNs
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source)
        GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, picture, 0)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, frames[slot])
        GLES30.glInvalidateFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 1, COLOR, 0)
        GLES30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
    }

    /** @param back сколько кадров назад; 0 — только что положенный. */
    fun texture(back: Int): Int = textures[slot(back)]

    fun time(back: Int): Long = times[slot(back)]

    /** Старые кадры прошлого показа. */
    fun clear() {
        count = 0
    }

    private fun slot(back: Int): Int = (count - 1 - back.coerceAtMost(count - 1)) % SLOTS

    fun release() {
        GLES30.glDeleteTextures(SLOTS, textures, 0)
        GLES30.glDeleteFramebuffers(SLOTS, frames, 0)
        GLES30.glDeleteFramebuffers(1, intArrayOf(source), 0)
        textures.fill(0)
        frames.fill(0)
        source = 0
        width = 0
        height = 0
        made = 0
        count = 0
    }

    private companion object {
        /** Самый старый из показываемых и тот, что кладём сейчас. */
        const val SLOTS = FrameDelay.MOST + 1
        val COLOR = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    }
}
