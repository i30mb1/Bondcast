package n7.bondcast.faces

import android.opengl.GLES30

/** Дорисован ли прошлый кадр: по метке в очереди команд. */
internal class GlPace : GpuPace {

    private var fence = 0L

    override val isBehind: Boolean get() = fence != 0L && GLES30.glClientWaitSync(fence, 0, 0L) == GLES30.GL_TIMEOUT_EXPIRED

    override fun mark() {
        forget()
        fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
    }

    override fun forget() {
        if (fence != 0L) GLES30.glDeleteSync(fence)
        fence = 0L
    }
}
