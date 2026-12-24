package n7.bondcast.obs

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import n7.bondcast.home.HomeRoute
import n7.bondcast.logging.Log
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.usesObs
import n7.bondcast.settings.usesObsServer
import kotlin.concurrent.Volatile
import kotlin.math.min
import kotlin.time.TimeSource

/**
 * Пульт OBS: держит соединение, пока открыта панель, крутит реконнект с backoff
 * (как StreamController) и раздаёт состояние сцен/стрима/записи/статистики.
 *
 * Путей два: через свой сервер ([ObsServerSession], настраивать нечего) и напрямую по WebSocket ([ObsClient]) — для тех, у кого
 * OBS отдельно от сервера.
 */
public class ObsController(
    private val settingsRepository: SettingsRepository,
    private val homeRoute: HomeRoute,
) {
    private val route = ObsRoute(homeRoute)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ленивый: HTTP-клиент не нужен, пока панель ни разу не открывали
    private var httpCreated = false
    private val http by lazy {
        httpCreated = true
        HttpClient {
            // полумёртвый Wi-Fi всплывёт обрывом сокета, а не вечным ожиданием
            install(WebSockets) { pingIntervalMillis = 15_000 }
        }
    }

    private var serverHttpCreated = false
    private val serverHttp by lazy {
        serverHttpCreated = true
        HttpClient { obsServerDefaults() }
    }

    private val _phase = MutableStateFlow<ObsPhase>(ObsPhase.Disconnected)
    val phase: StateFlow<ObsPhase> = _phase.asStateFlow()

    private val _scenes = MutableStateFlow<List<String>>(emptyList())
    val scenes: StateFlow<List<String>> = _scenes.asStateFlow()

    private val _currentScene = MutableStateFlow<String?>(null)
    val currentScene: StateFlow<String?> = _currentScene.asStateFlow()

    private val _streamStatus = MutableStateFlow<ObsStreamStatus?>(null)
    val streamStatus: StateFlow<ObsStreamStatus?> = _streamStatus.asStateFlow()

    private val _recordStatus = MutableStateFlow<ObsRecordStatus?>(null)
    val recordStatus: StateFlow<ObsRecordStatus?> = _recordStatus.asStateFlow()

    private val _stats = MutableStateFlow<ObsStats?>(null)
    val stats: StateFlow<ObsStats?> = _stats.asStateFlow()

    private val _notice = MutableStateFlow<ObsNotice?>(null)
    val notice: StateFlow<ObsNotice?> = _notice.asStateFlow()

    private var windowJob: Job? = null

    @Volatile
    private var client: ObsClient? = null

    @Volatile
    private var serverSession: ObsServerSession? = null

    private val window = ObsWindow(session = { runSession() }, orders = { serverSession?.orders })

    /** Панель открыта — соединяемся, закрыта — доделываем нажатое и отпускаем OBS. Идемпотентно. */
    fun setPanelVisible(visible: Boolean) {
        window.show(visible)
        if (visible && windowJob == null) windowJob = scope.launch { window.run() }
    }

    fun selectScene(name: String) {
        // оптимистично: событие CurrentProgramSceneChanged подтвердит или поправит
        _currentScene.value = name
        val server = serverSession ?: return send("SetCurrentProgramScene", buildJsonObject { put("sceneName", name) })
        server.send(ObsCommand.Scene(name))
    }

    fun toggleStream() {
        val on = _streamStatus.value?.active != true
        val server = serverSession ?: return send(if (on) "StartStream" else "StopStream")
        server.send(ObsCommand.Stream(on))
    }

    fun toggleRecord() {
        val on = _recordStatus.value?.active != true
        val server = serverSession ?: return send(if (on) "StartRecord" else "StopRecord")
        server.send(ObsCommand.Record(on))
    }

    fun close() {
        scope.cancel()
        if (httpCreated) http.close()
        if (serverHttpCreated) serverHttp.close()
    }

    private fun send(type: String, data: JsonObject? = null) {
        val current = client ?: return
        scope.launch {
            runCatching { current.request(type, data) }
                .onFailure { Log.w(TAG, "$type не прошёл: $it") }
        }
    }

    private suspend fun runSession() = coroutineScope {
        var attempt = 0
        try {
            while (currentCoroutineContext().isActive) {
                val settings = settingsRepository.settings.first()
                setPhase(ObsPhase.Connecting)
                if (settings.usesObsServer) {
                    runThroughServer()
                    continue
                }
                val host = if (settings.usesObs) route.hostFor(settings) else ""
                if (host.isBlank()) {
                    setPhase(ObsPhase.Disconnected)
                    return@coroutineScope
                }
                val session = ObsClient(http, this, host, settings.obsPort, settings.obsPassword)
                var failure: Throwable? = null
                try {
                    session.connect()
                    client = session
                    attempt = 0
                    setPhase(ObsPhase.Connected)
                    coroutineScope {
                        val watcher = launch { watchEvents(session) }
                        val poller = launch { pollStatus(session) }
                        val settingsWatcher = launch {
                            settingsRepository.settings
                                .map { Triple(it.obsHost, it.obsPort, it.obsPassword) }
                                .distinctUntilChanged()
                                .drop(1)
                                .first()
                            Log.i(TAG, "настройки OBS сменились — пересоединяемся")
                            session.close()
                        }
                        failure = session.closed.await()
                        watcher.cancel()
                        poller.cancel()
                        settingsWatcher.cancel()
                    }
                    if (failure is ObsAuthException) throw failure
                } catch (auth: ObsAuthException) {
                    Log.w(TAG, "аутентификация не прошла: ${auth.message}")
                    setPhase(ObsPhase.AuthFailed)
                    return@coroutineScope
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (e: Exception) {
                    failure = e
                    Log.w(TAG, "подключение к OBS не удалось: $e")
                } finally {
                    client = null
                    session.close()
                    resetData()
                }
                route.failed()
                attempt++
                val backoffSeconds = min(30, 1 shl min(attempt, 5))
                setPhase(ObsPhase.Retrying(attempt, failure?.message))
                delay(backoffSeconds * 1_000L)
            }
        } finally {
            withContext(NonCancellable) {
                client = null
                resetData()
                setPhase(ObsPhase.Disconnected)
            }
        }
    }

    private suspend fun runThroughServer() {
        val session = ObsServerSession(
            ObsServerWithLogging(ObsServerImpl(serverHttp)),
            homeRoute,
            settings = { settingsRepository.settings.first() },
            show = { phase, picture ->
                _scenes.value = picture?.scenes.orEmpty()
                _currentScene.value = picture?.scene
                _streamStatus.value = picture?.stream
                _recordStatus.value = picture?.record
                _stats.value = picture?.stats
                if (_phase.value != phase) setPhase(phase)
            },
            tell = { _notice.value = it },
        )
        serverSession = session
        try {
            session.run()
        } finally {
            serverSession = null
            resetData()
        }
    }

    private suspend fun watchEvents(session: ObsClient) {
        session.events.collect { (type, data) ->
            when (type) {
                "CurrentProgramSceneChanged" -> _currentScene.value = eventSceneName(data)

                // в payload нет текущей сцены — перечитываем список целиком
                "SceneListChanged" -> runCatching {
                    val (scenes, current) = parseSceneList(session.request("GetSceneList"))
                    _scenes.value = scenes
                    if (current != null) _currentScene.value = current
                }

                "StreamStateChanged" -> {
                    val active = eventOutputActive(data)
                    _streamStatus.value = ObsStreamStatus(active, _streamStatus.value?.timecode ?: "00:00:00", null)
                }

                "RecordStateChanged" -> {
                    val active = eventOutputActive(data)
                    _recordStatus.value = ObsRecordStatus(active, _recordStatus.value?.timecode ?: "00:00:00")
                }
            }
        }
    }

    private suspend fun pollStatus(session: ObsClient) {
        val (scenes, current) = parseSceneList(session.request("GetSceneList"))
        _scenes.value = scenes
        _currentScene.value = current
        var prevBytes: Long? = null
        var prevAtMs = 0L
        val clock = TimeSource.Monotonic.markNow()
        while (currentCoroutineContext().isActive) {
            runCatching {
                val stats = parseStats(session.request("GetStats"))
                val stream = parseStreamStatus(session.request("GetStreamStatus"))
                val record = parseRecordStatus(session.request("GetRecordStatus"))
                val now = clock.elapsedNow().inWholeMilliseconds
                // байты * 8 / мс = кбит/с
                val kbps = prevBytes
                    ?.takeIf { stream.active && now > prevAtMs }
                    ?.let { prev -> (((stream.outputBytes - prev) * 8) / (now - prevAtMs)).toInt().coerceAtLeast(0) }
                _stats.value = stats
                _streamStatus.value = ObsStreamStatus(stream.active, stream.timecode, kbps)
                _recordStatus.value = record
                prevBytes = stream.outputBytes
                prevAtMs = now
            }.onFailure {
                if (it is CancellationException) throw it
                // обрыв разбудит runSession через closed.await(); здесь просто не спамим
                Log.w(TAG, "опрос статуса не прошёл: $it")
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    private fun setPhase(phase: ObsPhase) {
        Log.i(TAG, "фаза → $phase")
        _phase.value = phase
    }

    private fun resetData() {
        _scenes.value = emptyList()
        _currentScene.value = null
        _streamStatus.value = null
        _recordStatus.value = null
        _stats.value = null
        _notice.value = null
    }

    private companion object {
        const val TAG = "ObsControl"
        const val POLL_INTERVAL_MS = 2_000L
    }
}
