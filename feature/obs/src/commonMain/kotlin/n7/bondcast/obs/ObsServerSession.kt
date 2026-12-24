package n7.bondcast.obs

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.usesObsServer
import kotlin.time.TimeSource

/** Что показывает пульт: всё разом, потому что сервер так и отвечает. */
internal class ObsPicture(
    val scenes: List<String>,
    val scene: String?,
    val stream: ObsStreamStatus,
    val record: ObsRecordStatus,
    val stats: ObsStats,
)

/**
 * Пульт через свой сервер, пока открыто окно: раз в пару секунд спрашивает, что в OBS, и передаёт команды. Просьбы идут строго
 * по одной, иначе опоздавший ответ «эфир не идёт» перекрыл бы свежий.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ObsServerSession(
    private val server: ObsServer,
    private val route: HomeRoute,
    private val settings: suspend () -> StreamSettings,
    private val show: (ObsPhase, ObsPicture?) -> Unit,
    private val tell: (ObsNotice?) -> Unit,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val commands = Channel<ObsCommand>(Channel.UNLIMITED)
    private val speed = StreamSpeed()
    private var ticket = ""
    private var misses = 0

    /** Последняя просьба, про которую сказали «не вышло». */
    private var unmet: ObsCommand? = null

    private val _orders = MutableStateFlow(0)

    /** Сколько нажатого ещё не выполнено. */
    val orders: StateFlow<Int> = _orders

    fun send(command: ObsCommand) {
        // сразу, а не когда дойдёт очередь: пока идёт опрос, нажатие выглядело бы незамеченным
        tell(ObsNotice.WORKING)
        _orders.update { it + 1 }
        commands.trySend(command)
    }

    /** До отмены или пока в настройках не выберут другой путь к OBS. */
    suspend fun run() {
        try {
            serve()
        } finally {
            _orders.value = 0
        }
    }

    private suspend fun serve() {
        var next: ObsCommand = ObsCommand.Look
        while (true) {
            val now = settings()
            if (!now.usesObsServer) return
            val command = next
            val reply = if (command == ObsCommand.Look) askOnce(now, command) else order(now, command)
            val ready = apply(reply)
            if (command != ObsCommand.Look) _orders.update { it - 1 }
            val pause = when {
                // тут ждать нечего, нужен человек. А частые просьбы с чужим паролем сервер перестал бы и слушать
                reply == ObsReply.WrongPassword || reply == ObsReply.OldServer -> SELDOM_MS
                command == ObsCommand.Look && ready -> LOOK_EVERY_MS
                else -> SOON_MS
            }
            next = withTimeoutOrNull(pause) { commands.receive() } ?: ObsCommand.Look
        }
    }

    /**
     * Просьба человека: на ходу запрос легко теряется, и тогда «Стоп эфир» молча не сработал бы. Повторять безопасно — просим не
     * «переключить», а «пусть будет так». Через [KEEP_TRYING_MS] сдаёмся и говорим: дальше команда застала бы врасплох.
     */
    private suspend fun order(now: StreamSettings, command: ObsCommand): ObsReply {
        val start = time.markNow()
        var reply = ask(now, command)
        while (reply is ObsReply.Silent && start.elapsedNow().inWholeMilliseconds < KEEP_TRYING_MS) {
            // передумал или нажал другое — прежнее уже не нужно
            if (!commands.isEmpty) break
            delay(SOON_MS)
            reply = ask(now, command)
        }
        val seen = reply as? ObsReply.Seen
        val notice = when {
            seen == null || seen.isStale || troubleOf(seen.data.optString("state")) != null -> ObsNotice.LOST
            seen.data.contains("failed") -> ObsNotice.NOT_DONE
            else -> null
        }
        unmet = command.takeIf { notice != null }
        // в очереди уже следующая просьба, «Выполняю…» теперь про неё
        if (commands.isEmpty) tell(notice)
        return reply
    }

    private suspend fun ask(now: StreamSettings, command: ObsCommand): ObsReply {
        val reply = askOnce(now, command)
        // билет устарел, пока телефон лежал в кармане: команду сервер не выполнял, повторяем с новым
        if (reply !is ObsReply.Seen || !reply.isStale) return reply
        keepTicket(reply)
        return askOnce(now, command)
    }

    private suspend fun askOnce(now: StreamSettings, command: ObsCommand): ObsReply {
        val outside = now.telemetryAddress ?: return ObsReply.Silent("нет адреса")
        val home = now.homeServer
        val host = home?.let { route.hostFor(it) }
        val address = if (home != null && host != null) TelemetryAddress(host, home.homePort) else outside
        return server.ask(address, now.telemetryPassword, command, ticket).also {
            // не ответил — в следующий раз выбираем адрес заново: человек мог выйти из дома
            if (it is ObsReply.Silent && home != null) route.failed(host)
        }
    }

    /** true — OBS на связи. */
    private fun apply(reply: ObsReply): Boolean {
        misses = if (reply is ObsReply.Silent) misses + 1 else 0
        when (reply) {
            // одна потерянная просьба на ходу — ещё не беда
            is ObsReply.Silent -> if (misses >= MISSES_TO_TELL) show(ObsPhase.NotReady(ObsTrouble.SERVER_SILENT), null)
            ObsReply.WrongPassword -> show(ObsPhase.NotReady(ObsTrouble.WRONG_PASSWORD), null)
            ObsReply.OldServer -> show(ObsPhase.NotReady(ObsTrouble.OLD_SERVER), null)
            is ObsReply.Seen -> {
                keepTicket(reply)
                val trouble = troubleOf(reply.data.optString("state"))
                if (trouble != null) {
                    show(ObsPhase.NotReady(trouble), null)
                    return false
                }
                // пока ехал ответ, человек нажал что-то ещё: старая картинка вернула бы выделение на прежнюю сцену
                if (!commands.isEmpty) return true
                val seen = picture(reply.data)
                show(ObsPhase.Connected, seen)
                forgiveIfDone(seen)
                return true
            }
        }
        return false
    }

    /** Команда всё-таки сработала, а потерялся только ответ: совет «нажми ещё раз» теперь сделал бы обратное. */
    private fun forgiveIfDone(seen: ObsPicture) {
        val done = when (val wish = unmet) {
            is ObsCommand.Scene -> seen.scene == wish.name
            is ObsCommand.Stream -> seen.stream.active == wish.on
            is ObsCommand.Record -> seen.record.active == wish.on
            ObsCommand.Look, null -> false
        }
        if (!done) return
        unmet = null
        tell(null)
    }

    private val ObsReply.Seen.isStale: Boolean get() = data.contains("stale")

    private fun keepTicket(reply: ObsReply.Seen) {
        ticket = reply.data.optString("ticket")
    }

    private fun troubleOf(state: String): ObsTrouble? = when (state) {
        "ready" -> null
        "closed" -> ObsTrouble.OBS_CLOSED
        "disabled", "password" -> ObsTrouble.NOT_LINKED
        "panel" -> ObsTrouble.SERVER_SILENT
        else -> ObsTrouble.OBS_SILENT
    }

    private fun picture(data: JsonObject): ObsPicture {
        val stream = data.obj("stream")
        val record = data.obj("record")
        val stats = data.obj("stats")
        val streaming = stream.bool("on")
        return ObsPicture(
            scenes = data.array("scenes").strings(),
            scene = data.optString("scene").ifEmpty { null },
            stream = ObsStreamStatus(streaming, stream.optString("time", "00:00:00"), speed.next(streaming, stream.optLong("bytes"), time)),
            record = ObsRecordStatus(record.bool("on"), record.optString("time", "00:00:00")),
            stats = ObsStats(
                cpuUsage = stats.double("cpu"),
                activeFps = stats.double("fps"),
                renderSkippedFrames = stats.optLong("lagged"),
                renderTotalFrames = stats.optLong("rendered"),
                outputSkippedFrames = stats.optLong("dropped"),
                outputTotalFrames = stats.optLong("sent"),
            ),
        )
    }

    private companion object {
        const val LOOK_EVERY_MS = 2_000L

        /** После команды и при неполадке спрашиваем чаще: человек смотрит и ждёт. */
        const val SOON_MS = 1_000L
        const val SELDOM_MS = 5_000L
        const val KEEP_TRYING_MS = 15_000L
        const val MISSES_TO_TELL = 2
    }
}
