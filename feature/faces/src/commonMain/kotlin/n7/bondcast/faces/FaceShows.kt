package n7.bondcast.faces

import n7.bondcast.logging.Log
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicReference
import kotlin.time.TimeSource

/**
 * Ведёт показы: собирает эффект, ищет лицо, придерживает кадры, пока модель отвечает, и кончает показ, если телефон не успевает.
 *
 * [play] зовут из любого потока. [draw] и [release] — из тех, что рисуют; их может быть два, поэтому платформа зовёт оба **под одним
 * замком**. Показ и слежение общие, а видеопамять — своя у каждого дома, см. [ShowGpu].
 *
 * @param tracker в него же пишет [FaceModel]
 * @param isHot телефон перегрет: сразу берём вид попроще
 * @param gpu новый дом
 */
internal class FaceShows(
    private val tracker: FaceTracker,
    private val isHot: () -> Boolean,
    private val gpu: () -> ShowGpu,
) : FacePlayer {

    private val current = AtomicReference<FaceShow?>(null)

    // под замком
    private val homes = HashMap<Any?, Home>()
    private val late = LateFrames()
    private var drawn: FaceShow? = null
    private var mainId: Int? = null

    /** Что телефон уже не успевал: дальше только попроще. Посреди показа не меняем — новый собирается десятки кадров. */
    @Volatile
    private var slow = emptySet<ArtKit>()

    @Volatile
    private var isAway = false

    /** Пока `false`, кадр можно и не отдавать в [draw]. */
    val isActive: Boolean get() = current.load() != null

    override suspend fun play(look: FaceLook, target: FaceTarget, parts: Set<LookPart>, onStarted: () -> Unit) {
        val mine = FaceShow(ArtVariant(look, isLight = look.kit in slow || isHot(), parts), target)
        current.exchange(mine)?.replace()
        try {
            // после обмена: свернут между ними — показ увидит либо [setAway], либо мы
            if (isAway) mine.fail()
            mine.play(onStarted)
        } finally {
            current.compareAndSet(mine, null)
        }
    }

    /**
     * Приложение свернули, и рисовать видеочипом система не даст. Идущий показ кончается сейчас же, новый — не начавшись, пока не вернёмся.
     * Любой поток. Начатый кадр может ещё дорисовываться: дождаться его — дело платформы.
     */
    fun setAway(isAway: Boolean) {
        this.isAway = isAway
        if (isAway) current.load()?.fail()
    }

    /**
     * Кадр камеры — в эфир, с эффектом или как есть. Не бросает, если не бросит [ShowGpu.copy].
     *
     * @param home чья видеопамять: ключ, любой.
     */
    fun draw(home: Any?, frame: ArtFrame) {
        val part = homes.getOrPut(home) { Home(gpu()) }
        // кончившийся показ уберёт корутина, а кадр может успеть раньше
        val show = current.load()?.takeUnless { it.isOver }
        val isDrawn = show != null && try {
            part.draw(show, frame)
        } catch (e: Throwable) {
            // и Error: поток общий с камерой, без эффекта эфир обойдётся, а без кадров — нет
            Log.w(TAG, "эффект сорвался", e)
            show.fail()
            part.drop(show.variant)
            false
        }
        if (!isDrawn) part.gpu.copy(frame)
    }

    /** Дом исчезает. */
    fun release(home: Any?) {
        homes.remove(home)?.release()
    }

    private inner class Home(val gpu: ShowGpu) {

        private val held = HeldFrames(gpu.slots)
        private val delay = FrameDelay()

        /** Сколько прошлый кадр с эффектом занял у процессора; 0 — эффекта в нём не было. */
        private var tookNs = 0L

        /** Времена последних кадров: по ним видно, на сколько кадров отстаёт модель. */
        private val recent = LongArray(RECENT)
        private var offered = 0

        /** Готовое держим до следующего показа: одного вида и не больше [READY], последний показанный — в конце. Все сразу — лишняя видеопамять. */
        private val ready = LinkedHashMap<ArtVariant, FaceArt>()
        private val retried = HashSet<ArtVariant>()

        /** Сорвалось и со второго раза. */
        private val hopeless = HashSet<ArtVariant>()

        /** false — кадр остался как есть. */
        fun draw(show: FaceShow, frame: ArtFrame): Boolean {
            val from = TimeSource.Monotonic.markNow()
            show.seen()
            if (show.variant in hopeless) {
                show.fail()
                return false
            }
            if (show !== drawn) {
                drawn = show
                mainId = null
                tracker.clear()
                late.restart()
                delay.clear()
                held.clear()
                offered = 0
            }
            if (!keepsUp(show, frame.timeNs)) return false
            gpu.shoot(frame)
            recent[offered++ % RECENT] = frame.timeNs
            val art = art(show)
            val isReady = held.prepare(frame.width, frame.height) && art.prepare(frame.width, frame.height)
            if (art.isBroken) {
                show.fail()
                // сборка могла сорваться случайно: один раз пробуем заново, а совсем сломанное на каждый заказ не пересобираем
                drop(show.variant)
                if (!retried.add(show.variant)) hopeless += show.variant
            }
            if (!isReady) return false
            show.prepared()
            if (show.startedNs == 0L) {
                val latest = tracker.latestNs
                if (latest != 0L) delay.notice(recent.take(minOf(offered, RECENT)).count { it > latest })
                if (chosen(show.target, tracker.at(frame.timeNs)).isEmpty()) return false
                art.restart()
                delay.hold()
                show.started(frame.timeNs, art.lengthNs)
            }
            val passed = frame.timeNs - show.startedNs
            // отпускаем придержанные кадры уже без эффекта: раньше последние капли поехали бы за лицом наугад
            val isPlayed = passed >= art.lengthNs
            if (isPlayed) delay.letGo()
            val back = delay.next()
            if (isPlayed && back == 0) {
                show.finish()
                return false
            }
            gpu.begin()
            held.put(frame)
            // часы эффекта идут по камере, а лицо и картинка — с придержанного кадра
            val shown = held.behind(back, frame)
            if (isPlayed) gpu.copy(shown) else art.draw(shown, chosen(show.target, tracker.at(shown.timeNs)), passed)
            // сломанное не выздоровеет: лучше чистый кадр, чем чёрный до конца показа
            gpu.end()
            gpu.pace.mark()
            show.shown()
            tookNs = from.elapsedNow().inWholeNanoseconds
            return true
        }

        private fun keepsUp(show: FaceShow, timeNs: Long): Boolean {
            if (show.startedNs == 0L) late.before(timeNs) else late.during(timeNs, gpu.pace.isBehind, tookNs)
            forgetPace()
            if (late.count >= LateFrames.SLOW && show.variant.look.kit !in slow) {
                slow += show.variant.look.kit
                Log.w(TAG, "телефон не успевает, дальше ${show.variant.look.kit} попроще")
            }
            if (!show.variant.isLight || late.count < LateFrames.HOPELESS) return true
            Log.w(TAG, "не успевает и простой, показ кончаем")
            show.fail()
            return false
        }

        private fun forgetPace() {
            gpu.pace.forget()
            tookNs = 0L
        }

        private fun art(show: FaceShow): FaceArt {
            val variant = show.variant
            ready[variant]?.let { if (ready.keys.last() == variant) return it }
            drop(variant.copy(isLight = !variant.isLight))
            val art = ready.remove(variant)
            if (art == null && ready.size == READY) drop(ready.keys.first())
            return (art ?: gpu.art(variant)).also { ready[variant] = it }
        }

        fun drop(variant: ArtVariant) {
            runCatching { ready.remove(variant)?.release() }.onFailure { Log.w(TAG, "видеопамять не вернулась", it) }
        }

        fun release() {
            ready.keys.toList().forEach(::drop)
            held.release()
            forgetPace()
            gpu.release()
        }
    }

    /** Главным остаётся то лицо, с которого начали: прохожий поближе не должен перехватить эффект. */
    private fun chosen(target: FaceTarget, faces: List<Face>): List<ArtFace> {
        val withMesh = faces.filter { it.hasMesh }
        val picked = when (target) {
            FaceTarget.ALL -> withMesh.take(MAX_FACES)
            FaceTarget.MAIN -> listOfNotNull(withMesh.firstOrNull { it.id == mainId } ?: withMesh.firstOrNull()?.also { mainId = it.id })
        }
        return picked.map { face -> ArtFace(face.id, FloatArray(Face.MESH_POINTS * 3).also(face::copyMesh)) }
    }

    companion object {
        private const val TAG = "FaceShader"
        private const val RECENT = 8
        private const val READY = 2

        /** Столько лиц ищет модель. Не один: с одним MediaPipe сглаживает точки сама, и вместе с [FaceTracker] вышло бы дважды. */
        const val MAX_FACES = VomitScene.FACES
    }
}
