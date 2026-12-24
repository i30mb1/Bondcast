package n7.bondcast.memes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import n7.bondcast.logging.Log
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.MemePlace
import okio.FileHandle
import okio.use
import kotlin.concurrent.Volatile
import kotlin.math.pow

/** @param pictures один поток: только он пишет в кольца кадров. @param faces null — эффектов на лицах здесь нет. */
internal class MemePlayerImpl(
    private val files: MemeFiles,
    private val decoder: PictureDecoder,
    private val speaker: MemeSpeaker,
    private val overlays: OverlayCompositor,
    private val time: NanoTime,
    private val io: CoroutineDispatcher,
    private val pictures: CoroutineDispatcher,
    private val faces: FaceStage? = null,
) : MemePlayer {

    // память под кадры переживает мем: полтора мегабайта на кадр не стоит просить каждый раз. Трогает только поток pictures
    private val spare = ArrayList<FrameRing>()
    private var keepsSpare = false

    @Volatile
    private var place = MemePlace()

    override fun keepReady(on: Boolean) {
        speaker.keepOpen(on)
        CoroutineScope(pictures).launch {
            keepsSpare = on
            if (!on) spare.clear()
        }
    }

    override fun prepare(meme: Meme): PreparedMeme = Prepared(meme)

    override fun place(at: MemePlace) {
        place = at
    }

    override suspend fun firstFrame(meme: Meme): ByteArray? = withContext(io) {
        val source = meme.frames ?: return@withContext null
        try {
            files.open(source).use { file ->
                val pack = FramePack.parse(file)
                val bytes = ByteArray(pack.maxFrameBytes)
                bytes.copyOf(pack.read(file, 0, bytes))
            }
        } catch (e: Exception) {
            Log.w(TAG, "картинка не читается", e)
            null
        }
    }

    private fun takeRing(pack: FramePack): FrameRing {
        val same = spare.firstOrNull { it.width == pack.width && it.height == pack.height }
        if (same != null) return same.also { spare -= it }
        return FrameRing(pack.width, pack.height) { decoder.blank(pack.width, pack.height) }
    }

    private fun giveBack(ring: FrameRing) {
        ring.clear()
        if (!keepsSpare) return
        // одно кольцо играет, второе готовится к следующему мему
        if (spare.size == 2) spare.removeAt(0)
        spare += ring
    }

    private inner class Prepared(private val meme: Meme) : PreparedMeme {

        private val clock = MemeClock(time)
        private val work = CoroutineScope(SupervisorJob() + io)
        private val sound: Deferred<WavSound>? = meme.sound?.let { file -> work.async { WavSound.parse(files.read(file)) } }

        /** Готов, как только распакован первый кадр. */
        private val picture: CompletableDeferred<MemeOverlay>? = meme.frames?.let { file ->
            CompletableDeferred<MemeOverlay>().also { ready -> work.launch(pictures) { feed(file, ready) } }
        }
        private var decidedAt = 0L
        private var isHeard = false
        private var overlay: MemeOverlay? = null
        private var facesAt: Long? = null

        override val timings: MemeTimings
            get() = MemeTimings(
                soundMs = if (isHeard && clock.isRunning) sinceDecided(clock.startedAt) else null,
                pictureMs = (facesAt ?: overlay?.firstDrawnAt?.takeIf { it != 0L })?.let(::sinceDecided),
            )

        private fun sinceDecided(at: Long): Long = ((at - decidedAt) / 1_000_000).coerceAtLeast(0)

        override suspend fun play(volume: Float) {
            decidedAt = time.now()
            if (meme.face != null) return playOnFaces(meme.face, volume)
            coroutineScope {
                // звук и картинка друг друга не ждут: что готово раньше, то раньше и начинается
                val showing = launch { show() }
                if (!playSound(volume)) {
                    // отсчёт уже мог начать звук, который потом сорвался
                    val shown = picture ?: throw IllegalStateException("нет ни звука, ни картинки")
                    shown.await()
                    if (!clock.isRunning) clock.start(time.now())
                }
                delay(meme.durationMs - clock.positionMs())
                showing.cancel()
            }
        }

        /** Звук ждёт лица: заплатили за эффект, и без него баллы должны вернуться, а не сгореть на одном звуке. */
        private suspend fun playOnFaces(face: FaceMeme, volume: Float) = coroutineScope {
            val stage = faces ?: throw IllegalStateException("эффектов на лицах здесь нет")
            val started = CompletableDeferred<Unit>()
            val showing = launch { stage.play(face) { started.complete(Unit) } }
            started.await()
            facesAt = time.now()
            playSound(volume)
            showing.join()
        }

        private suspend fun playSound(volume: Float): Boolean {
            if (sound == null) return false
            isHeard = true
            try {
                // выше единицы динамику не поднять, а громкость файлов панель уже выровняла
                val gain = (volume * 10f.pow(meme.gainDb / 20f)).coerceIn(0f, 1f)
                speaker.play(sound.await(), gain, clock)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "звук не играет", e)
                isHeard = false
            }
            return isHeard
        }

        private suspend fun show() {
            val ready = try {
                picture?.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return
            overlay = ready
            overlays.register(ready, Z)
            try {
                awaitCancellation()
            } finally {
                overlays.unregister(ready)
            }
        }

        private suspend fun feed(source: MemeFile, ready: CompletableDeferred<MemeOverlay>) {
            var file: FileHandle? = null
            var ring: FrameRing? = null
            try {
                file = files.open(source)
                val pack = FramePack.parse(file)
                ring = takeRing(pack)
                val feeder = FrameFeeder(file, pack, ring, decoder)
                while (true) {
                    val wait = feeder.feed(clock.positionMs())
                    if (!ready.isCompleted) ready.complete(MemeOverlay(ring, clock, time) { if (meme.full) MemePlace.FULL else meme.place ?: place })
                    when {
                        wait == FrameFeeder.NEVER -> awaitCancellation()
                        wait == 0L -> yield()
                        !clock.isRunning -> clock.awaitStart()
                        else -> delay(wait)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // и нехватка памяти тоже: картинка не повод ронять эфир
                Log.w(TAG, "картинка не показывается", e)
                ready.completeExceptionally(IllegalStateException("картинка не показывается", e))
            } finally {
                // кольцо отдаёт тот, кто в него пишет: иначе следующий мем получил бы его посреди распаковки
                ring?.let(::giveBack)
                file?.close()
            }
        }

        override fun close() = work.cancel()
    }

    private companion object {
        const val TAG = "Memes"

        /** Поверх остальных оверлеев. */
        const val Z = 10
    }
}
