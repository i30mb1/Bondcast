package n7.bondcast.faces.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import n7.bondcast.camerax.ShaderEffect
import n7.bondcast.faces.FaceLook
import n7.bondcast.faces.FaceShader
import n7.bondcast.faces.FaceTarget
import n7.bondcast.faces.LookPart
import n7.bondcast.overlay.FrameShader
import n7.bondcast.overlay.ShaderFrame

/**
 * Живая камера, собранная как в эфире: кадр 1080p в аппаратный HEVC, превью на экран и тот же [ShaderEffect]. Раз в две секунды —
 * цифры в журнал.
 */
internal class Live(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val isFront: Boolean,
    private val fps: Int,
    private val screen: SurfaceTexture,
    private val rotation: Int,
    /** Кадры ролика вместо камеры: полная нагрузка, когда в камеру никто не смотрит. */
    private val feed: List<Bitmap> = emptyList(),
) {
    private val faces = FaceShader(context)
    private val stats = Stats(context)
    private val thread = HandlerThread("lab-shader").apply { start() }
    private val shader = Measured(if (feed.isEmpty()) faces else Clip(faces, feed), stats)
    private val scope = CoroutineScope(Dispatchers.Default)
    private var playing: Job? = null

    fun start() {
        val future = ProcessCameraProvider.getInstance(context)
        val main = context.mainExecutor
        future.addListener({
            val provider = future.get()
            val air = preview { encoderSurface() }
            val display = preview { size ->
                screen.setDefaultBufferSize(size.width, size.height)
                Surface(screen)
            }
            val lens = if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val turn = provider.getCameraInfo(lens).getSensorRotationDegrees(rotation)
            val effect = ShaderEffect(Handler(thread.looper), { shader }, { turn }, { Log.w(TAG, "эффект", it) }) {}
            val config = SessionConfig.Builder(listOf(air, display)).addEffect(effect).setFrameRateRange(Range(fps, fps)).build()
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(owner, lens, config)
            }.onSuccess { Log.i(TAG, "камера собрана front=$isFront fps=$fps эфир=${air.resolutionInfo?.resolution} экран=${display.resolutionInfo?.resolution}") }
                .onFailure { Log.w(TAG, "камера не собралась", it) }
        }, main)
    }

    /** @param times сколько раз подряд: нагрев меряем долгим показом. */
    fun play(look: FaceLook, target: FaceTarget, parts: Set<LookPart>, times: Int = 1) {
        playing?.cancel()
        playing = scope.launch {
            repeat(times) {
                val from = System.nanoTime()
                runCatching { faces.play(look, target, parts) { Log.i(TAG, "$look пошёл через %.0f мс".format((System.nanoTime() - from) / 1e6)) } }
                    .onSuccess { Log.i(TAG, "$look доиграл") }
                    .onFailure { Log.w(TAG, "$look: ${it.message}") }
            }
        }
    }

    /** Время потока GL на кадр. glFinish дожидается видеочипа, но сам мешает ему работать наперёд: это оценка сверху. */
    private class Measured(private val origin: FrameShader, private val stats: Stats) : FrameShader by origin {
        override fun draw(frame: ShaderFrame) {
            GLES30.glFinish()
            val from = System.nanoTime()
            origin.draw(frame)
            val onCpu = System.nanoTime()
            GLES30.glFinish()
            stats.drawn((onCpu - from) / 1e6, (System.nanoTime() - from) / 1e6)
        }
    }

    /** Подменяет кадр камеры кадрами ролика. Туда и обратно: без скачка на стыке слежение не теряет лицо. */
    private class Clip(private val origin: FrameShader, private val pictures: List<Bitmap>) : FrameShader by origin {
        private var textures = IntArray(0)
        private var shown = 0

        override fun draw(frame: ShaderFrame) {
            if (textures.isEmpty()) textures = IntArray(pictures.size).also { names ->
                GLES30.glGenTextures(names.size, names, 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                names.forEachIndexed { i, name ->
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, name)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, pictures[i], 0)
                }
            }
            val step = shown++ % maxOf(1, textures.size * 2 - 2)
            val texture = textures[if (step < textures.size) step else textures.size * 2 - 2 - step]
            origin.draw(ShaderFrame(texture, frame.target, frame.width, frame.height, frame.timeNs))
        }

        override fun release() {
            GLES30.glDeleteTextures(textures.size, textures, 0)
            textures = IntArray(0)
            origin.release()
        }
    }

    // ---------- камера и кодер

    /** Держим сами: брошенный кодер закроет сборщик мусора, и поверхность умрёт посреди эфира. */
    private var encoder: MediaCodec? = null

    private fun preview(surface: (Size) -> Surface) = Preview.Builder()
        .setResolutionSelector(selector(Size(1920, 1080))).setTargetRotation(rotation).build().apply {
            setSurfaceProvider(context.mainExecutor) { request ->
                request.provideSurface(surface(request.resolution), context.mainExecutor) {}
            }
        }

    private fun selector(size: Size) = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
        .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
        .build()

    private fun encoderSurface(): Surface {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, 1920, 1080).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        encoder?.release()
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
        encoder = codec
        val thread = HandlerThread("lab-encoder").apply { start() }
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit
            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) stats.encoded(info.presentationTimeUs, faces.isActive)
                codec.releaseOutputBuffer(index, false)
            }
            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { Log.w(TAG, "кодер", e) }
            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
        }, Handler(thread.looper))
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return codec.createInputSurface().also { codec.start() }
    }

    /** Копит цифры между записями в журнал. Пишут разные потоки. */
    private class Stats(context: Context) {
        private val power = context.getSystemService(PowerManager::class.java)
        private val gaps = ArrayList<Double>()
        private val onCpu = ArrayList<Double>()
        private val whole = ArrayList<Double>()
        private var last = 0L
        private var since = System.nanoTime()

        @Synchronized
        fun encoded(timeUs: Long, isPlaying: Boolean) {
            if (last != 0L) gaps += (timeUs - last) / 1e3
            last = timeUs
            if (System.nanoTime() - since < 2_000_000_000L || gaps.isEmpty()) return
            since = System.nanoTime()
            Log.i(
                TAG, "эфир эффект=%d кадров/с %4.1f промежуток p50 %4.1f p95 %4.1f макс %5.1f | процессор %s | с видеочипом %s | нагрев %d".format(
                    if (isPlaying) 1 else 0, 1000 / gaps.average(), gaps.at(50), gaps.at(95), gaps.max(),
                    onCpu.text(), whole.text(), power.currentThermalStatus,
                ),
            )
            gaps.clear(); onCpu.clear(); whole.clear()
        }

        @Synchronized
        fun drawn(cpuMs: Double, wholeMs: Double) {
            onCpu += cpuMs
            whole += wholeMs
        }

        private fun List<Double>.at(percent: Int) = sorted()[(size * percent / 100).coerceAtMost(size - 1)]
        private fun List<Double>.text() = if (isEmpty()) "-" else "%.1f/%.1f/%.1f".format(at(50), at(95), max())
    }

    private companion object {
        const val TAG = Bench.TAG
    }
}
