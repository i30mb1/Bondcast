package n7.bondcast.stream

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Событие, когда у телефона появилась сеть по умолчанию или она сменилась. Та, что уже есть, — не событие. */
internal fun networkArrivals(context: Context): Flow<Unit> = callbackFlow {
    val manager = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    val callback = object : ConnectivityManager.NetworkCallback() {
        // о текущей сети Android сообщает сразу при подписке
        private var current: Network? = manager.activeNetwork

        override fun onAvailable(network: Network) {
            if (network == current) return
            current = network
            trySend(Unit)
        }

        override fun onLost(network: Network) {
            if (network == current) current = null
        }
    }
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.conflate()
