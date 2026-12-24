package n7.bondcast.rewards

import kotlinx.coroutines.CoroutineDispatcher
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import n7.bondcast.memes.MemeServer
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Долгий опрос панели. Рассказ о наградах и заказах уходит с каждым вопросом: поменялся — вопрос задаём заново.
 *
 * @param server куда спрашивать; null — незачем: приложение не на экране и эфира нет либо нет своего сервера.
 * @param heard панель ответила на этот рассказ.
 */
internal class PanelLink(
    private val talk: PanelTalk,
    private val server: Flow<MemeServer?>,
    private val told: StateFlow<Told>,
    private val commands: PanelCommands,
    private val io: CoroutineDispatcher,
    private val heard: (Told, PanelReply.Ready) -> Unit,
    private val time: TimeSource,
) {
    suspend fun run() = server.distinctUntilChanged().collectLatest { if (it != null) keepAsking(it) }

    private suspend fun keepAsking(server: MemeServer) {
        var failures = 0
        var answeredAt = time.markNow()
        while (true) {
            val sent = told.value
            val results = commands.results.value
            val mayInterrupt = answeredAt.elapsedNow() < PATIENCE
            when (val reply = ask(server, sent, results, mayInterrupt)) {
                null -> Unit
                is PanelReply.Ready -> {
                    failures = 0
                    answeredAt = time.markNow()
                    commands.delivered(results)
                    commands.accept(reply.commands)
                    heard(sent, reply)
                    // команду панель повторяет, пока нет результата: спрашивать, пока она выполняется, незачем
                    if (commands.isBusy) withTimeoutOrNull(BUSY) { commands.results.first { it.isNotEmpty() } } else delay(BREATH)
                }
                is PanelReply.Trouble -> {
                    delay(min(MAX_PAUSE_MS, FIRST_PAUSE_MS shl min(failures++, SHIFT_CAP)).milliseconds)
                    // молчащей панели нечего обещать: терпение отсчитываем заново
                    answeredAt = time.markNow()
                }
            }
        }
    }

    /** null — вопрос устарел раньше, чем на него ответили. */
    private suspend fun ask(server: MemeServer, sent: Told, results: List<JsonObject>, mayInterrupt: Boolean): PanelReply? = coroutineScope {
        val answer = async { withContext(io) { talk.tell(server, sent, results) } }
        val news = async { awaitNews(sent, results, mayInterrupt) }
        select<PanelReply?> {
            answer.onAwait { it }
            news.onAwait { null }
        }.also { coroutineContext.cancelChildren() }
    }

    private suspend fun awaitNews(sent: Told, results: List<JsonObject>, mayInterrupt: Boolean) = coroutineScope {
        val result = async { commands.results.first { all -> all.any { it !in results } } }
        val story = async {
            told.first { it != sent }
            // заказы сыплются каждую секунду — ответа панели тогда не дождались бы никогда, а в нём сыгранное другими
            if (!mayInterrupt) awaitCancellation()
            // перемены идут пачкой: пришёл заказ, сыграл. Во время эфира сеть нужна ему
            delay(if (told.value.air) SETTLE_ON_AIR else SETTLE)
        }
        select {
            result.onAwait { }
            story.onAwait { }
        }
        coroutineContext.cancelChildren()
    }

    private companion object {
        val PATIENCE = 1.minutes
        val SETTLE = 1.seconds
        val SETTLE_ON_AIR = 5.seconds
        val BUSY = 2.seconds
        val BREATH = 300.milliseconds
        const val FIRST_PAUSE_MS = 2_000L
        const val MAX_PAUSE_MS = 60_000L
        const val SHIFT_CAP = 5
    }
}
