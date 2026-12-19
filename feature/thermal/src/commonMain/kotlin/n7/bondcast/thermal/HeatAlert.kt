package n7.bondcast.thermal

/** Насколько громко говорить о нагреве. */
public enum class HeatAlert { NONE, WARN, BAD }

/**
 * Единственное место, где решается, греется ли телефон: по нему и значок, и советы в окне.
 *
 * Решает уровень самой системы. Запас (headroom) у каждого телефона свой: в обычном эфире это 0,75–0,94, и
 * порог по нему горел бы всегда. Общий для всех смысл есть только у 1,0 — это начало SEVERE, поэтому запас
 * нужен лишь затем, чтобы предупредить вплотную к этой черте, не дожидаясь смены уровня.
 * На iOS запаса нет (null) — остаётся уровень.
 */
public val ThermalState.alert: HeatAlert
    get() {
        val load = headroom ?: 0f
        return when {
            status >= ThermalStatus.SEVERE || load >= SEVERE_HEADROOM -> HeatAlert.BAD
            status >= ThermalStatus.MODERATE || load >= NEAR_SEVERE_HEADROOM -> HeatAlert.WARN
            else -> HeatAlert.NONE
        }
    }

private const val SEVERE_HEADROOM = 1f
private const val NEAR_SEVERE_HEADROOM = 0.97f
