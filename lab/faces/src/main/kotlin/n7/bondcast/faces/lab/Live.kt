package n7.bondcast.faces.lab

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.effects.OverlayEffect
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import n7.bondcast.faces.Face
import n7.bondcast.faces.FaceEffect
import n7.bondcast.faces.FaceEffectOverlay
import n7.bondcast.faces.FaceFinder
import n7.bondcast.faces.FacePart
import n7.bondcast.faces.FaceTarget
import n7.bondcast.faces.FaceTracker
import n7.bondcast.faces.MediaPipeFaceFinder
import n7.bondcast.overlay.AndroidOverlayCanvas
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.overlayCompositor
import java.util.concurrent.Executors

/**
 * Живая камера, собранная как в эфире: кадр 1080p в аппаратный HEVC, превью на экран, программный холст CameraX и рядом
 * поток для модели. Разбор привязан всегда, а работает только пока идёт эффект. Раз в две секунды — цифры в журнал.
 */
internal class Live(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val isFront: Boolean,
    private val fps: Int,
    /** Без третьего потока: с чем сравнивать. */
    private val isAnalysisBound: Boolean,
    private val screen: SurfaceTexture,
    private val rotation: Int,
    /** Кадры ролика, которые модель получает вместо камеры: полная нагрузка, когда в камеру никто не смотрит. */
    private val feed: List<Bitmap> = emptyList(),
) {
    private val tracker = FaceTracker()

    @Volatile
    private var frameTime = 0L

    /** Сенсор → вертикальный кадр эфира. Узнаём из кадра оверлея, нужен потоку разбора. */
    @Volatile
    private var sensorToUpright: Matrix? = null

    @Volatile
    private var isBoxShown = false

    /** Из картинки модели — в кадр эфира. Для сверки: см. [drawCheck]. */
    @Volatile
    private var modelToFrame: Matrix? = null
    private val overlay = FaceEffectOverlay(tracker) { frameTime }
    private val compositor = overlayCompositor().apply { register(overlay) }
    private val worker = Executors.newSingleThreadExecutor()
    private val overlayThread = HandlerThread("lab-overlay").apply { start() }
    private var finder: FaceFinder? = null
    private var finderFaces = 0
    private val stats = Stats(context)

    private val analysis = ImageAnalysis.Builder()
        .setResolutionSelector(selector(Size(1280, 720)))
        .setTargetRotation(rotation)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .build()

    @SuppressLint("RestrictedApi")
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
            val useCases = listOfNotNull(air, display, analysis.takeIf { isAnalysisBound })
            val config = SessionConfig.Builder(useCases).addEffect(effect()).setFrameRateRange(Range(fps, fps)).build()
            runCatching {
                provider.unbindAll()
                val lens = if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                provider.bindToLifecycle(owner, lens, config)
            }.onSuccess { Log.i(TAG, "камера собрана front=$isFront fps=$fps эфир=${air.resolutionInfo?.resolution} экран=${display.resolutionInfo?.resolution} разбор=${analysis.takeIf { isAnalysisBound }?.resolutionInfo?.resolution}") }
                .onFailure { Log.w(TAG, "камера не собралась", it) }
        }, main)
    }

    fun play(effect: FaceEffect, target: FaceTarget) {
        worker.execute {
            val faces = if (target == FaceTarget.ALL) 4 else 1
            if (finder == null || finderFaces != faces) {
                val from = System.nanoTime()
                finder?.close()
                finder = MediaPipeFaceFinder(context, faces)
                finderFaces = faces
                Log.i(TAG, "модель поднялась за %.0f мс".format((System.nanoTime() - from) / 1e6))
            }
            overlay.play(effect, target)
            isBusy = true
        }
        analysis.setAnalyzer(worker, ::look)
    }

    @Volatile
    private var isBusy = false

    fun toggleBox() { isBoxShown = !isBoxShown }

    // ---------- разбор

    private var upright: Bitmap? = null
    private var raw: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun look(image: ImageProxy) = image.use {
        if (isBusy && !overlay.isPlaying && !isBoxShown) {
            isBusy = false
            analysis.clearAnalyzer()
            tracker.clear()
            return@use
        }
        val toUpright = sensorToUpright ?: return@use
        val from = System.nanoTime()
        // модель понимает только стоящее лицо: поворачиваем сами и помним, как вернуться в сенсор
        val turned = image.imageInfo.rotationDegrees % 180 != 0
        val width = if (turned) image.height else image.width
        val height = if (turned) image.width else image.height
        val plane = image.planes[0]
        val raw = raw?.takeIf { it.width == plane.rowStride / 4 && it.height == image.height }
            ?: Bitmap.createBitmap(plane.rowStride / 4, image.height, Bitmap.Config.ARGB_8888).also { raw = it }
        raw.copyPixelsFromBuffer(plane.buffer)
        val upright = upright?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { upright = it }
        val turn = Matrix().apply {
            postTranslate(-image.width / 2f, -image.height / 2f)
            postRotate(image.imageInfo.rotationDegrees.toFloat())
            postTranslate(width / 2f, height / 2f)
        }
        Canvas(upright).drawBitmap(raw, turn, paint)
        if (feed.isNotEmpty()) drawFeed(upright)

        val faces = finder?.find(upright, image.imageInfo.timestamp).orEmpty()
        val toFrame = Matrix().apply {
            val back = Matrix()
            turn.invert(back)
            postConcat(back)
            image.imageInfo.sensorToBufferTransformMatrix.invert(back)
            postConcat(back)
            postConcat(toUpright)
        }
        modelToFrame = toFrame
        tracker.update(faces.map { it.through(toFrame) }, image.imageInfo.timestamp)
        stats.analysed((System.nanoTime() - from) / 1e6, faces.size, (frameTime - image.imageInfo.timestamp) / 1e6)
    }

    private var fed = 0

    /** Туда и обратно по ролику: без скачка на стыке слежение не теряет лицо. Одно лицо крупно, троих — целиком. */
    private fun drawFeed(target: Bitmap) {
        val period = maxOf(1, feed.size * 2 - 2)
        val step = fed++ % period
        val picture = feed[if (step < feed.size) step else period - step]
        val byWidth = target.width.toFloat() / picture.width
        val byHeight = target.height.toFloat() / picture.height
        val scale = if (finderFaces > 1) minOf(byWidth, byHeight) else maxOf(byWidth, byHeight)
        val place = Matrix().apply {
            postScale(scale, scale)
            postTranslate((target.width - picture.width * scale) / 2, (target.height - picture.height * scale) / 2)
        }
        Canvas(target).drawBitmap(picture, place, paint)
    }

    private fun Face.through(matrix: Matrix): Face {
        val at = FloatArray(2)
        return Face.of(id) { part ->
            at[0] = x(part)
            at[1] = y(part)
            matrix.mapPoints(at)
            at[0] to at[1]
        }
    }

    // ---------- рисование

    private fun effect(): OverlayEffect {
        val effect = OverlayEffect(CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE, 0, Handler(overlayThread.looper)) {
            Log.w(TAG, "оверлей", it)
        }
        val canvas = AndroidOverlayCanvas()
        val box = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.GREEN }
        var isDirty = false
        effect.setOnDrawListener { frame ->
            frameTime = frame.timestampNanos
            val size = OverlaySize(frame.size.width, frame.size.height)
            val over = OverlayFrame(canvas, size, frame.rotationDegrees, frame.isMirroring)
            sensorToUpright = Matrix(frame.sensorToBufferTransform).apply { postConcat(bufferToUpright(over)) }
            if (!overlay.isPlaying && !isBoxShown && !isDirty) return@setOnDrawListener true
            isDirty = overlay.isPlaying || isBoxShown
            val from = System.nanoTime()
            val target = frame.overlayCanvas
            target.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.wrap(target)
            compositor.drawAll(over)
            if (isBoxShown) {
                val restore = target.save()
                val toBuffer = Matrix()
                bufferToUpright(over).invert(toBuffer)
                target.concat(toBuffer)
                drawCheck(target, over, box)
                target.restoreToCount(restore)
            }
            stats.drawn((System.nanoTime() - from) / 1e6)
            true
        }
        return effect
    }

    /**
     * Две четверти в рамках — то, что видит модель, через тот же пересчёт, что и точки; остальное — эфир. На стыке предметы должны
     * продолжать друг друга: значит, точки лягут на лицо при любом повороте и зеркале.
     */
    private fun drawCheck(target: Canvas, frame: OverlayFrame, box: Paint) {
        val matrix = modelToFrame ?: return
        val picture = upright ?: return
        val halfWidth = frame.uprightSize.width / 2f
        val halfHeight = frame.uprightSize.height / 2f
        for (quarter in 0..1) {
            val restore = target.save()
            target.clipRect(quarter * halfWidth, quarter * halfHeight, (quarter + 1) * halfWidth, (quarter + 1) * halfHeight)
            target.drawBitmap(picture, matrix, paint)
            target.drawRect(quarter * halfWidth, quarter * halfHeight, (quarter + 1) * halfWidth, (quarter + 1) * halfHeight, box)
            target.restoreToCount(restore)
        }
        for (face in tracker.at(frameTime)) for (part in FacePart.entries) target.drawCircle(face.x(part), face.y(part), 5f, box)
    }

    /** Обратное тому, что компоситор делает с холстом: из буфера — в кадр, как его видит зритель. */
    private fun bufferToUpright(frame: OverlayFrame): Matrix {
        val cx = frame.size.width / 2f
        val cy = frame.size.height / 2f
        val toBuffer = Matrix()
        if (frame.isMirror) toBuffer.preScale(-1f, 1f, cx, cy)
        toBuffer.preRotate(-frame.rotationDegrees.toFloat(), cx, cy)
        toBuffer.preTranslate(frame.uprightLeft, frame.uprightTop)
        return Matrix().also { toBuffer.invert(it) }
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
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) stats.encoded(info.presentationTimeUs, overlay.isPlaying)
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
        private val looks = ArrayList<Double>()
        private val draws = ArrayList<Double>()
        private val lags = ArrayList<Double>()
        private var faces = 0
        private var last = 0L
        private var since = System.nanoTime()

        @Synchronized
        fun encoded(timeUs: Long, isPlaying: Boolean) {
            if (last != 0L) gaps += (timeUs - last) / 1e3
            last = timeUs
            if (System.nanoTime() - since < 2_000_000_000L || gaps.isEmpty()) return
            since = System.nanoTime()
            Log.i(
                TAG, "эфир эффект=%d кадров/с %4.1f промежуток p50 %4.1f p95 %4.1f макс %5.1f | разбор %s раз/с %.0f лиц %d отстаёт %s | рисование %s | нагрев %d".format(
                    if (isPlaying) 1 else 0, 1000 / gaps.average(), gaps.at(50), gaps.at(95), gaps.max(),
                    looks.text(), looks.size / 2.0, faces, lags.text(), draws.text(), power.currentThermalStatus,
                ),
            )
            gaps.clear(); looks.clear(); draws.clear(); lags.clear()
        }

        @Synchronized
        fun analysed(ms: Double, faces: Int, lagMs: Double) {
            looks += ms
            lags += lagMs
            this.faces = faces
        }

        @Synchronized
        fun drawn(ms: Double) { draws += ms }

        private fun List<Double>.at(percent: Int) = sorted()[(size * percent / 100).coerceAtMost(size - 1)]
        private fun List<Double>.text() = if (isEmpty()) "-" else "%.1f/%.1f".format(at(50), at(95))
    }

    private companion object {
        const val TAG = Bench.TAG
    }
}
