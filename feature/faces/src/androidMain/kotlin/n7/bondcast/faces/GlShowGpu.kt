package n7.bondcast.faces

import android.graphics.Bitmap
import android.opengl.GLES30

/** Всё для показа в одном контексте GL. */
internal class GlShowGpu(
    private val arts: (look: FaceLook, isLight: Boolean) -> FaceArt,
    model: FaceModel<Bitmap>,
) : ShowGpu {

    private val feed = FaceFeed(model)
    private val copy = FrameCopy()
    override val slots = GlFrameSlots()
    override val pace = GlPace()

    override fun shoot(frame: ArtFrame) = feed.offer((frame.picture as GlTexture).id, frame.width, frame.height, frame.timeNs)

    override fun art(look: FaceLook, isLight: Boolean): FaceArt = arts(look, isLight)

    override fun begin() = dropGlErrors()

    override fun end() = checkGl()

    override fun copy(frame: ArtFrame) = copy.draw((frame.picture as GlTexture).id, frame.output as GlOutput)

    override fun release() {
        copy.release()
        feed.forget()
    }
}

/** Кадр как есть: пока лица нет, эфир идёт дальше. */
private class FrameCopy {
    private var source = 0

    fun draw(picture: Int, to: GlOutput) {
        if (source == 0) source = newName(GLES30::glGenFramebuffers)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source)
        GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, picture, 0)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, to.frame)
        // закроем целиком: плиточному видеочипу незачем читать старое
        GLES30.glInvalidateFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 1, if (to.frame == 0) SCREEN else TEXTURE, 0)
        GLES30.glBlitFramebuffer(
            0, 0, to.width, to.height, 0, 0, to.width, to.height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST,
        )
    }

    fun release() {
        if (source != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(source), 0)
        source = 0
    }

    private companion object {
        val SCREEN = intArrayOf(GLES30.GL_COLOR)
        val TEXTURE = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    }
}
