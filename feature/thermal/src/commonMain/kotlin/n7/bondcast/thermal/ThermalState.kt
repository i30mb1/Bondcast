package n7.bondcast.thermal


public data class ThermalState(
    val status: Int,
    val headroom: Float?,
    val batteryTempC: Float?,
) {
    val heat: Float
        get() {
            headroom?.let { return it.coerceIn(0f, 1f) }
            if (status > ThermalStatus.NONE) return statusHeat(status)
            batteryTempC?.let { return ((it - 25f) / 20f).coerceIn(0f, 1f) }
            return 0f
        }

    val statusLabel: String
        get() = when (status) {
            ThermalStatus.NONE -> "норма"
            ThermalStatus.LIGHT -> "лёгкий нагрев"
            ThermalStatus.MODERATE -> "умеренный нагрев"
            ThermalStatus.SEVERE -> "сильный нагрев"
            ThermalStatus.CRITICAL -> "критический"
            ThermalStatus.EMERGENCY -> "аварийный"
            ThermalStatus.SHUTDOWN -> "отключение"
            else -> "неизвестно"
        }

    private fun statusHeat(status: Int): Float = when (status) {
        ThermalStatus.LIGHT -> 0.30f
        ThermalStatus.MODERATE -> 0.55f
        ThermalStatus.SEVERE -> 0.80f
        ThermalStatus.CRITICAL -> 0.92f
        else -> 1.0f
    }

    companion object {
        val UNKNOWN = ThermalState(ThermalStatus.NONE, null, null)
    }
}

/**
 * Уровни нагрева — те же числа, что `PowerManager.THERMAL_STATUS_*` на Android.
 * iOS отдаёт четыре уровня `ProcessInfo.ThermalState`, они раскладываются на эти же.
 */
public object ThermalStatus {
    public const val NONE: Int = 0
    public const val LIGHT: Int = 1
    public const val MODERATE: Int = 2
    public const val SEVERE: Int = 3
    public const val CRITICAL: Int = 4
    public const val EMERGENCY: Int = 5
    public const val SHUTDOWN: Int = 6
}
