package n7.bondcast.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import n7.bondcast.bonding.LinkInfo
import n7.srtla.scheduler.Transport
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Записка и когда она появилась: экран мог в это время быть закрыт, и показывать старое ему незачем. */
public class ShownNotice(public val notice: NetworkNotice, public val at: TimeMark)

/**
 * Что сказать о сетях, пока окно «Связь» закрыто: цвет значка и короткие записки.
 *
 * Живёт у приложения, а не у экрана: иначе поворот или поход в настройки повторял бы записки заново. Раз в секунду смотрит
 * на то, что эфир и так уже посчитал, и будит экран, только когда вывод изменился. Без эфира не работает вовсе.
 */
public class LinkWatch internal constructor(
    phase: StateFlow<StreamPhase>,
    links: StateFlow<List<LinkInfo>>,
    load: (WeakLink) -> Boolean,
    confirmed: () -> Long?,
    scope: CoroutineScope,
    time: TimeSource,
    /** Битрейт видео, который тянет сеть; 0 — картинка стоит, чтобы дошёл голос; null — замеров нет. */
    videoKbps: () -> Int? = { null },
) {
    public constructor(
        controller: StreamController,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ) : this(
        controller.phase,
        controller.links,
        { it.update(controller.health.value, controller.videoBitrateKbps.value, controller.maxBitrateKbps.value) },
        { controller.stats.value?.confirmedBytesTotal },
        scope,
        TimeSource.Monotonic,
        // у Twitch напрямую замеров сети нет: битрейт там стоит на месте, даже когда до зрителя ничего не доходит
        {
            val kbps = controller.videoBitrateKbps.value
            when {
                kbps <= 0 || controller.health.value == null -> null
                // битрейт при этом числится прежним: он ждёт, когда картинка оживёт
                controller.stats.value?.stillPicture == true -> 0
                else -> kbps
            }
        },
    )

    private val _networks = MutableStateFlow<Map<Transport, NetworkState>>(emptyMap())

    /** Пусто без эфира и без бондинга: тогда сеть одна и выбрал её телефон. */
    public val networks: StateFlow<Map<Transport, NetworkState>> = _networks.asStateFlow()

    private val _bonded = MutableStateFlow(false)

    /** В этом эфире хотя бы одна сеть уже держала эфир. Пустой [networks] после этого значит, что сетей не осталось. */
    internal val bonded: StateFlow<Boolean> = _bonded.asStateFlow()

    private val single = ConnectionTraffic()

    /** Сколько унесло соединение целиком: единственный итог там, где сетей по отдельности не видно. */
    internal val singleBytes: Long get() = single.total

    private val _weak = MutableStateFlow(false)

    /** Связь не тянет эфир уже несколько секунд подряд. */
    public val weak: StateFlow<Boolean> = _weak.asStateFlow()

    private val _picture = MutableStateFlow<ViewerPicture?>(null)

    /** Какой картинку получают зрители; null — эфира нет или судить не по чему. */
    public val picture: StateFlow<ViewerPicture?> = _picture.asStateFlow()

    private val _notice = MutableStateFlow<ShownNotice?>(null)
    public val notice: StateFlow<ShownNotice?> = _notice.asStateFlow()

    private val course: StateFlow<Course> = phase.runningFold(Course(phase.value), Course::next)
        .stateIn(scope, SharingStarted.Eagerly, Course(phase.value))

    /** Выходил ли уже этот эфир; после конца — выходил ли прошедший. */
    public val reached: StateFlow<Boolean> = course.map { it.reached }.stateIn(scope, SharingStarted.Eagerly, false)

    public val signal: StateFlow<LinkSignal> = combine(course, _weak, _networks, _bonded) { now, weak, networks, bonded ->
        val states = networks.values
        val trouble = weak || states.any { it == NetworkState.SILENT } || bonded && states.none { it.connected }
        linkSignal(now.phase, trouble, now.reconnecting)
    }.stateIn(scope, SharingStarted.Eagerly, LinkSignal.OFF)

    init {
        scope.launchWatch(phase, links, load, confirmed, time, videoKbps)
    }

    private fun CoroutineScope.launchWatch(
        phase: StateFlow<StreamPhase>,
        links: StateFlow<List<LinkInfo>>,
        load: (WeakLink) -> Boolean,
        confirmed: () -> Long?,
        time: TimeSource,
        videoKbps: () -> Int?,
    ) = launch {
        phase.map { it != StreamPhase.Idle }.distinctUntilChanged().collectLatest { onAir ->
            _networks.value = emptyMap()
            _weak.value = false
            _picture.value = null
            _notice.value = null
            if (!onAir) return@collectLatest
            _bonded.value = false
            single.reset()
            val start = time.markNow()
            val states = NetworkStates()
            val notices = NetworkNotices()
            val weakLink = WeakLink()
            val steady = SteadyPicture()
            var measured = false
            while (true) {
                val now = start.elapsedNow()
                _networks.value = states.update(now, links.value)
                if (_networks.value.values.any { it.connected }) _bonded.value = true
                val live = phase.value as? StreamPhase.Live
                _weak.value = load(weakLink) && live != null
                val kbps = if (live != null) videoKbps() else null
                if (kbps != null) measured = true
                // соединение ещё числится живым, а везти его уже некому: тоннель, лифт
                val cutOff = _bonded.value && _networks.value.values.none { it.connected }
                _picture.value = steady.update(
                    when {
                        cutOff && measured -> ViewerPicture.NONE
                        kbps != null -> viewerPicture(kbps, _weak.value)
                        // эфир шёл и оборвался — у зрителей картинки нет; первые секунды нового соединения замеров тоже ещё нет
                        measured -> ViewerPicture.NONE
                        else -> null
                    },
                )
                single.update(live, confirmed())
                notices.update(now, live != null, _networks.value)?.let { _notice.value = ShownNotice(it, time.markNow()) }
                delay(1.seconds)
            }
        }
    }

    /** Записку прочли или её время вышло. */
    public fun dismiss(shown: ShownNotice): Unit = _notice.update { if (it === shown) null else it }
}

/** Где эфир сейчас и что с ним уже было. */
private data class Course(val phase: StreamPhase, val reconnecting: Boolean = false, val reached: Boolean = false) {

    fun next(now: StreamPhase): Course = when (now) {
        is StreamPhase.Retrying -> Course(now, reconnecting = true, reached)
        StreamPhase.Connecting -> Course(now, reconnecting, reached && phase != StreamPhase.Idle)
        is StreamPhase.Live -> Course(now, reached = true)
        StreamPhase.Idle -> Course(now, reached = reached)
    }
}
