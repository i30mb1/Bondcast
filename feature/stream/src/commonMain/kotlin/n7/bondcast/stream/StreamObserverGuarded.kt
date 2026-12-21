package n7.bondcast.stream

import n7.bondcast.bonding.LinkInfo
import n7.bondcast.logging.Log
import n7.bondcast.settings.StreamSettings

/** Ошибка наблюдателя не должна оборвать эфир: он про эфир только рассказывает. */
internal class StreamObserverGuarded(private val origin: StreamObserver) : StreamObserver {

    override fun onSessionStart(settings: StreamSettings) = guard { origin.onSessionStart(settings) }
    override fun onPhase(phase: StreamPhase) = guard { origin.onPhase(phase) }
    override fun onSecond(second: StreamSecond) = guard { origin.onSecond(second) }
    override fun onLinks(links: List<LinkInfo>) = guard { origin.onLinks(links) }
    override fun onBitrate(fromKbps: Int, toKbps: Int, reason: String) = guard { origin.onBitrate(fromKbps, toKbps, reason) }
    override fun onLimits(limits: StreamLimits) = guard { origin.onLimits(limits) }
    override fun onVideoSize(from: VideoSize, to: VideoSize, reason: String) = guard { origin.onVideoSize(from, to, reason) }
    override fun onSessionEnd() = guard { origin.onSessionEnd() }

    private inline fun guard(block: () -> Unit) {
        runCatching(block).onFailure { Log.w("StreamObserver", "наблюдатель эфира: $it") }
    }
}
