package n7.bondcast.stream

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.util.Log
import android.util.Size
import android.view.Surface
import io.github.thibaultbee.streampack.core.elements.processing.video.ISurfaceProcessorInternal
import io.github.thibaultbee.streampack.core.elements.processing.video.OpenGlRenderer
import io.github.thibaultbee.streampack.core.elements.processing.video.outputs.ISurfaceOutput
import io.github.thibaultbee.streampack.core.elements.processing.video.outputs.SurfaceOutput
import io.github.thibaultbee.streampack.core.elements.processing.video.utils.GLUtils
import io.github.thibaultbee.streampack.core.elements.utils.av.video.DynamicRangeProfile
import io.github.thibaultbee.streampack.core.elements.utils.time.TimeUtils
import io.github.thibaultbee.streampack.core.elements.utils.time.Timebase
import io.github.thibaultbee.streampack.core.elements.utils.time.VideoTimebaseConverter
import io.github.thibaultbee.streampack.core.pipelines.IVideoDispatcherProvider
import io.github.thibaultbee.streampack.core.pipelines.utils.HandlerThreadExecutor
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean

/** Картинка на входе кодера: живая или замершая, см. [n7.srtla.abr.Sparing.stillPicture]. */
internal class StillPictureSwitch : ISurfaceProcessorInternal.Factory {
    @Volatile
    var still = false

    /** Свои кодеры другого размера, см. [LiveResize]. */
    val targets = PictureTargets()

    override fun create(dynamicRangeProfile: DynamicRangeProfile, dispatcherProvider: IVideoDispatcherProvider): ISurfaceProcessorInternal =
        StillPictureProcessor(dynamicRangeProfile, dispatcherProvider.createVideoHandlerExecutor("gl"), targets) { still }
}

/**
 * Копия штатного обработчика кадров из StreamPack 3.2.0 (без снимков экрана) с двумя отличиями: картинку можно остановить, и
 * вместо кодера StreamPack её можно рисовать в свой кодер другого размера ([PictureTargets]) — так кадр меняется на ходу.
 *
 * Выбрасывать кадры после кодера нельзя: следующие ссылаются на них, и зритель видит кашу до опорного кадра. Не слать видео
 * совсем — тоже: OBS без него молчит. Поэтому кодер получает один и тот же кадр восемь раз в секунду. Сжимать в нём нечего,
 * и вся картинка занимает полтора десятка кбит/с, а вернуть живую можно с любого кадра.
 */
private class StillPictureProcessor(
    private val dynamicRange: DynamicRangeProfile,
    private val glThread: HandlerThreadExecutor,
    private val targets: PictureTargets,
    private val still: () -> Boolean,
) : ISurfaceProcessorInternal, SurfaceTexture.OnFrameAvailableListener {
    private class Input(val surface: Surface, val texture: SurfaceTexture, var clock: VideoTimebaseConverter)

    override var isMuted: Boolean = false

    private val renderer = OpenGlRenderer()
    private val handler = glThread.handler
    private val releaseRequested = AtomicBoolean(false)
    private var released = false
    private val textureMatrix = FloatArray(16)
    private val outputMatrix = FloatArray(16)
    private val outputs = ArrayList<SurfaceOutput>()
    private val inputs = ArrayList<Input>()
    private val held = HashMap<Surface, StillFrame>()

    /** Поверхности своих кодеров, уже подключённые к рисовальщику. */
    private val drawn = LinkedHashSet<Surface>()

    init {
        try {
            call { renderer.init(dynamicRange) }
        } catch (e: Exception) {
            glThread.quit()
            throw e
        }
        targets.wake = { post { syncTargets() } }
    }

    override fun createInputSurface(surfaceSize: Size, timebase: Timebase): Surface {
        check(!releaseRequested.get()) { "surface processor is released" }
        return call {
            val texture = SurfaceTexture(renderer.textureName)
            texture.setDefaultBufferSize(surfaceSize.width, surfaceSize.height)
            texture.setOnFrameAvailableListener(this, handler)
            if (dynamicRange.isHdr) renderer.setInputFormat(GLUtils.InputFormat.YUV)
            Input(Surface(texture), texture, clock(timebase)).also(inputs::add).surface
        }
    }

    override fun removeInputSurface(surface: Surface) = post {
        val input = inputs.find { it.surface == surface } ?: return@post
        input.texture.setOnFrameAvailableListener(null, handler)
        input.texture.release()
        surface.release()
        inputs.remove(input)
        releaseWhenIdle()
    }

    override fun setTimebase(surface: Surface, timebase: Timebase) = post {
        inputs.find { it.surface == surface }?.clock = clock(timebase)
    }

    override fun addOutputSurface(surfaceOutput: ISurfaceOutput) {
        check(!releaseRequested.get()) { "surface processor is released" }
        post {
            if (surfaceOutput !is SurfaceOutput || outputs.any { it.targetSurface == surfaceOutput.targetSurface }) return@post
            renderer.registerOutputSurface(surfaceOutput.targetSurface)
            outputs.add(surfaceOutput)
            targets.onMain(surfaceOutput.targetResolution)
        }
    }

    override fun removeOutputSurface(surfaceOutput: ISurfaceOutput) = removeOutputSurface(surfaceOutput.targetSurface)

    override fun removeOutputSurface(surface: Surface) = post { remove(outputs.filter { it.targetSurface == surface }) }

    override fun removeAllOutputSurfaces() = post { remove(outputs.toList()) }

    private fun remove(gone: List<SurfaceOutput>) {
        for (output in gone) {
            held.remove(output.targetSurface)?.release()
            renderer.unregisterOutputSurface(output.targetSurface)
            outputs.remove(output)
        }
    }

    override fun release() {
        if (releaseRequested.getAndSet(true)) return
        handler.post {
            released = true
            releaseWhenIdle()
        }
    }

    private fun releaseWhenIdle() {
        if (!released || inputs.isNotEmpty()) return
        targets.wake = null
        targets.extra.clear()
        syncTargets()
        remove(outputs.toList())
        renderer.release()
        glThread.quit()
    }

    // в потоке GL
    override fun onFrameAvailable(texture: SurfaceTexture) {
        if (releaseRequested.get()) return
        // забирать кадр надо и когда картинка стоит: иначе камере некуда будет писать
        texture.updateTexImage()
        texture.getTransformMatrix(textureMatrix)
        val input = inputs.find { it.texture === texture } ?: return
        val nanos = input.clock.convertToUptimeNs(texture.timestamp)
        syncTargets()
        // свой кодер — вместо штатного, один раз и тем же преобразованием: оно в долях кадра
        val side = targets.drawTo?.takeIf { it in drawn }
        var sideDone = false
        for (output in outputs) {
            runCatching {
                if (!output.isStreaming()) {
                    held.remove(output.targetSurface)?.release()
                    return@runCatching
                }
                output.updateTransformMatrix(outputMatrix, textureMatrix)
                when {
                    side == null -> render(output.targetSurface, output.targetResolution, nanos)
                    !sideDone -> render(side, output.targetResolution, nanos)
                }
                sideDone = true
            }.onFailure { Log.e(TAG, "кадр не нарисован", it) }
        }
    }

    /** В потоке GL: подключить новые поверхности своих кодеров и отпустить снятые, см. [PictureTargets.remove]. */
    private fun syncTargets() {
        for (surface in targets.extra) {
            if (drawn.add(surface)) renderer.registerOutputSurface(surface)
        }
        for (surface in drawn.filter { it !in targets.extra }) {
            held.remove(surface)?.release()
            runCatching { renderer.unregisterOutputSurface(surface) }
            drawn.remove(surface)
        }
        for (entry in targets.leaving) {
            if (entry.first in drawn) continue
            targets.leaving.remove(entry)
            runCatching(entry.second).onFailure { Log.e(TAG, "кодер после снятия", it) }
        }
    }

    /** [size] — кадр штатного кодера: замершая картинка снимается с него, а в меньший кодер рисуется уменьшенной. */
    private fun render(target: Surface, size: Size, nanos: Long) {
        if (still()) {
            val frame = held[target] ?: StillFrame(renderer, size, nanos, outputMatrix).also { held[target] = it }
            frame.render(nanos, target, isMuted)
        } else {
            held.remove(target)?.release()
            renderer.render(nanos, outputMatrix, target, isMuted)
        }
    }

    private fun clock(timebase: Timebase) = VideoTimebaseConverter(timebase, TimeUtils.systemTimeProvider)

    private fun post(block: () -> Unit) {
        handler.post {
            if (renderer.alive()) runCatching(block).onFailure { Log.e(TAG, "поток GL", it) }
        }
    }

    private fun OpenGlRenderer.alive() = runCatching { textureName }.isSuccess

    private fun <T> call(block: () -> T): T = FutureTask(block).also { handler.post(it) }.get()

    private companion object {
        const val TAG = "StillPicture"
    }
}

/**
 * Кадр, на котором картинка замерла. Рисуется тем же [renderer] в свою текстуру, а оттуда — в кодер: так не нужны ни второй
 * контекст GL, ни свои шейдеры. Заводится, только когда картинка замерла.
 */
private class StillFrame(private val renderer: OpenGlRenderer, size: Size, nanos: Long, matrix: FloatArray) {
    private val name = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
    private val texture = SurfaceTexture(name)
    private val surface: Surface
    private val ownMatrix = FloatArray(16)
    private var lastNanos = 0L

    init {
        texture.setDefaultBufferSize(size.width, size.height)
        surface = Surface(texture)
        renderer.registerOutputSurface(surface)
        renderer.render(nanos, matrix, surface)
        texture.updateTexImage()
        texture.getTransformMatrix(ownMatrix)
        for (filter in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, filter, GLES20.GL_LINEAR)
        }
        restore()
    }

    fun render(nanos: Long, target: Surface, muted: Boolean) {
        if (nanos - lastNanos < EVERY_NANOS) return
        lastNanos = nanos
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name)
        renderer.render(nanos, ownMatrix, target, muted)
        restore()
    }

    fun release() {
        runCatching { renderer.unregisterOutputSurface(surface) }
        surface.release()
        texture.release()
        GLES20.glDeleteTextures(1, intArrayOf(name), 0)
        restore()
    }

    /** Рисовальщик сам текстуру не выбирает: рассчитывает, что его уже выбрана. */
    private fun restore() = GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, renderer.textureName)

    private companion object {
        /** Восемь кадров в секунду: при 5–6 OBS отстаёт на секунды, при 2–3 теряет звук. Чуть меньше 1/8 с — кадры камеры дрожат. */
        const val EVERY_NANOS = 115_000_000L
    }
}
