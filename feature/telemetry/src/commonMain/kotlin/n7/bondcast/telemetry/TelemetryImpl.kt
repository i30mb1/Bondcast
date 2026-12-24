package n7.bondcast.telemetry

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.home.HomeServer
import n7.bondcast.logging.Log
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.TelemetryStatus
import n7.bondcast.stream.StreamLimits
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.StreamSecond
import n7.bondcast.stream.VideoSize
import n7.bondcast.thermal.ThermalMonitor
import n7.bondcast.thermal.ThermalState
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Запись файла эфира и решение, кому и когда его отправлять; сама отправка — [TelemetrySender].
 *
 * Вся работа — на одном потоке: события эфира, файлы и отправка делят состояние без
 * блокировок. Контроллер эфира только кладёт событие в очередь и никогда не ждёт.
 */
internal class TelemetryImpl(
    settings: Flow<StreamSettings>,
    private val files: TelemetryFiles,
    private val api: TelemetryApi,
    private val app: AppInfo,
    private val thermal: ThermalMonitor,
    private val power: PowerMonitor,
    private val cellular: CellularMonitor,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    context: CoroutineContext = SupervisorJob() + Dispatchers.Default.limitedParallelism(1),
) : Telemetry {

    private data class Config(val enabled: Boolean, val password: String, val address: TelemetryAddress?, val home: HomeServer?)

    /** Идущий сеанс. Помним его и при выключенной записи: включить её могут посреди эфира. */
    private class Session(val settings: StreamSettings) {
        val cleaner = TextCleaner(settings)
        val links = LinkWatcher()
        var phase: StreamPhase? = null
        var latencyMs = settings.latencyMs
    }

    /** [round] различает одинаковые цели: новый эфир и удачная проверка начинают отправку заново, без паузы повторов. */
    private data class Target(val server: TelemetryServer, val live: Boolean, val round: Int)

    private val scope = CoroutineScope(context + CoroutineExceptionHandler { _, e -> Log.w(TAG, "сбой: $e") })

    // диск встал намертво — теряем строки, а не память
    private val events = Channel<() -> Unit>(QUEUE)

    private var config = Config(enabled = false, password = "", address = null, home = null)
    private var session: Session? = null
    private var heat: ThermalState? = null
    private var charge: PowerState? = null
    private var generation: CellularGeneration? = null
    private var sensors: Job? = null
    private var round = 0

    private val gate = SendGate()
    private val sender = TelemetrySender(files, api, gate, onChange = ::updateStatus)
    private val target = MutableStateFlow<Target?>(null)

    private val _status = MutableStateFlow(TelemetryStatus())
    override val status: StateFlow<TelemetryStatus> = _status.asStateFlow()

    init {
        scope.launch {
            files.load()
            launch { for (event in events) quietly(event) }
            launch {
                settings
                    .map { Config(it.telemetryEnabled, it.telemetryPassword, it.telemetryAddress, it.homeServer) }
                    .distinctUntilChanged()
                    .collect { new -> quietly { apply(new) } }
            }
            launch {
                // Latest: начался эфир, выключили или сменили пароль — начатый запрос обрывается сразу
                target.collectLatest { to -> if (to != null) sender.run(to.server, to.live) }
            }
        }
    }

    // --- Контроллер эфира: зовут из любого потока ---

    override fun onSessionStart(settings: StreamSettings): Unit = post {
        closeFile()
        session = Session(settings)
        round++
        openFile()
        updateTarget()
    }

    override fun onPhase(phase: StreamPhase) {
        val t = now()
        post {
            val session = session ?: return@post
            session.phase = phase
            if (phase is StreamPhase.Live) gate.onConnected()
            write(phaseLine(t, phase, session.cleaner))
        }
    }

    override fun onSecond(second: StreamSecond) {
        val t = now()
        post {
            val session = session ?: return@post
            gate.onSecond(second, session.latencyMs)
            write(secondLine(t, session.phase ?: StreamPhase.Connecting, second, heat, charge, generation))
        }
    }

    override fun onLinks(links: List<LinkInfo>) {
        val t = now()
        post { session?.links?.update(links)?.forEach { write(linkLine(t, it)) } }
    }

    override fun onBitrate(fromKbps: Int, toKbps: Int, reason: String) {
        val t = now()
        post {
            gate.onBitrate(fromKbps, toKbps)
            write(bitrateLine(t, fromKbps, toKbps, reason))
        }
    }

    override fun onVideoSize(from: VideoSize, to: VideoSize, reason: String) {
        val t = now()
        post { write(resizeLine(t, from, to, reason)) }
    }

    override fun onLimits(limits: StreamLimits) {
        val t = now()
        post {
            session?.latencyMs = limits.latencyMs
            write(limitsLine(t, limits))
        }
    }

    override fun onSessionEnd() {
        val t = now()
        post {
            quietly { write(endLine(t)) }
            session = null
            round++
            closeFile()
            updateTarget()
        }
    }

    private fun post(event: () -> Unit) {
        events.trySend(event)
    }

    // --- Экран настроек ---

    override suspend fun check(settings: StreamSettings): TelemetryCheck {
        val address = settings.telemetryAddress ?: return TelemetryCheck.NO_ANSWER
        if (settings.telemetryPassword.isEmpty()) return TelemetryCheck.WRONG_PASSWORD
        val answer = api.ping(TelemetryServer(address, settings.telemetryPassword, settings.homeServer))
        if (answer == TelemetryCheck.OK) {
            post {
                round++
                updateTarget()
            }
        }
        return answer
    }

    // --- Дальше всё на одном потоке ---

    private inline fun quietly(block: () -> Unit) {
        runCatching(block).onFailure { Log.w(TAG, "запись: $it") }
    }

    private fun apply(new: Config) {
        config = new
        sender.forgetRefusal()
        if (new.enabled) openFile() else closeFile()
        updateTarget()
    }

    private fun openFile() {
        val session = session ?: return
        if (!config.enabled || files.current != null || session.settings.telemetryAddress == null) return
        val t = now()
        files.begin(sessionId(t))
        sensors = scope.launch {
            launch {
                thermal.states().collect { state ->
                    val before = heat
                    heat = state
                    if (before != null && before.status != state.status) quietly { write(heatLine(now(), state.status)) }
                }
            }
            launch { power.states().collect { charge = it } }
            launch { cellular.generations().collect { generation = it } }
        }
        write(metaLine(t, app, session.settings))
        session.phase?.let { write(phaseLine(t, it, session.cleaner)) }
    }

    private fun closeFile() {
        sensors?.cancel()
        sensors = null
        heat = null
        charge = null
        generation = null
        files.end()
    }

    private fun write(line: String) {
        if (files.current == null) return
        files.append(line)
        updateStatus()
    }

    private fun updateTarget() {
        // в эфире — на сервер этого эфира, даже если адрес в настройках уже сменили
        val running = session
        val address = if (running != null) running.settings.telemetryAddress else config.address
        val home = if (running != null) running.settings.homeServer else config.home
        target.value = if (config.enabled && config.password.isNotEmpty() && address != null) {
            Target(TelemetryServer(address, config.password, home), live = running != null, round)
        } else {
            null
        }
        updateStatus()
    }

    private fun updateStatus() {
        _status.value = TelemetryStatus(files.pendingBytes, sender.delivered, wrongPassword = sender.refused != null)
    }

    private companion object {
        const val TAG = "Telemetry"

        /** Минут десять эфира: столько событий переживёт заминка диска. */
        const val QUEUE = 4096
    }
}

/** Дата впереди: файлы сортируются по имени, а на сервере их читает человек. */
internal fun sessionId(t: Long, random: Random = Random): String {
    val digits = Instant.fromEpochMilliseconds(t).toString().take(19).filter(Char::isDigit)
    val tail = (1..6).map { "abcdefghijklmnopqrstuvwxyz0123456789".random(random) }.joinToString("")
    return "${digits.take(8)}-${digits.drop(8)}-$tail"
}
