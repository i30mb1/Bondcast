package n7.bondcast.faces

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import n7.bondcast.logging.Log
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Свой поток с контекстом, у которого видеопамять общая с потоком камеры. Здесь собираются программы: большая в первый раз занимает
 * до полутора десятых секунды, а поток камеры в это время должен отдавать кадры в эфир.
 */
internal class GlAside private constructor(private val display: EGLDisplay, private val context: EGLContext) {

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "face-shaders") }

    /** Работы идут по одной, по порядку. */
    fun run(work: () -> Unit) = worker.execute(work)

    /** Не ждёт: отданное доделается. */
    fun close() {
        try {
            worker.execute {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
            }
            worker.shutdown()
        } catch (_: RejectedExecutionException) {
            // уже закрыт
        }
    }

    private fun canWork(): Boolean =
        worker.submit<Boolean> { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, context) }.get()

    companion object {
        private const val TAG = "GlAside"

        /** Для контекста этого потока. @return null — телефон так не умеет, собирать на месте. */
        fun open(): GlAside? {
            val display = EGL14.eglGetCurrentDisplay()
            val main = EGL14.eglGetCurrentContext()
            // картинки у потока нет и не нужно
            if (EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)?.contains("EGL_KHR_surfaceless_context") != true) return null
            val config = configOf(display, main) ?: return null
            val version = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            val context = EGL14.eglCreateContext(display, config, main, version, 0)
            if (context == null || context == EGL14.EGL_NO_CONTEXT) return null.also { warn() }
            val aside = GlAside(display, context)
            if (aside.canWork()) return aside
            warn()
            aside.close()
            return null
        }

        /** Памятью делятся только контексты с одинаковым видом кадра. */
        private fun configOf(display: EGLDisplay, context: EGLContext): EGLConfig? {
            val id = IntArray(1)
            if (!EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, id, 0)) return null
            // без вида поверхности EGL искал бы только оконные
            val wanted = intArrayOf(
                EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_SURFACE_TYPE, 0,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE,
            )
            val found = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0)
            return found[0].takeIf { count[0] > 0 }
        }

        /** Заодно убирает ошибку EGL: её не должен найти хозяин потока. */
        private fun warn() = Log.w(TAG, "шейдеры соберутся в потоке камеры: ошибка EGL ${EGL14.eglGetError()}")
    }
}
