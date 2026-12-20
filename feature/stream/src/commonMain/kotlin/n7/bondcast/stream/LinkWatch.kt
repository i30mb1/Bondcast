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
    scope: CoroutineScope,
    time: TimeSource,
) {
    public constructor(
        controller: StreamController,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ) : this(controller.phase, controller.links, { it.update(controller.health.value, controller.videoBitrateKbps.value, controller.maxBitrateKbps.value) }, scope, TimeSource.Monotonic)

    private val _networks = MutableStateFlow<Map<Transport, NetworkState>>(emptyMap())

    /** Пусто без эфира и без бондинга: тогда сеть одна и выбрал её телефон. */
    public val networks: StateFlow<Map<Transport, NetworkState>> = _networks.asStateFlow()

    private val _weak = MutableStateFlow(false)

    /** Связь не тянет эфир уже несколько секунд подряд. */
    public val weak: StateFlow<Boolean> = _weak.asStateFlow()

    private val _notice = MutableStateFlow<ShownNotice?>(null)
    public val notice: StateFlow<ShownNotice?> = _notice.asStateFlow()

    public val signal: StateFlow<LinkSignal> = combine(
        phase.runningFold(phase.value to false) { (_, reconnecting), now ->
            now to when (now) {
                is StreamPhase.Retrying -> true
                StreamPhase.Connecting -> reconnecting
                is StreamPhase.Live, StreamPhase.Idle -> false
            }
        },
        _weak,
        _networks,
    ) { (now, reconnecting), weak, networks ->
        linkSignal(now, trouble = weak || networks.values.any { it == NetworkState.SILENT }, reconnecting)
    }.stateIn(scope, SharingStarted.Eagerly, LinkSignal.OFF)

    init {
        scope.launchWatch(phase, links, load, time)
    }

    private fun CoroutineScope.launchWatch(
        phase: StateFlow<StreamPhase>,
        links: StateFlow<List<LinkInfo>>,
        load: (WeakLink) -> Boolean,
        time: TimeSource,
    ) = launch {
        phase.map { it != StreamPhase.Idle }.distinctUntilChanged().collectLatest { onAir ->
            _networks.value = emptyMap()
            _weak.value = false
            _notice.value = null
            if (!onAir) return@collectLatest
            val start = time.markNow()
            val states = NetworkStates()
            val notices = NetworkNotices()
            val weakLink = WeakLink()
            while (true) {
                val now = start.elapsedNow()
                _networks.value = states.update(now, links.value)
                val live = phase.value is StreamPhase.Live
                _weak.value = load(weakLink) && live
                notices.update(now, live, _networks.value)?.let { _notice.value = ShownNotice(it, time.markNow()) }
                delay(1.seconds)
            }
        }
    }

    /** Записку прочли или её время вышло. */
    public fun dismiss(shown: ShownNotice): Unit = _notice.update { if (it === shown) null else it }
}
