package n7.bondcast.camerax

import android.view.Surface
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Прогулка 23.12.2026, 17:37:28–17:37:47: экран один раз повернулся на бок 3 и так стоял, телефон держали под наклоном, а кадр
 * переворачивался туда-сюда. Показания датчика в журнал не попали, они восстановлены по нему: каждый переворот — это проверка
 * через секунду после того, как датчик увидел бок, и прежний код на этой цепочке переворачивает кадр в те же мгновения.
 */
class HeldSideWalkTest {
    private val held = HeldSide()

    @Test
    fun `наклон на прогулке не переворачивает кадр`() {
        held.see(LEFT, nowMs = -5_000)
        held.settle(nowMs = -4_000)

        assertEquals(listOf(378L to RIGHT), turns())
    }

    /** Когда и куда повернулся кадр. Часы от 17:37:28,000. */
    private fun turns(): List<Pair<Long, Int>> {
        val turns = mutableListOf<Pair<Long, Int>>()
        var side = LEFT
        val checks = sortedSetOf(SCREEN_TURNED_MS)
        val sensor = ArrayDeque(SENSOR)
        while (sensor.isNotEmpty() || checks.isNotEmpty()) {
            val check = checks.firstOrNull() ?: Long.MAX_VALUE
            val seen = sensor.firstOrNull()?.first ?: Long.MAX_VALUE
            val now = minOf(check, seen)
            if (seen <= check) {
                if (held.see(sensor.removeFirst().second, now)) checks += now + HeldSide.STEADY_MS
            } else {
                checks -= check
                held.settle(now)
            }
            val turned = held.with(display = if (now < SCREEN_TURNED_MS) LEFT else RIGHT) ?: side
            if (turned != side) turns += now to turned
            side = turned
        }
        return turns
    }

    private companion object {
        const val LEFT = Surface.ROTATION_90
        const val RIGHT = Surface.ROTATION_270
        const val SCREEN_TURNED_MS = 378L

        val SENSOR: List<Pair<Long, Int?>> = listOf(
            345L to RIGHT, 900L to null,
            4_507L to RIGHT, 4_700L to null, 5_260L to RIGHT, 5_550L to null,
            5_637L to RIGHT, 5_900L to null, 6_515L to RIGHT, 6_650L to null,
            6_669L to RIGHT, 6_675L to null, 6_681L to RIGHT, 7_000L to null,
            7_270L to RIGHT, 7_600L to null, 7_675L to RIGHT, 7_900L to null,
            8_146L to RIGHT, 8_271L to null, 8_272L to RIGHT, 8_300L to null,
            8_400L to RIGHT, 8_500L to null, 8_529L to RIGHT, 8_700L to null,
            9_028L to RIGHT, 9_200L to null, 9_525L to RIGHT, 9_800L to null,
            16_590L to RIGHT, 16_650L to null, 16_741L to RIGHT, 17_000L to null,
            17_400L to RIGHT, 17_650L to null,
        )
    }
}
