package n7.bondcast.camerax

import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import n7.bondcast.overlay.FrameShader
import n7.bondcast.overlay.ShaderFrame

/**
 * То же, что `OverlayEffect` из CameraX, и ещё место для шейдера ([FrameShader]): штатный эффект отдаёт только холст поверх кадра,
 * а жидкости нужно преломлять сам кадр.
 *
 * PREVIEW|VIDEO_CAPTURE, а не только PREVIEW: CameraX включает StreamSharing (а с ним и composition-режим двух камер) лишь когда у эффекта
 * больше одного таргета — см. CameraUseCaseAdapter.isSharingEffect → TargetUtils.getNumberOfTargets > 1.
 *
 * Без шейдера — один проход: камера и слой оверлеев сразу в выход. С шейдером кадр сначала ложится в текстуру.
 *
 * @param turn на сколько градусов по часовой кадр ещё повернут после эффекта. `rotationDegrees` из самой CameraX не годится: это поворот
 *   под экран телефона, каким он был при сборке камеры. Собрали при вертикальном экране — там 90, а в горизонтальный эфир кадр уходит как есть
 * @param overlay рисует слой оверлеев. Холст просит только тогда, когда слой пора менять: каждая заливка — это весь кадр в видеопамять
 */
public class ShaderEffect private constructor(
    private val stage: ShaderStage,
    onError: (Throwable) -> Unit,
) : CameraEffect(PREVIEW or VIDEO_CAPTURE, stage.executor, stage, onError) {

    public constructor(
        thread: Handler,
        shader: () -> FrameShader?,
        turn: () -> Int,
        onError: (Throwable) -> Unit,
        overlay: (OverlayLayerFrame) -> Unit,
    ) : this(ShaderStage(thread, shader, turn, overlay), onError)

    public fun close(): Unit = stage.close()
}

/** Слой оверлеев на один кадр: координаты буфера камеры, как у `Frame` из CameraX. */
public class OverlayLayerFrame internal constructor(
    public val size: Size,
    public val rotationDegrees: Int,
    public val isMirroring: Boolean,
    public val timeNs: Long,
    public val sensorToBuffer: android.graphics.Matrix,
    private val lock: () -> Canvas,
) {
    internal var locked: Canvas? = null
        private set

    /** Слой придётся залить заново: без нужды не просить. */
    public val canvas: Canvas get() = locked ?: lock().also { locked = it }
}

internal class ShaderStage(
    private val handler: Handler,
    private val shader: () -> FrameShader?,
    private val leftTurn: () -> Int,
    private val overlay: (OverlayLayerFrame) -> Unit,
) : SurfaceProcessor, SurfaceTexture.OnFrameAvailableListener {

    private class Output(val surfaceOutput: SurfaceOutput, val surface: Surface)

    val executor: Executor = Executor { task -> if (isHere()) task.run() else handler.post(task) }

    private val waiter = HandlerThread("overlay-upload").apply { start() }
    private val waiterHandler = Handler(waiter.looper)

    private var screen: GlScreen? = null
    private var isClosed = false
    private var cameraTexture = 0
    private var overlayTexture = 0
    private lateinit var layerTexture: SurfaceTexture
    private lateinit var layerSurface: Surface
    private var inputSize: Size? = null
    private var info: SurfaceRequest.TransformationInfo? = null
    private var output: Output? = null

    /** Держим сами: брошенную текстуру закроет сборщик мусора, и камера встанет. */
    private val inputs = HashMap<SurfaceTexture, Surface>()

    private lateinit var both: Program
    private lateinit var cameraOnly: Program
    private lateinit var layerOnly: Program
    private lateinit var turn: Program
    private var picture: Target? = null
    private var turned: Target? = null
    private var lastShader: FrameShader? = null

    private val fromCamera = FloatArray(16)
    private val toOutput = FloatArray(16)
    private val upright = FloatArray(16)

    init {
        executor.execute {
            screen = GlScreen()
            cameraTexture = externalTexture()
            overlayTexture = externalTexture()
            layerTexture = SurfaceTexture(overlayTexture)
            layerSurface = Surface(layerTexture)
            both = Program(PICK_BOTH)
            cameraOnly = Program(PICK_CAMERA)
            layerOnly = Program(PICK_LAYER)
            turn = Program(PICK_PICTURE)
        }
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (isClosed) {
            request.willNotProvideSurface()
            return
        }
        val size = request.resolution
        val texture = SurfaceTexture(cameraTexture)
        texture.setDefaultBufferSize(size.width, size.height)
        val surface = Surface(texture)
        inputs[texture] = surface
        request.provideSurface(surface, executor) {
            texture.setOnFrameAvailableListener(null)
            texture.release()
            surface.release()
            inputs.remove(texture)
        }
        texture.setOnFrameAvailableListener(this, handler)
        info = null
        request.setTransformationInfoListener(executor) {
            info = it
            Log.i(TAG, "вход $size поворот ${it.rotationDegrees} зеркало ${it.isMirroring} вырез ${it.cropRect}")
        }
        if (size != inputSize) {
            inputSize = size
            layerTexture.setDefaultBufferSize(size.width, size.height)
            upload(layerSurface.lockCanvas(null).apply { drawColor(0, android.graphics.PorterDuff.Mode.CLEAR) })
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        if (isClosed) {
            surfaceOutput.close()
            return
        }
        Log.i(TAG, "выход ${surfaceOutput.size} для ${surfaceOutput.targets}")
        val surface = surfaceOutput.getSurface(executor) {
            surfaceOutput.close()
            if (output?.surfaceOutput === surfaceOutput) forgetOutput()
        }
        forgetOutput()
        output = Output(surfaceOutput, surface)
    }

    private fun forgetOutput() {
        output?.let { screen?.forget(it.surface) }
        output = null
    }

    override fun onFrameAvailable(texture: SurfaceTexture) {
        val screen = screen ?: return
        val output = output ?: return
        // кадр мог встать в очередь до того, как CameraX забрала поверхность: текстура уже отпущена, и обращение к ней уронило бы приложение
        if (isClosed || texture !in inputs) return
        texture.updateTexImage()
        texture.getTransformMatrix(fromCamera)
        output.surfaceOutput.updateTransformMatrix(toOutput, fromCamera)
        val time = texture.timestamp
        drawLayer(time)
        // не ошибка: поверхность кодера исчезает раньше, чем CameraX о ней сообщит
        if (!screen.open(output.surface)) return
        val size = output.surfaceOutput.size
        val shader = shader()
        if (shader !== lastShader) {
            releaseShader()
            lastShader = shader
        }
        if (shader == null || !shader.isActive) {
            both.draw(0, size.width, size.height, toOutput, cameraTexture, overlayTexture)
        } else {
            drawShaded(shader, size, time)
        }
        screen.show(output.surface, time)
    }

    private fun drawShaded(shader: FrameShader, size: Size, time: Long) {
        // иначе «вниз» для эффекта — вбок экрана
        val turn = leftTurn()
        val work = workSize(size, turn)
        if (work.width != picture?.width || work.height != picture?.height) Log.i(TAG, "эффекту кадр $work из $size, поворот $turn")
        val picture = picture.fitting(work).also { picture = it }
        Matrix.multiplyMM(upright, 0, toOutput, 0, turnMatrix(turn), 0)
        cameraOnly.draw(picture.frame, work.width, work.height, upright, cameraTexture, overlayTexture)
        if (turn != 0 || work != size) {
            val turned = turned.fitting(work).also { turned = it }
            shader.draw(ShaderFrame(picture.texture, turned.frame, work.width, work.height, time))
            this.turn.draw(0, size.width, size.height, turnMatrix(-turn), turned.texture, overlayTexture, isPicture = true)
        } else {
            shader.draw(ShaderFrame(picture.texture, 0, size.width, size.height, time))
        }
        // оверлеи — поверх эффекта: чат и бейджи должны читаться
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        layerOnly.draw(0, size.width, size.height, toOutput, cameraTexture, overlayTexture, keepsBlend = true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawLayer(time: Long) {
        val info = info ?: return
        val size = inputSize ?: return
        val frame = OverlayLayerFrame(size, leftTurn(), info.isMirroring, time, info.sensorToBufferTransform) { layerSurface.lockCanvas(null) }
        overlay(frame)
        frame.locked?.let(::upload)
    }

    /** Отдать холст и дождаться его в видеопамяти, иначе оверлей отстал бы от кадра. Обычно это пара миллисекунд. */
    private fun upload(canvas: Canvas) {
        val ready = Semaphore(0)
        layerTexture.setOnFrameAvailableListener({ ready.release() }, waiterHandler)
        layerSurface.unlockCanvasAndPost(canvas)
        if (!ready.tryAcquire(UPLOAD_TIMEOUT_MS, TimeUnit.MILLISECONDS)) Log.w(TAG, "слой оверлеев не успел")
        layerTexture.updateTexImage()
    }

    fun close() = executor.execute {
        if (isClosed) return@execute
        isClosed = true
        output?.surfaceOutput?.close()
        forgetOutput()
        releaseShader()
        waiter.quitSafely()
        layerSurface.release()
        layerTexture.release()
        screen?.close()
        screen = null
    }

    /** Чужая ошибка не должна оставить нас с незакрытым контекстом. */
    private fun releaseShader() {
        runCatching { lastShader?.release() }.onFailure { Log.w(TAG, "шейдер не закрылся", it) }
        lastShader = null
    }

    private fun isHere() = Thread.currentThread() === handler.looper.thread

    private companion object {
        const val TAG = "ShaderEffect"
        const val UPLOAD_TIMEOUT_MS = 30L
        fun Target?.fitting(size: Size): Target {
            if (this != null && width == size.width && height == size.height) return this
            this?.release()
            return Target(size.width, size.height)
        }
    }
}

/** Кадр камеры бывает на шесть мегапикселей, а в эфир идёт 1080p: считать эффект мельче незачем. Повёрнутый набок — стороны меняются. */
internal fun workSize(size: Size, turn: Int): Size {
    val scale = minOf(1f, WORK_LONG_SIDE / maxOf(size.width, size.height))
    val width = (size.width * scale).roundToInt()
    val height = (size.height * scale).roundToInt()
    return if (turn % 180 == 0) Size(width, height) else Size(height, width)
}

/**
 * На сколько градусов по часовой CameraX довернёт кадр уже после эффекта. Одну камеру — на весь поворот сенсора. Две она сшивает до
 * эффекта и сразу повёрнутыми (StreamSharing.transformDualSurfacesAndOutputToChildUseCases), доворачивать там нечего.
 *
 * @param sensorDegrees поворот сенсора под горизонтальный эфир; null — камера о себе не рассказала.
 */
internal fun turnAfterEffect(sensorDegrees: Int?, isComposed: Boolean): Int = if (isComposed) 0 else sensorDegrees ?: 0

/** Точка стоящего кадра → та же точка кадра, который ещё надо повернуть на [degrees] по часовой. Начало координат снизу слева. */
internal fun turnMatrix(degrees: Int): FloatArray {
    val angle = degrees * PI / 180
    val cos = cos(angle).roundToInt().toFloat()
    val sin = sin(angle).roundToInt().toFloat()
    return floatArrayOf(
        cos, sin, 0f, 0f,
        -sin, cos, 0f, 0f,
        0f, 0f, 1f, 0f,
        .5f - .5f * cos + .5f * sin, .5f - .5f * sin - .5f * cos, 0f, 1f,
    )
}

private const val WORK_LONG_SIDE = 1920f

/** Текстура, в которую можно рисовать. */
private class Target(val width: Int, val height: Int) {
    val texture = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    val frame = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]

    init {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
        smooth(GLES30.GL_TEXTURE_2D)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(frame), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }
}

/** Проход на весь кадр. Состояние GL ставит себе сам: до него мог рисовать чужой шейдер. */
private class Program(pick: String) {
    private val id = GLES30.glCreateProgram()
    private val matrix: Int

    init {
        for ((type, text) in listOf(GLES30.GL_VERTEX_SHADER to VERTEX, GLES30.GL_FRAGMENT_SHADER to FRAGMENT.replace("PICK", pick))) {
            val part = GLES30.glCreateShader(type)
            GLES30.glShaderSource(part, text)
            GLES30.glCompileShader(part)
            GLES30.glAttachShader(id, part)
            GLES30.glDeleteShader(part)
        }
        GLES30.glLinkProgram(id)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, linked, 0)
        check(linked[0] != 0) { "шейдер не собрался: ${GLES30.glGetProgramInfoLog(id)}" }
        matrix = GLES30.glGetUniformLocation(id, "matrix")
        GLES30.glUseProgram(id)
        for ((unit, name) in listOf("camera", "layer", "picture").withIndex()) {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(id, name), unit)
        }
    }

    fun draw(
        target: Int,
        width: Int,
        height: Int,
        transform: FloatArray,
        source: Int,
        layer: Int,
        isPicture: Boolean = false,
        keepsBlend: Boolean = false,
    ) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
        GLES30.glViewport(0, 0, width, height)
        // без смешивания проход закроет всё: плиточному видеочипу незачем сначала читать прошлый кадр из памяти
        if (!keepsBlend) GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, if (target == 0) SCREEN else TEXTURE, 0)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        if (!keepsBlend) GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glUseProgram(id)
        GLES30.glBindVertexArray(0)
        GLES30.glUniformMatrix4fv(matrix, 1, false, transform, 0)
        if (isPicture) bind(2, GLES30.GL_TEXTURE_2D, source) else bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, source)
        bind(1, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, layer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        // SurfaceTexture обновляет картинку в первом блоке
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun bind(unit: Int, type: Int, texture: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(type, texture)
        GLES30.glBindSampler(unit, 0)
    }

    private companion object {
        val SCREEN = intArrayOf(GLES30.GL_COLOR)
        val TEXTURE = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)

        /** Один треугольник больше кадра: без шва по диагонали и без буфера вершин. */
        const val VERTEX = """#version 300 es
uniform mat4 matrix;
out vec2 at;
void main() {
    vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    at = (matrix * vec4(corner, 0.0, 1.0)).xy;
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}
"""
        const val FRAGMENT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES camera;
uniform samplerExternalOES layer;
uniform sampler2D picture;
in vec2 at;
out vec4 color;
void main() { PICK }
"""
    }
}

private const val PICK_BOTH = "vec4 over = texture(layer, at); color = texture(camera, at) * (1.0 - over.a) + over;"
private const val PICK_CAMERA = "color = vec4(texture(camera, at).rgb, 1.0);"
private const val PICK_LAYER = "color = texture(layer, at);"
private const val PICK_PICTURE = "color = texture(picture, at);"

private fun externalTexture(): Int = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0].also {
    GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, it)
    smooth(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
}

private fun smooth(type: Int) {
    GLES30.glTexParameteri(type, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(type, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(type, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(type, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
}

/** Контекст OpenGL ES 3.0 и поверхности, в которые он рисует. */
private class GlScreen {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val idle: EGLSurface
    private val surfaces = HashMap<Surface, EGLSurface>()

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL не поднялся" }
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGLExt.EGL_RECORDABLE_ANDROID, EGL14.EGL_TRUE,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) { "нет подходящего EGL" }
        config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "нет OpenGL ES 3.0" }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "EGL не включился" }
    }

    fun open(surface: Surface): Boolean {
        val target = surfaces[surface] ?: runCatching { EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0) }
            .getOrNull()?.takeIf { it != EGL14.EGL_NO_SURFACE }?.also { surfaces[surface] = it } ?: return false
        return EGL14.eglMakeCurrent(display, target, target, context)
    }

    fun show(surface: Surface, timeNs: Long) {
        val target = surfaces[surface] ?: return
        EGLExt.eglPresentationTimeANDROID(display, target, timeNs)
        // не вышло — в следующий кадр поверхность заведём заново
        if (!EGL14.eglSwapBuffers(display, target)) forget(surface)
    }

    fun forget(surface: Surface) {
        val target = surfaces.remove(surface) ?: return
        EGL14.eglMakeCurrent(display, idle, idle, context)
        EGL14.eglDestroySurface(display, target)
    }

    fun close() {
        surfaces.keys.toList().forEach(::forget)
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        // eglTerminate не зовём: дисплей в процессе один, им пользуются экран и StreamPack
        EGL14.eglReleaseThread()
    }
}
