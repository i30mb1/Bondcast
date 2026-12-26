package n7.bondcast.faces.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import n7.bondcast.faces.FaceLook
import n7.bondcast.faces.FaceShader
import n7.bondcast.faces.FaceTarget
import n7.bondcast.faces.LookPart
import n7.bondcast.overlay.ShaderFrame
import java.io.File
import java.nio.ByteBuffer

/**
 * Шейдер по ролику, кадр за кадром, тем же [FaceShader], что в эфире. Кадры — files/frames/<ролик>, картинки — files/out/<ролик>-<вид>.
 * Первый кадр держим, пока эффект не пошёл: в ролике он начинается с начала, как бы долго ни искали лицо.
 */
internal class ShaderRender(private val context: Context) {

    private val root = checkNotNull(context.getExternalFilesDir(null))

    fun run(clip: String, look: FaceLook, target: FaceTarget, parts: Set<LookPart>, fps: Int) {
        val files = File(root, "frames/$clip").listFiles().orEmpty().sortedBy { it.name }
        val out = File(root, "out/$clip-${look.name.lowercase()}").apply { deleteRecursively(); mkdirs() }
        openContext()
        Log.i(TAG, "видеочип ${GLES30.glGetString(GLES30.GL_RENDERER)}, ${GLES30.glGetString(GLES30.GL_VERSION)}")
        val names = IntArray(2).also { GLES30.glGenTextures(2, it, 0) }
        val frame = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
        val shader = FaceShader(context)
        var isStarted = false
        val show = CoroutineScope(Dispatchers.Default).launch {
            runCatching { shader.play(look, target, parts) { isStarted = true } }.onFailure { Log.w(TAG, "не сыграл: ${it.message}") }
        }
        while (!shader.isActive) Thread.sleep(5)
        val times = ArrayList<Double>()
        val step = 1_000_000_000L / fps
        var time = 1_000_000_000L
        var pixels: ByteBuffer? = null
        var i = 0
        while (i < files.size && shader.isActive) {
            val picture = BitmapFactory.decodeFile(files[i].path)
            val width = WIDTH
            val height = WIDTH * picture.height / picture.width
            texture(names[0], flipped(picture, width, height))
            if (pixels == null) {
                texture(names[1], Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))
                pixels = ByteBuffer.allocateDirect(width * height * 4)
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, names[1], 0)
            GLES30.glFinish()
            val from = System.nanoTime()
            shader.draw(ShaderFrame(names[0], frame, width, height, time))
            val onCpu = System.nanoTime()
            GLES30.glFinish()
            val whole = (System.nanoTime() - from) / 1e6
            if (isStarted) {
                times += whole
                if (times.size % 10 == 1) Log.i(TAG, "кадр $i: процессор %.1f, с видеочипом %.1f мс".format((onCpu - from) / 1e6, whole))
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
                pixels.rewind()
                GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
                save(pixels, width, height, File(out, "%04d.jpg".format(i)))
                i++
            } else {
                Log.i(TAG, "подготовка %.1f мс, процессор %.1f".format(whole, (onCpu - from) / 1e6))
            }
            // модель считает в своём потоке: в ролике она должна успевать, как успевала бы за настоящее время кадра
            Thread.sleep(MODEL_MS)
            time += step
        }
        show.cancel()
        shader.release()
        if (times.isNotEmpty()) {
            val sorted = times.sorted()
            Log.i(TAG, "шейдер %s %s медиана %.1f p95 %.1f макс %.1f мс".format(clip, look, sorted[sorted.size / 2], sorted[sorted.size * 95 / 100], sorted.last()))
        }
        Log.i(TAG, "DONE")
    }

    private fun save(pixels: ByteBuffer, width: Int, height: Int, file: File) {
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        picture.copyPixelsFromBuffer(pixels)
        file.outputStream().use { flipped(picture, width, height).compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    private fun texture(name: Int, picture: Bitmap) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, name)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, picture, 0)
    }

    private fun openContext() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 1)
        val configs = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
        )
        EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0)
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "EGL не включился" }
    }

    private companion object {
        const val TAG = Bench.TAG
        const val WIDTH = 1920
        const val MODEL_MS = 25L
    }
}

/** У GL первая строка — нижняя. */
internal fun flipped(picture: Bitmap, width: Int, height: Int): Bitmap {
    val matrix = android.graphics.Matrix().apply { postScale(width / picture.width.toFloat(), -height / picture.height.toFloat()) }
    return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, matrix, true)
}
