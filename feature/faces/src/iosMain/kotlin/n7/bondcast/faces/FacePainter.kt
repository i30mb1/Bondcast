package n7.bondcast.faces

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.usePinned
import platform.CoreVideo.CVPixelBufferRef
import platform.Foundation.NSLock
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSProcessInfoThermalState
import platform.Foundation.thermalState
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_attr_make_with_qos_class
import platform.darwin.dispatch_queue_create
import platform.posix.QOS_CLASS_USER_INITIATED
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** Поиск лиц в кадре. Делает Swift: MediaPipe для iPhone написана на нём, и Kotlin её не видит. */
@OptIn(ExperimentalForeignApi::class)
public interface FaceSight {

    /**
     * Снять копию кадра для модели. Сразу, до возврата: кадр потом закроет эффект. Поток камеры.
     *
     * @return false — не вышло, этот кадр пропускаем.
     */
    public fun snap(frame: CVPixelBufferRef, timeMs: Long): Boolean

    /**
     * Разобрать последнюю копию. Поток модели; первый раз она ещё и открывается.
     *
     * @param points место под [maxFaces] лиц: по 478 точек, у каждой x, y вниз и глубина в пикселях кадра.
     * @return сколько лиц записано; меньше нуля — сорвалось.
     */
    public fun find(points: CPointer<FloatVar>, maxFaces: Int): Int
}

/**
 * Эффект на лицах прямо в кадре камеры iPhone и iPad: и в эфире, и на экране стримера. Модель и видеочип работают, только пока он идёт.
 *
 * Показ ведёт [FaceShows], здесь — Metal, поток модели и свёрнутое приложение. Память у чипа одна на приложение, поэтому и дом у показа
 * один: сменилась камера или микшер — показ идёт дальше.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, NativeRuntimeApi::class)
public class FacePainter internal constructor(
    private val sight: FaceSight,
    isHot: () -> Boolean,
    tracker: FaceTracker,
    private val limit: Duration,
) : FacePlayer {

    public constructor(sight: FaceSight) : this(sight, ::isPhoneHot, FaceTracker(), LIMIT)

    private val lock = NSLock()
    private val chip by lazy { MetalChip.create() }
    internal val times = FrameTimes()
    private val worker =
        dispatch_queue_create("n7.bondcast.faces.model", dispatch_queue_attr_make_with_qos_class(null, QOS_CLASS_USER_INITIATED, 0))
    private val model = FaceModel<Unit>(
        open = { ::find },
        onFaces = tracker::update,
        run = { work -> dispatch_async(worker) { autoreleasepool { work() } } },
    )
    private val shows = FaceShows(tracker, isHot) { MetalShowGpu(checkNotNull(chip) { NO_METAL }, model, sight, limit, times) }

    /** Числа всех лиц разом. Трогает только поток модели. */
    private val points = FloatArray(FaceShows.MAX_FACES * NUMBERS)

    private fun find(@Suppress("unused") shot: Unit, @Suppress("unused") timeNs: Long): List<Face> {
        val count = points.usePinned { sight.find(it.addressOf(0), FaceShows.MAX_FACES) }
        check(count >= 0) { "модель не ответила" }
        return List(minOf(count, FaceShows.MAX_FACES)) { Face.ofMesh(points, from = it * NUMBERS) }
    }

    /** Идёт ли показ. */
    internal val isActive: Boolean get() = shows.isActive

    /** Приложение свёрнуто — отказ сразу, до начала показа. */
    override suspend fun play(look: FaceLook, target: FaceTarget, parts: Set<LookPart>, onStarted: () -> Unit) {
        if (chip == null) throw NoEffectException(NO_METAL)
        shows.play(look, target, parts, onStarted)
    }

    /**
     * Кадр камеры, NV12: останется как есть или вернётся с эффектом. Не бросает. Зовут на каждый кадр до всего, что рисуют поверх.
     *
     * Возвращается, когда кадр готов: дальше его читают процессором и кодером. @param timeNs часы камеры.
     */
    public fun draw(frame: CVPixelBufferRef, timeNs: Long) {
        if (!shows.isActive) {
            if (times.count > 0) locked { times.report() }
            return
        }
        val from = TimeSource.Monotonic.markNow()
        locked {
            // временное у Metal копится до выхода из пула, а поток здесь чужой
            autoreleasepool {
                val camera = CameraFrame(frame)
                shows.draw(HOME, ArtFrame(camera, camera, timeNs))
            }
            times.addWhole(from.elapsedNow().toDouble(DurationUnit.MILLISECONDS))
        }
    }

    /**
     * Приложение сворачивают: рисовать видеочипом iOS больше не даст. Показ кончается сразу, новые не начинаются, пока не вернёмся.
     * Возвращается, когда чип закончил начатый кадр. Главный поток.
     */
    public fun setAway(isAway: Boolean) {
        shows.setAway(isAway)
        if (!isAway) return
        // свёрнутому каждый мегабайт на счету: кадры и поля заведём заново, а собранные шейдеры остаются
        locked { shows.release(HOME) }
        GC.schedule()
    }

    private inline fun locked(work: () -> Unit) {
        lock.lock()
        try {
            work()
        } finally {
            lock.unlock()
        }
    }

    private companion object {
        const val HOME = "metal"
        const val NUMBERS = Face.MESH_POINTS * 3
        const val NO_METAL = "видеочипа нет"

        /** Три кадра эфира. Дольше держать поток камеры нельзя: он же носит звук. */
        val LIMIT = 100.milliseconds
    }
}

/** Как SEVERE на Android. */
private fun isPhoneHot(): Boolean = when (NSProcessInfo.processInfo.thermalState) {
    NSProcessInfoThermalState.NSProcessInfoThermalStateSerious, NSProcessInfoThermalState.NSProcessInfoThermalStateCritical -> true
    else -> false
}
