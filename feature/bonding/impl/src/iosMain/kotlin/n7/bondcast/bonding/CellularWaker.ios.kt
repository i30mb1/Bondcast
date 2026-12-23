package n7.bondcast.bonding

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import n7.bondcast.logging.Log
import platform.Network._nw_parameters_configure_protocol_default_configuration
import platform.Network._nw_parameters_configure_protocol_disable
import platform.Network.nw_connection_cancel
import platform.Network.nw_connection_copy_current_path
import platform.Network.nw_connection_create
import platform.Network.nw_connection_set_queue
import platform.Network.nw_connection_set_state_changed_handler
import platform.Network.nw_connection_start
import platform.Network.nw_connection_state_failed
import platform.Network.nw_connection_state_ready
import platform.Network.nw_connection_state_waiting
import platform.Network.nw_connection_t
import platform.Network.nw_endpoint_create_host
import platform.Network.nw_error_get_error_code
import platform.Network.nw_error_t
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_parameters_create_secure_udp
import platform.Network.nw_parameters_set_required_interface_type
import platform.Network.nw_path_get_status
import platform.Network.nw_path_get_unsatisfied_reason
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_unsatisfied_reason_cellular_denied
import platform.darwin.dispatch_queue_create

/**
 * Соединение Network.framework с обязательным сотовым интерфейсом: ради него iOS поднимает сотовые данные даже при Wi-Fi, и у
 * pdp_ip0 появляется адрес — его подхватит IO бондинга (IP_BOUND_IF). Само оно ничего не шлёт: srtla_rec получает пакеты только
 * от каналов бондинга.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun cellularWaker(): CellularWaker = CellularWaker { host, port ->
    val failed = CompletableDeferred<String>()
    val parameters = nw_parameters_create_secure_udp(
        _nw_parameters_configure_protocol_disable,
        _nw_parameters_configure_protocol_default_configuration,
    )
    nw_parameters_set_required_interface_type(parameters, nw_interface_type_cellular)
    val connection = nw_connection_create(nw_endpoint_create_host(host, port.toString()), parameters)
    nw_connection_set_queue(connection, dispatch_queue_create("n7.bondcast.cellular-wake", null))
    nw_connection_set_state_changed_handler(connection) { state, error ->
        when (state) {
            nw_connection_state_ready -> Log.i(TAG, "сотовая поднята")
            // не срыв: отсюда система выходит сама, когда сотовая появится
            nw_connection_state_waiting -> Log.w(TAG, "ждём сотовую: ${reason(connection, error)}")
            nw_connection_state_failed -> failed.complete(reason(connection, error))
        }
    }
    nw_connection_start(connection)
    try {
        failed.await()
    } finally {
        // обработчик держит соединение, а оно — обработчик: без сброса не освободится ни то ни другое
        nw_connection_set_state_changed_handler(connection, null)
        nw_connection_cancel(connection)
    }
}

private fun reason(connection: nw_connection_t, error: nw_error_t): String {
    val code = error?.let { "ошибка ${nw_error_get_error_code(it)}" } ?: "без ошибки"
    val path = nw_connection_copy_current_path(connection) ?: return code
    return when {
        nw_path_get_status(path) == nw_path_status_satisfied -> "$code, сеть есть"
        nw_path_get_unsatisfied_reason(path) == nw_path_unsatisfied_reason_cellular_denied ->
            "$code, сотовые данные для приложения выключены в Настройках"
        else -> "$code, сотовой нет"
    }
}

private const val TAG = "CellularWake"
