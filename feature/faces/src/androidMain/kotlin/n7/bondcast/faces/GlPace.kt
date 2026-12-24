package n7.bondcast.faces

import android.opengl.GLES30

/** Дорисован ли прошлый кадр с эффектом к приходу следующего. */
internal class GlPace {

    private var fence = 0L

    /** Сколько прошлый кадр занял у процессора; 0 — эффекта в нём не было. */
    var tookNs = 0L
        private set

    val isBehind: Boolean get() = fence != 0L && GLES30.glClientWaitSync(fence, 0, 0L) == GLES30.GL_TIMEOUT_EXPIRED

    /** Кадр отдан видеочипу. @param fromNs когда начали. */
    fun mark(fromNs: Long) {
        forget()
        fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        tookNs = System.nanoTime() - fromNs
    }

    fun forget() {
        if (fence != 0L) GLES30.glDeleteSync(fence)
        fence = 0L
        tookNs = 0L
    }
}
