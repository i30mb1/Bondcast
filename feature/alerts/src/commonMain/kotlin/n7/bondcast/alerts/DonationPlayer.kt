package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.logging.Log
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayPainter
import n7.bondcast.settings.CardPlace
import n7.bondcast.voice.MAX_SPEECH_MS
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Слова на карточке на языке телефона. @param anonymous зритель не назвался. @param voice донат голосовой. */
public data class DonationWords(val anonymous: String, val voice: String)

/** Один показ доната. */
internal interface DonationShow {
    /** Сколько продлится, насколько это известно сейчас: длину речи узнаём только по ходу. */
    val durationMs: Long

    /** Карточка попала в кадр. */
    val isCardUp: Boolean

    /** Звук доиграл. */
    val isHeard: Boolean

    /** Голос дочитал. */
    val isSpoken: Boolean

    /** Показывает и играет до конца; отмена обрывает. @throws Exception не вышло ни того, ни другого. */
    suspend fun play(volume: Float)
}

/**
 * Рисует карточку, играет перезвон, а за ним голос.
 *
 * @param speeches голос для доната.
 * @param sound динамик: отсчёты и громкость. @param shortSide короткая сторона кадра эфира, px. @param place где в кадре карточка.
 * @param drawing здесь рисуется карточка, по одной за раз: её не должны ждать ни очередь, ни камера.
 */
internal class DonationPlayer(
    private val overlays: OverlayCompositor,
    private val painter: OverlayPainter,
    private val speeches: DonationSpeeches,
    private val sound: suspend (samples: ByteArray, volume: Float) -> Unit,
    private val words: suspend () -> DonationWords,
    private val shortSide: () -> Int,
    private val place: () -> CardPlace,
    private val time: TimeSource,
    private val drawing: CoroutineDispatcher,
) {
    private val chime by lazy { chime() }

    /** @param withCard false — картинки в эфире нет: только звук. @param withChime false — перезвон не нужен: перед этим уже звучал мем. */
    fun show(donation: CleanDonation, withCard: Boolean, withChime: Boolean = true): DonationShow = Show(donation, withCard, withChime)

    /** Сколько продлится показ с голосом, когда о нём ещё ничего не известно. */
    fun guessMs(donation: CleanDonation): Long = maxOf(readingMs(donation.text), CHIME_MS + speechGuessMs(donation) + AFTER_VOICE_MS)

    private inner class Show(private val donation: CleanDonation, private val withCard: Boolean, private val withChime: Boolean) : DonationShow {

        private val chimeMs = if (withChime) CHIME_MS else 0

        /** Без голоса столько всё и длится. */
        private val quietMs = if (withCard) readingMs(donation.text) else chimeMs + AFTER_SOUND_MS
        private val isRead = speeches.of(donation) != null

        /** Когда всё кончится, от начала показа; null — голос готовится или читает, и карточка его ждёт. */
        private val endMs = MutableStateFlow(quietMs.takeUnless { isRead })

        /** А пока прикидываем: от этого зависит, застал ли зритель большую часть, если связь оборвётся. */
        private val guessMs = speechGuessMs(donation) + AFTER_VOICE_MS
        private var expectedMs = chimeMs + guessMs
        override val durationMs: Long get() = endMs.value ?: maxOf(quietMs, expectedMs)
        override var isCardUp = false
            private set
        override var isHeard = false
            private set
        override var isSpoken = false
            private set

        override suspend fun play(volume: Float): Unit = coroutineScope {
            val start = time.markNow()
            val card = CompletableDeferred<Boolean>()
            // звук и карточка друг друга не ждут
            val showing = launch { if (withCard) showCard(start, card) else card.complete(false) }
            if (withChime) {
                isHeard = sounds("звук") { sound(withContext(drawing) { chime }, volume) }
                check(isHeard || card.await()) { "нет ни звука, ни карточки" }
            }
            if (isRead) {
                if (isHeard || !withChime) sounds("голос") { speeches.whileOn { read(start, volume) } }
                endMs.value = maxOf(quietMs, start.elapsedNow().inWholeMilliseconds + AFTER_VOICE_MS)
            }
            delay(durationMs.milliseconds - start.elapsedNow())
            showing.cancel()
        }

        /** Голос обычно готов ещё до конца перезвона. Нет — ждём недолго: карточку уже читают глазами. */
        private suspend fun read(start: TimeMark, volume: Float) {
            expectedMs = start.elapsedNow().inWholeMilliseconds + VOICE_WAITS_MS + guessMs
            val speech = withTimeoutOrNull(VOICE_WAITS_MS) { speeches.of(donation)?.await() } ?: return
            expectedMs = start.elapsedNow().inWholeMilliseconds + speech.size / BYTES_PER_MS + AFTER_VOICE_MS
            sound(speech, volume)
            isSpoken = true
        }

        private suspend fun sounds(what: String, play: suspend () -> Unit): Boolean = try {
            play()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$what у карточки не играет", e)
            false
        }

        private suspend fun showCard(start: TimeMark, ready: CompletableDeferred<Boolean>) {
            val overlay = try {
                val side = shortSide()
                val text = words().let { words ->
                    CardText(donation.name.ifEmpty { words.anonymous }, donation.amount, donation.text, if (donation.isVoice) words.voice else "")
                }
                val picture = withContext(drawing) {
                    val card = DonationCard.of(text, side, painter::measureText)
                    painter.paint(card.width, card.height, card::draw)
                }
                DonationOverlay(picture, side, start, shownMs = start.elapsedNow().inWholeMilliseconds, endMs, place())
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
        const val AFTER_VOICE_MS = 800L

        /** Компьютер, который молчит, и за ним голос телефона успевают. */
        const val VOICE_WAITS_MS = 6_000L

        /** 48 кГц, моно, 16 бит. */
        const val BYTES_PER_MS = 96
    }
}

/** На слух голос произносит знаков пятнадцать в секунду. */
private fun speechGuessMs(donation: CleanDonation): Long =
    minOf((donation.name.length + donation.aloud.length + donation.text.length) * 1_000L / 15, MAX_SPEECH_MS)

/** Пять секунд и ещё время на чтение; дольше пятнадцати карточка надоедает. */
internal fun readingMs(text: String): Long = minOf(5_000L + text.length * 50L, 15_000L)
