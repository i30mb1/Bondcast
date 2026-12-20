package n7.bondcast.demo

import android.util.Log
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi

/** Сколько раз выполнилась каждая composable-функция: пишет в журнал и начинает счёт заново. */
@OptIn(InternalComposeTracingApi::class)
internal object RecompositionCount : CompositionTracer {

    private val counts = HashMap<String, Int>()

    fun start(): Unit = Composer.setTracer(this)

    override fun isTraceInProgress(): Boolean = true
    override fun traceEventEnd(): Unit = Unit
    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        counts[info] = (counts[info] ?: 0) + 1
    }

    fun dump() {
        // журнал уровня warn: остальные из сборки вырезаны
        Log.w(TAG, "всего ${counts.values.sum()}")
        counts.entries.sortedByDescending { it.value }.take(TOP).forEach { Log.w(TAG, "${it.value} ${it.key}") }
        counts.clear()
    }

    private const val TAG = "Recompositions"
    private const val TOP = 40
}
