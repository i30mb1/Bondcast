package n7.bondcast.memes

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Долгий опрос панели через свой сервер. Рассказ [T] уходит с каждым вопросом: поменялся — вопрос задаём заново.
 *
 * @param server куда спрашивать; null — незачем: приложение не на экране и эфира нет либо нет своего сервера.
 * @param results итоги команд, о которых панель ещё не знает. @param ask null — панель не ответила.
 * @param heard ответ на этот рассказ с этими итогами; следующий вопрос — когда закончит, пауза на его совести, см. [BREATH].
 * @param settle сколько ждать новых перемен, прежде чем рассказать об этих.
 */
public class PanelLink<T, R : Any>(
    private val server: Flow<MemeServer?>,
    private val told: StateFlow<T>,
    private val results: StateFlow<List<JsonObject>>,
    private val ask: suspend (MemeServer, T, List<JsonObject>) -> R?,
    private val heard: suspend (T, List<JsonObject>, R) -> Unit,
    private val settle: (T) -> Duration,
    private val time: TimeSource,
) {
    public suspend fun run(): Unit = server.distinctUntilChanged().collectLatest { if (it != null) keepAsking(it) }

    private suspend fun keepAsking(server: MemeServer) {
        var failures = 0
        var answeredAt = time.markNow()
        while (true) {
            val sent = told.value
            val done = results.value
            val answer = askUnlessNews(server, sent, done, mayInterrupt = answeredAt.elapsedNow() < PATIENCE) ?: continue
            if (answer.reply != null) {
                failures = 0
                answeredAt = time.markNow()
                heard(sent, done, answer.reply)
            } else {
                delay(min(MAX_PAUSE_MS, FIRST_PAUSE_MS shl min(failures++, SHIFT_CAP)).milliseconds)
                // молчащей панели нечего обещать: терпение отсчитываем заново
                answeredAt = time.markNow()
            }
        }
    }

    private class Answer<R>(val reply: R?)

    /** null — вопрос устарел раньше, чем на него ответили. */
    private suspend fun askUnlessNews(server: MemeServer, sent: T, done: List<JsonObject>, mayInterrupt: Boolean): Answer<R>? = coroutineScope {
        val answer = async { Answer(ask(server, sent, done)) }
        val news = async { awaitNews(sent, done, mayInterrupt) }
        select<Answer<R>?> {
            answer.onAwait { it }
            news.onAwait { null }
        }.also { coroutineContext.cancelChildren() }
    }

    private suspend fun awaitNews(sent: T, done: List<JsonObject>, mayInterrupt: Boolean) = coroutineScope {
        val result = async { results.first { all -> all.any { it !in done } } }
        val story = async {
            told.first { it != sent }
            // заказы сыплются каждую секунду — ответа панели тогда не дождались бы никогда, а в нём сыгранное другими
            if (!mayInterrupt) awaitCancellation()
            // перемены идут пачкой: пришёл заказ, сыграл
            delay(settle(told.value))
        }
        select {
            result.onAwait { }
            story.onAwait { }
        }
        coroutineContext.cancelChildren()
    }

    public companion object {
        /** Пауза между ответом и следующим вопросом. */
        public val BREATH: Duration = 300.milliseconds

        private val PATIENCE = 1.minutes
        private const val FIRST_PAUSE_MS = 2_000L
        private const val MAX_PAUSE_MS = 60_000L
        private const val SHIFT_CAP = 5
    }
}
