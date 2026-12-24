package n7.bondcast.camerax

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import n7.bondcast.stream.CameraOption
import kotlin.concurrent.Volatile

/** Почему второй камеры в кадре нет, хотя её включали. */
public enum class PipNotice {
    TOO_HOT,
    FAILED,
}

/** Насколько горячий телефон — по возрастанию. */
public enum class CameraHeat {
    NORMAL,
    HOT,

    /** Система вот-вот отберёт камеру сама. */
    CRITICAL,
}

/** Камеры телефона, которые умеют работать парой. */
public interface CameraPair {
    public fun cameras(): List<CameraOption>

    public fun canPair(mainId: String, insetId: String): Boolean

    /** Открыть [mainId] на весь кадр и [insetId] врезкой; null — одну. Не вышло вдвоём — открывает одну основную. */
    public suspend fun open(mainId: String, insetId: String?): OpenedCameras

    /** Врезку открытой пары показать или спрятать; картинка и звук при этом не прерываются. */
    public fun showInset(shown: Boolean)

    public fun placeInset(layout: PipLayout)
}

/** @param error основная не открылась; null — открыта */
public class OpenedCameras(public val error: String?, public val hasInset: Boolean)

/**
 * Вторая камера врезкой: когда открывать, прятать и закрывать.
 *
 * И открытие, и закрытие — пауза около половины секунды в картинке и звуке. В эфире за включение её платят один раз: открытую
 * врезку дальше только прячут и показывают, а закрывают после эфира. Кто вторую камеру не включал, снимает одной, без платы за вторую.
 *
 * @param onReopened камеру открыли заново без просьбы движка — экрану пора выставить её ручки снова
 */
public class SecondCamera(
    private val pair: CameraPair,
    private val scope: CoroutineScope,
    private val onReopened: () -> Unit = {},
) {
    private val _supported = MutableStateFlow(false)
    public val supported: StateFlow<Boolean> = _supported.asStateFlow()
    private val _wanted = MutableStateFlow(false)
    public val wanted: StateFlow<Boolean> = _wanted.asStateFlow()
    private val _layout = MutableStateFlow(PipLayout())
    public val layout: StateFlow<PipLayout> = _layout.asStateFlow()
    private val _notice = MutableStateFlow<PipNotice?>(null)
    public val notice: StateFlow<PipNotice?> = _notice.asStateFlow()

    // камеры открывают и движок, и экран: по одному, иначе врезка досталась бы уже закрытой паре
    private val turn = Mutex()
    private var mainId: String? = null
    private val insetId = MutableStateFlow<String?>(null)
    private val onAir = MutableStateFlow(false)

    /** Сколько раз камеры открывали: по нему видно, что весть о пропаже относится к уже закрытой паре. */
    @Volatile
    private var openings = 0

    @Volatile
    private var heat = CameraHeat.NORMAL

    init {
        pair.placeInset(_layout.value)
        scope.launch {
            val cameras = pair.cameras()
            _supported.value = cameras.any { insetFor(it.id, cameras, emptyList(), pair::canPair) != null }
        }
    }

    /** Открыть камеру на весь кадр, со врезкой или без. @return текст ошибки, null — открылась */
    public suspend fun open(id: String): String? = withContext(NonCancellable) { turn.withLock { openNow(id) } }

    public fun setWanted(value: Boolean) {
        if (value == _wanted.value) return
        // раскалённому вторая камера досталась бы на секунды: отобрав её, система остановит и основную
        _notice.value = if (value && heat == CameraHeat.CRITICAL) PipNotice.TOO_HOT else null
        if (_notice.value != null) return
        _wanted.value = value
        scope.launch { settle() }
    }

    public fun setLayout(value: PipLayout) {
        _layout.value = value.coerced()
        pair.placeInset(_layout.value)
    }

    public fun setOnAir(value: Boolean) {
        if (value == onAir.value) return
        onAir.value = value
        scope.launch { settle() }
    }

    /**
     * Телефон стал горячее: врезка уходит первой, эфир остаётся. Сама не возвращается — иначе мигала бы на границе нагрева.
     * Включить её на горячем можно, но нагреется ещё сильнее — уйдёт снова.
     */
    public fun onHeat(value: CameraHeat) {
        val isRising = value > heat
        heat = value
        if (!isRising || !_wanted.value) return
        _wanted.value = false
        _notice.value = PipNotice.TOO_HOT
        scope.launch { settle() }
    }

    /** Вторая камера пропала сама. */
    public fun onLost() {
        val seen = openings
        scope.launch {
            turn.withLock {
                // пока ждали очереди, камеру сменили, и врезка снова есть
                if (seen == openings) {
                    insetId.value = null
                    giveUp(PipNotice.FAILED)
                }
            }
            onReopened()
        }
    }

    /** Привести открытые камеры к тому, что просят сейчас. */
    private suspend fun settle() = turn.withLock {
        val main = mainId ?: return@withLock
        if (partner(main) != insetId.value) {
            openNow(main)
            onReopened()
        } else {
            pair.showInset(_wanted.value)
            // к этому объективу пары нет
            if (insetId.value == null) giveUp(PipNotice.FAILED)
        }
    }

    private suspend fun openNow(id: String): String? {
        // включили уже во время открытия — это не отказ: пару откроет следующий в очереди settle
        val asked = _wanted.value
        val partner = partner(id)
        pair.showInset(asked)
        val opened = pair.open(id, partner)
        openings++
        if (opened.error == null) mainId = id
        // основная не открылась — вторая могла и остаться прежней, и закрыться вместе с ней
        insetId.value = if (opened.hasInset) (partner.takeIf { opened.error == null } ?: insetId.value ?: partner) else null
        if (asked && insetId.value == null) giveUp(PipNotice.FAILED)
        // выключили сами или передумал человек — врезка не должна остаться у зрителей
        pair.showInset(_wanted.value)
        return opened.error
    }

    /** В эфире ненужную больше врезку прячут, а не закрывают: закрытие — лишняя пауза у зрителей. */
    private fun partner(id: String): String? {
        val isPair = _wanted.value || (onAir.value && insetId.value != null)
        return if (isPair) insetFor(id, pair.cameras(), listOfNotNull(insetId.value, mainId), pair::canPair) else null
    }

    private fun giveUp(why: PipNotice) {
        if (_wanted.compareAndSet(expect = true, update = false)) _notice.value = why
    }
}
