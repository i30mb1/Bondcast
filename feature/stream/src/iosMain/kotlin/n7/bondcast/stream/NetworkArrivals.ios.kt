package n7.bondcast.stream

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_queue_create

/** Событие, когда у телефона появилась сеть или он перешёл на другую. Та, что уже есть, — не событие. */
public fun networkArrivals(): Flow<Unit> = callbackFlow {
    val monitor = nw_path_monitor_create()
    // своя последовательная очередь: состояние ниже трогает только она
    nw_path_monitor_set_queue(monitor, dispatch_queue_create("n7.bondcast.network", null))
    var first = true
    var current: List<Boolean>? = null
    nw_path_monitor_set_update_handler(monitor) { path ->
        val now = if (nw_path_get_status(path) == nw_path_status_satisfied) {
            listOf(nw_interface_type_wifi, nw_interface_type_cellular).map { nw_path_uses_interface_type(path, it) }
        } else {
            null
        }
        if (!first && now != null && now != current) trySend(Unit)
        first = false
        current = now
    }
    nw_path_monitor_start(monitor)
    awaitClose { nw_path_monitor_cancel(monitor) }
}.conflate()
