package n7.bondcast.obs

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Окно пульта: пока открыто, работает [session]. Закрыли — [session] сначала доделывает нажатое: на слабой сети «Стоп эфир»
 * ещё ждёт своей очереди, и команда молча пропала бы вместе с окном.
 */
internal class ObsWindow(private val session: suspend () -> Unit, private val orders: () -> StateFlow<Int>?) {
    private val opened = MutableStateFlow(false)

    fun show(visible: Boolean) {
        opened.value = visible
    }

    suspend fun run() {
        while (true) {
            opened.first { it }
            coroutineScope {
                val work = launch { session() }
                untilLeft()
                work.cancelAndJoin()
            }
        }
    }

    private suspend fun untilLeft() {
        while (true) {
            opened.first { !it }
            val left = orders() ?: return
            withTimeoutOrNull(FINISH_MS) { combine(opened, left) { open, count -> open || count == 0 }.first { it } }
            if (!opened.value) return
        }
    }

    private companion object {
        /** Начатый опрос, попытки самой команды и последний ответ — с запасом. */
        const val FINISH_MS = 40_000L
    }
}
