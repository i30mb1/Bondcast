package n7.bondcast.faces

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGL14
import android.os.PowerManager
import n7.bondcast.overlay.FrameShader
import n7.bondcast.overlay.ShaderFrame
import java.util.concurrent.Executors

/**
 * Эффект на лицах прямо в кадре камеры: и в эфире, и на экране стримера. Модель работает только пока эффект идёт.
 *
 * Показ ведёт [FaceShows], здесь — OpenGL и модель на Android.
 *
 * [play] зовут из любого потока, остальное — поток GL. Потоков может быть два: при смене камеры новая уже рисует, а старая ещё не закрылась.
 * Поэтому всё из видеопамяти — своё у каждого контекста, а показ, слежение и модель общие, под одним замком.
 *
 * @param isHot телефон перегрет: сразу берём вид попроще
 * @param context какой контекст GL сейчас у потока
 */
public class FaceShader internal constructor(
    arts: (look: FaceLook, isLight: Boolean) -> FaceArt,
    finder: () -> FaceFinder,
    isHot: () -> Boolean,
    tracker: FaceTracker = FaceTracker(),
    private val context: () -> Any? = { EGL14.eglGetCurrentContext() },
) : FrameShader, FacePlayer {

    public constructor(context: Context) : this(
        arts = { look, isLight -> VomitArt(look, isLight, GlArtGpu()) },
        finder = { MediaPipeFaceFinder(context.applicationContext, FaceShows.MAX_FACES) },
        isHot = { context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE },
    )

    private val lock = Any()
    private val worker = Executors.newSingleThreadExecutor()
    private val model = FaceModel<Bitmap>(
        open = { finder()::find },
        onFaces = tracker::update,
        run = { work -> worker.execute(work) },
    )
    private val shows = FaceShows(tracker, isHot) { GlShowGpu(arts, model) }

    override val isActive: Boolean get() = shows.isActive

    override suspend fun play(look: FaceLook, target: FaceTarget, onStarted: () -> Unit): Unit = shows.play(look, target, onStarted)

    override fun draw(frame: ShaderFrame): Unit = synchronized(lock) {
        val output = GlOutput(frame.target, frame.width, frame.height)
        shows.draw(context(), ArtFrame(GlTexture(frame.picture), output, frame.timeNs))
    }

    override fun release(): Unit = synchronized(lock) { shows.release(context()) }
}
