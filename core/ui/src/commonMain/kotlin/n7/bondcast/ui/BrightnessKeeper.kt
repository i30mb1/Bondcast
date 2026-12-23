package n7.bondcast.ui

/**
 * Яркость там, где она общая на всю систему, а не своя у окна (iOS): меняем, только пока приложение на виду, и отдаём
 * назад ту, что застали. Каждый раз запоминаем заново — в промежутке человек мог поменять её сам.
 */
internal class BrightnessKeeper(
    private val read: () -> Double,
    private val write: (Double) -> Unit,
) {
    private var visible = false
    private var wanted: Float? = null
    private var system: Double? = null

    fun want(brightness: Float?) {
        wanted = brightness
        if (visible) apply()
    }

    fun show() {
        visible = true
        apply()
    }

    fun hide() {
        visible = false
        giveBack()
    }

    private fun apply() {
        val target = wanted ?: return giveBack()
        if (system == null) system = read()
        write(target.toDouble())
    }

    private fun giveBack() {
        system?.let(write)
        system = null
    }
}
