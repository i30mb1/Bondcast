package n7.bondcast.telemetry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import n7.bondcast.logging.Log
import kotlin.math.max
import kotlin.math.min

/**
 * Довозит файлы эфиров до сервера. Источник правды о том, что дошло, — ответ сервера, поэтому
 * оборванный запрос, перезапуск приложения и смена сервера лечатся одинаково: продолжаем с места,
 * которое он назвал.
 */
internal class TelemetrySender(
    private val files: TelemetryFiles,
    private val api: TelemetryApi,
    private val gate: SendGate,
    private val onChange: () -> Unit,
) {
    private enum class Step {
        SENT,

        /** Целых строк для отправки нет. */
        DONE,
        LATER,

        /** Сервер не берёт этот файл ни целиком, ни по частям. */
        REFUSED,
        WRONG_PASSWORD,
    }

    /** Что-нибудь дошло с запуска приложения. */
    var delivered = false
        private set

    /** Кому пароль не подошёл: туда не шлём, пока не сменят настройки. */
    var refused: TelemetryServer? = null
        private set

    fun forgetRefusal() {
        refused = null
    }

    /** Работает, пока есть что отправлять. Отмена обрывает и начатый запрос. */
    suspend fun run(server: TelemetryServer, live: Boolean) {
        if (server == refused) return
        try {
            if (live) sendLive(server) else sendFinished(server)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // диск или что-то неожиданное: продолжим после следующего эфира или смены настроек
            Log.w("Telemetry", "отправка остановлена: $e")
        }
    }

    /** Эфир идёт: понемногу и только его файл, старые подождут. */
    private suspend fun sendLive(server: TelemetryServer) {
        var pause = LIVE_EVERY_MS
        while (true) {
            delay(pause)
            val budget = gate.budget()
            val file = files.current
            if (budget == 0 || file == null) continue
            when (send(server, file, budget, LIVE_TIMEOUT_MS)) {
                Step.SENT, Step.DONE -> pause = LIVE_EVERY_MS
                Step.LATER -> pause = min(pause * 2, LIVE_MAX_PAUSE_MS)
                Step.REFUSED, Step.WRONG_PASSWORD -> return
            }
        }
    }

    /** Эфира нет: досылаем всё, что осталось, целиком. */
    private suspend fun sendFinished(server: TelemetryServer) {
        var pause = FIRST_PAUSE_MS
        var limit = MAX_CHUNK
        val skipped = HashSet<String>()
        while (true) {
            val file = files.finished.firstOrNull { it.id !in skipped } ?: return
            when (send(server, file, limit, TIMEOUT_MS)) {
                Step.SENT -> {
                    pause = FIRST_PAUSE_MS
                    limit = min(limit * 2, MAX_CHUNK)
                }
                Step.DONE -> {
                    files.delete(file)
                    onChange()
                }
                Step.LATER -> {
                    delay(pause)
                    pause = min(pause * 2, MAX_PAUSE_MS)
                    // на слабой сети большой кусок не успевает до таймаута
                    limit = max(limit / 4, MIN_CHUNK)
                }
                // останется на телефоне до следующего запуска, другим файлам не мешает
                Step.REFUSED -> skipped += file.id
                Step.WRONG_PASSWORD -> return
            }
        }
    }

    private suspend fun send(server: TelemetryServer, file: TelemetryFile, maxBytes: Int, timeoutMs: Long): Step {
        // сколько уже на сервере, не знаем — спрашиваем первыми строками, а не четвертью мегабайта
        var limit = if (file.sentKnown) maxBytes else min(maxBytes, PROBE_BYTES)
        var moved = false
        while (true) {
            val offset = file.sent
            val body = files.chunk(file, limit)
                // не поместилась одна строка или её оборвало вместе с приложением
                ?: return if (file.size - offset <= limit || file === files.current) Step.DONE else Step.REFUSED
            val result = api.send(server, file.id, offset, body, timeoutMs)
            when (result) {
                is SendResult.Received -> {
                    file.sent = result.size
                    file.sentKnown = true
                    delivered = delivered || result.matched
                    onChange()
                    if (result.size == offset) return Step.LATER
                    // место не совпало — один раз продолжаем с того, которое назвал сервер
                    if (result.matched || file === files.current) return Step.SENT
                    if (moved) return Step.LATER
                    moved = true
                }
                SendResult.Refused -> {
                    if (body.size <= MIN_REFUSED_BYTES) return Step.REFUSED
                    limit = body.size / 2
                }
                SendResult.WrongPassword -> {
                    refused = server
                    onChange()
                    return Step.WRONG_PASSWORD
                }
                SendResult.Failed -> return Step.LATER
            }
        }
    }

    private companion object {
        const val LIVE_EVERY_MS = 5_000L
        const val LIVE_MAX_PAUSE_MS = 120_000L
        const val LIVE_TIMEOUT_MS = 8_000L

        const val FIRST_PAUSE_MS = 5_000L
        const val MAX_PAUSE_MS = 600_000L
        const val TIMEOUT_MS = 30_000L
        const val MAX_CHUNK = 256 * 1024
        const val MIN_CHUNK = 16 * 1024
        const val PROBE_BYTES = 4 * 1024
        const val MIN_REFUSED_BYTES = 2 * 1024
    }
}
