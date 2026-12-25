package n7.bondcast.faces

import android.opengl.GLES30

/** Придержанные кадры в текстурах. */
internal class GlFrameSlots : FrameSlots {

    private val textures = arrayOfNulls<GlTexture>(HeldFrames.SLOTS)
    private val frames = IntArray(HeldFrames.SLOTS)
    private var width = 0
    private var height = 0
    private var source = 0

    override fun make(slot: Int, width: Int, height: Int) {
        this.width = width
        this.height = height
        if (source == 0) source = newName(GLES30::glGenFramebuffers)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val texture = GlTexture(newTexture(width, height, GLES30.GL_RGBA8, 1, GLES30.GL_CLAMP_TO_EDGE))
        textures[slot] = texture
        frames[slot] = newName(GLES30::glGenFramebuffers)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frames[slot])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture.id, 0)
    }

    override fun put(slot: Int, picture: ArtTexture) {
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, (picture as GlTexture).id, 0,
        )
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, frames[slot])
        GLES30.glInvalidateFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 1, COLOR, 0)
        GLES30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
    }

    override fun picture(slot: Int): ArtTexture = checkNotNull(textures[slot])

    override fun release() {
        textures.forEach { it?.release() }
        GLES30.glDeleteFramebuffers(frames.size, frames, 0)
        GLES30.glDeleteFramebuffers(1, intArrayOf(source), 0)
        textures.fill(null)
        frames.fill(0)
        source = 0
    }

    private companion object {
        val COLOR = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    }
}
