package n7.bondcast.memes

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_constrained
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_queue_create

/** Сеть телефона безлимитная: не сотовая, не раздача с другого телефона и без режима экономии трафика. */
internal suspend fun isNetworkFree(): Boolean = withTimeoutOrNull(ANSWER_MS) {
    callbackFlow {
        val monitor = nw_path_monitor_create()
        nw_path_monitor_set_queue(monitor, dispatch_queue_create("n7.bondcast.memes.network", null))
        nw_path_monitor_set_update_handler(monitor) { path ->
            val isFree = nw_path_get_status(path) == nw_path_status_satisfied && !nw_path_is_expensive(path) && !nw_path_is_constrained(path)
            trySend(isFree)
        }
        nw_path_monitor_start(monitor)
        awaitClose { nw_path_monitor_cancel(monitor) }
    }.first()
} ?: false

/** Система отвечает сразу; молчит — считаем сеть платной, качать спросим. */
private const val ANSWER_MS = 2_000L
