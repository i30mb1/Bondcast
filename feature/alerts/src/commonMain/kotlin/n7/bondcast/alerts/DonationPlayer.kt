package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import n7.bondcast.logging.Log
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayPainter
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Слова на карточке на языке телефона. @param anonymous зритель не назвался. @param voice донат голосовой. */
public data class DonationWords(val anonymous: String, val voice: String)

/** Один показ доната. */
internal interface DonationShow {
    val durationMs: Long

    /** Карточка попала в кадр. */
    val isCardUp: Boolean

    /** Звук доиграл. */
    val isHeard: Boolean

    /** Показывает и играет до конца; отмена обрывает. @throws Exception не вышло ни того, ни другого. */
    suspend fun play(volume: Float)
}

/**
 * Рисует карточку и играет звук.
 *
 * @param sound динамик: отсчёты и громкость. @param shortSide короткая сторона кадра эфира, px.
 * @param drawing здесь рисуется карточка, по одной за раз: её не должны ждать ни очередь, ни камера.
 */
internal class DonationPlayer(
    private val overlays: OverlayCompositor,
    private val painter: OverlayPainter,
    private val sound: suspend (samples: ByteArray, volume: Float) -> Unit,
    private val words: suspend () -> DonationWords,
    private val shortSide: () -> Int,
    private val time: TimeSource,
    private val drawing: CoroutineDispatcher,
) {
    private val chime by lazy { chime() }

    /** @param withCard false — картинки в эфире нет: только звук. */
    fun show(donation: CleanDonation, withCard: Boolean): DonationShow = Show(donation, withCard)

    private inner class Show(private val donation: CleanDonation, private val withCard: Boolean) : DonationShow {

        override val durationMs: Long = if (withCard) readingMs(donation.text) else CHIME_MS + AFTER_SOUND_MS
        override var isCardUp = false
            private set
        override var isHeard = false
            private set

        override suspend fun play(volume: Float): Unit = coroutineScope {
            val start = time.markNow()
            val card = CompletableDeferred<Boolean>()
            // звук и карточка друг друга не ждут
            val showing = launch { if (withCard) showCard(card) else card.complete(false) }
            val ringing = async { ring(volume) }
            check(ringing.await() || card.await()) { "нет ни звука, ни карточки" }
            delay(durationMs.milliseconds - start.elapsedNow())
            showing.cancel()
        }

        private suspend fun ring(volume: Float): Boolean = try {
            sound(withContext(drawing) { chime }, volume)
            isHeard = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "звук доната не играет", e)
            false
        }

        private suspend fun showCard(ready: CompletableDeferred<Boolean>) {
            val start = time.markNow()
            val overlay = try {
                val side = shortSide()
                val text = words().let { words ->
                    CardText(donation.name.ifEmpty { words.anonymous }, donation.amount, donation.text, if (donation.isVoice) words.voice else "")
                }
                val picture = withContext(drawing) {
                    val card = DonationCard.of(text, side, painter::measureText)
                    painter.paint(card.width, card.height, card::draw)
                }
                DonationOverlay(picture, side, time.markNow(), durationMs - start.elapsedNow().inWholeMilliseconds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // и нехватка памяти тоже: карточка не повод ронять эфир. Текста ошибки нет: в нём мог бы оказаться текст доната
                Log.w(TAG, "карточка не нарисовалась: ${e::class.simpleName}")
                ready.complete(false)
                return
            }
            overlays.register(overlay, Z)
            isCardUp = true
            ready.complete(true)
            try {
                awaitCancellation()
            } finally {
                overlays.unregister(overlay)
            }
        }
    }

    private companion object {
        const val TAG = "Donations"

        /** Поверх остальных оверлеев, как мемы. */
        const val Z = 10
        const val AFTER_SOUND_MS = 500L
    }
}

/** Пять секунд и ещё время на чтение; дольше пятнадцати карточка надоедает. */
internal fun readingMs(text: String): Long = minOf(5_000L + text.length * 50L, 15_000L)
