package n7.bondcast.bonding

import n7.bondcast.logging.Log
import kotlinx.coroutines.flow.StateFlow

internal class SrtlaClientWithLogging(private val delegate: SrtlaClient) : SrtlaClient {

    override val links: StateFlow<List<LinkInfo>> get() = delegate.links
    override val traffic: SessionTraffic get() = delegate.traffic

    override suspend fun start(target: SrtlaTarget): Int {
        Log.i(TAG, "start bonding → ${target.host}:${target.port}${target.home?.let { ", дома ${it.hosts}" }.orEmpty()}")
        val port = delegate.start(target)
        Log.i(TAG, "local relay listening on 127.0.0.1:$port")
        return port
    }

    override suspend fun newEntrance(): SrtlaEntrance? =
        delegate.newEntrance()?.also { Log.i(TAG, "local relay moved to ${it.host}:${it.port}") }

    override suspend fun stop() {
        Log.i(TAG, "stop bonding")
        delegate.stop()
    }

    private companion object {
        const val TAG = "SrtlaClient"
    }
}
