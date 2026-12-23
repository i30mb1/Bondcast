package n7.bondcast.camerax

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Куда смотрит верх телефона, который держат горизонтально. */
public enum class TopTo { LEFT, RIGHT }

/**
 * Каким боком снимать и когда переворачивать экран самим — для платформы, где экран вслед за телефоном не идёт.
 *
 * На iPhone при замке поворота система молчит: экран стоит прежним боком, а перевёрнутый телефон снимает вверх ногами. На
 * Android экран эфира (sensorLandscape) замка не замечает, и здесь то же самое: верим датчику, [HeldSide].
 */
public class HeldScreen {
    private val held = HeldSide()
    private var frame: Int? = null
    private var turnedAtMs: Long? = null

    /** Каким боком класть кадр. null — горизонтально ещё не держали и экран не подсказал. */
    public val top: TopTo? get() = frame?.let(::topOf)

    /**
     * Показания датчика ускорения: [x] вправо, [y] к верху корпуса, [z] от экрана; стоймя — (0, −1, 0). Звать несколько раз в
     * секунду.
     *
     * @param screen как стоит экран; null — вертикально, погашен или приложение свёрнуто.
     * @return куда перевернуть экран самим; null — трогать не надо.
     */
    public fun see(x: Double, y: Double, z: Double, screen: TopTo?, nowMs: Long): TopTo? = see(quarter(x, y, z), screen, nowMs)

    /** То же, если платформа уже назвала бок сама; null — стоймя, плашмя или наискосок. */
    public fun see(held: TopTo?, screen: TopTo?, nowMs: Long): TopTo? = see(held?.let(::quarterOf), screen, nowMs)

    private fun see(quarter: Int?, screen: TopTo?, nowMs: Long): TopTo? {
        val side = quarter?.takeIf { it == RIGHT || it == LEFT }
        held.see(side, nowMs)
        held.settle(nowMs)
        held.with(screen?.let(::quarterOf))?.let { frame = it }
        val steady = held.steady ?: return null
        if (screen == null || side != steady || topOf(steady) == screen) return null
        // поворот идёт с анимацией, и всё это время экран ещё стоит по-старому
        if (turnedAtMs?.let { nowMs - it < TURN_AGAIN_MS } == true) return null
        turnedAtMs = nowMs
        return topOf(steady)
    }

    private companion object {
        const val RIGHT = 1
        const val LEFT = 3
        const val TURN_AGAIN_MS = 2_000L

        fun topOf(quarter: Int): TopTo = if (quarter == RIGHT) TopTo.RIGHT else TopTo.LEFT
        fun quarterOf(top: TopTo): Int = if (top == TopTo.RIGHT) RIGHT else LEFT

        fun quarter(x: Double, y: Double, z: Double): Int? {
            // почти плашмя: стороны не разобрать. Порог тот же, что у OrientationEventListener на Android
            if ((x * x + y * y) * 4 < z * z) return null
            return heldQuarter(((atan2(x, -y) * 180 / PI).roundToInt() + 360) % 360)
        }
    }
}
