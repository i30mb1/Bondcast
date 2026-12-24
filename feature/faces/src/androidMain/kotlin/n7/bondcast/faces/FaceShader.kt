package n7.bondcast.faces

import android.content.Context
import android.opengl.EGL14
import android.opengl.GLES30
import android.os.PowerManager
import android.util.Log
import n7.bondcast.overlay.FrameShader
import n7.bondcast.overlay.ShaderFrame
import java.util.concurrent.atomic.AtomicReference

/**
 * Эффект на лицах прямо в кадре камеры: и в эфире, и на экране стримера. Модель работает только пока эффект идёт.
 *
 * [play] зовут из любого потока, остальное — поток GL. Потоков может быть два: при смене камеры новая уже рисует, а старая ещё не закрылась.
 * Поэтому всё из видеопамяти — своё у каждого контекста, а показ, слежение и модель общие, под одним замком.
 *
 * @param isHot телефон перегрет: сразу берём вид попроще
 * @param context какой контекст GL сейчас у потока
 */
public class FaceShader internal constructor(
    private val arts: (look: FaceLook, isLight: Boolean) -> FaceArt,
    finder: () -> FaceFinder,
    private val isHot: () -> Boolean,
    private val tracker: FaceTracker = FaceTracker(),
    private val context: () -> Any? = { EGL14.eglGetCurrentContext() },
) : FrameShader {

    public constructor(context: Context) : this(
        arts = ::VomitArt,
        finder = { MediaPipeFaceFinder(context.applicationContext, MAX_FACES) },
        isHot = { context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE },
    )

    private val current = AtomicReference<FaceShow?>()
    private val lock = Any()

    // под замком
    private val parts = HashMap<Any?, Part>()
    private val model = FaceModel(finder, onFaces = tracker::update)
    private val late = LateFrames()
    private var drawn: FaceShow? = null
    private var mainId: Int? = null

    /** Телефон уже не успевал: дальше только вид попроще. Посреди показа не меняем — новый собирается десятки кадров. */
    @Volatile
    private var isSlow = false

    override val isActive: Boolean get() = current.get() != null

    /**
     * Играет до конца; отмена убирает эффект со следующего кадра. Прежний, если ещё шёл, сразу сменится.
     *
     * @param onStarted лицо нашлось, эффект пошёл.
     * @throws NoFaceException лица так и не было. @throws NoEffectException телефон не умеет. В эфире тогда ничего не изменилось.
     */
    public suspend fun play(look: FaceLook, target: FaceTarget, onStarted: () -> Unit = {}) {
        val mine = FaceShow(look, target, isLight = isSlow || isHot())
        current.getAndSet(mine)?.replace()
        try {
            mine.play(onStarted)
        } finally {
            current.compareAndSet(mine, null)
        }
    }

    override fun draw(frame: ShaderFrame): Unit = synchronized(lock) {
        val part = parts.getOrPut(context()) { Part() }
        // кончившийся показ уберёт корутина, а кадр может успеть раньше
        val show = current.get()?.takeUnless { it.isOver }
        val isDrawn = show != null && try {
            part.draw(show, frame)
        } catch (e: Throwable) {
            // и Error: поток общий с камерой, без эффекта эфир обойдётся, а без кадров — нет
            Log.w(TAG, "эффект сорвался", e)
            show.fail()
            part.drop(show.look)
            false
        }
        if (!isDrawn) part.copy.draw(frame)
    }

    override fun release(): Unit = synchronized(lock) {
        parts.remove(context())?.release()
    }

    /** То, что живёт в одном контексте GL. */
    private inner class Part {

        val copy = FrameCopy()
        private val feed = FaceFeed(model)
        private val pace = GlPace()
        private val held = HeldFrames()
        private val delay = FrameDelay()

        /** Времена последних кадров: по ним видно, на сколько кадров отстаёт модель. */
        private val recent = LongArray(RECENT)
        private var offered = 0

        /** Готовое держим до следующего показа, но одного вида: оба сразу — лишняя видеопамять. */
        private val ready = HashMap<FaceLook, FaceArt>()
        private var isLight = false

        /** false — кадр остался как есть. */
        fun draw(show: FaceShow, frame: ShaderFrame): Boolean {
            val from = System.nanoTime()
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
            feed.offer(frame.picture, frame.width, frame.height, frame.timeNs)
            recent[offered++ % RECENT] = frame.timeNs
            val art = art(show)
            val isReady = held.prepare(frame.width, frame.height) && art.prepare(frame.width, frame.height)
            if (art.isBroken) show.fail()
            if (!isReady) return false
            show.prepared()
            if (show.startedNs == 0L) {
                val latest = tracker.latestNs
                if (latest != 0L) delay.notice(recent.take(minOf(offered, RECENT)).count { it > latest })
                if (chosen(show.target, tracker.at(frame.timeNs)).isEmpty()) return false
                art.restart()
                delay.hold()
                show.started(frame.timeNs)
            }
            val passed = frame.timeNs - show.startedNs
            // отпускаем придержанные кадры уже без эффекта: раньше последние капли поехали бы за лицом наугад
            val isPlayed = passed >= art.lengthNs
            if (isPlayed) delay.letGo()
            dropGlErrors()
            held.put(frame.picture, frame.timeNs)
            val back = delay.next()
            if (isPlayed && back == 0) {
                show.finish()
                return false
            }
            // часы эффекта идут по камере, а лицо и картинка — с придержанного кадра
            val shown = ShaderFrame(held.texture(back), frame.target, frame.width, frame.height, held.time(back))
            if (isPlayed) copy.draw(shown) else art.draw(shown, chosen(show.target, tracker.at(shown.timeNs)), passed)
            // сломанное не выздоровеет: лучше чистый кадр, чем чёрный до конца показа
            checkGl()
            pace.mark(from)
            return true
        }

        private fun keepsUp(show: FaceShow, timeNs: Long): Boolean {
            if (show.startedNs == 0L) late.before(timeNs) else late.during(timeNs, pace.isBehind, pace.tookNs)
            pace.forget()
            if (late.count >= LateFrames.SLOW && !isSlow) {
                isSlow = true
                Log.w(TAG, "телефон не успевает, дальше эффекты попроще")
            }
            if (!show.isLight || late.count < LateFrames.HOPELESS) return true
            Log.w(TAG, "не успевает и простой, показ кончаем")
            show.fail()
            return false
        }

        private fun art(show: FaceShow): FaceArt {
            if (isLight != show.isLight) {
                dropAll()
                isLight = show.isLight
            }
            return ready.getOrPut(show.look) { arts(show.look, show.isLight) }
        }

        fun drop(look: FaceLook) {
            runCatching { ready.remove(look)?.release() }.onFailure { Log.w(TAG, "видеопамять не вернулась", it) }
        }

        private fun dropAll() = FaceLook.entries.forEach(::drop)

        fun release() {
            dropAll()
            copy.release()
            feed.forget()
            held.release()
            pace.forget()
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

    private companion object {
        const val TAG = "FaceShader"
        const val MAX_FACES = 4
        const val RECENT = 8
    }
}

/** Кадр как есть: пока лица нет, эфир идёт дальше. */
private class FrameCopy {
    private var source = 0

    fun draw(frame: ShaderFrame) {
        if (source == 0) source = newName(GLES30::glGenFramebuffers)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source)
        GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, frame.picture, 0)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, frame.target)
        // закроем целиком: плиточному видеочипу незачем читать старое
        GLES30.glInvalidateFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 1, if (frame.target == 0) SCREEN else TEXTURE, 0)
        GLES30.glBlitFramebuffer(
            0, 0, frame.width, frame.height, 0, 0, frame.width, frame.height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST,
        )
    }

    fun release() {
        if (source != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(source), 0)
        source = 0
    }

    private companion object {
        val SCREEN = intArrayOf(GLES30.GL_COLOR)
        val TEXTURE = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    }
}
