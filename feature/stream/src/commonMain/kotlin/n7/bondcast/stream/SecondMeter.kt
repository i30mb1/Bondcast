package n7.bondcast.stream

import n7.bondcast.bonding.LinkInfo
import kotlin.math.max
import kotlin.math.roundToInt

/** Складывает замеры пяти опросов в одну [StreamSecond]. */
internal class SecondMeter {
    private var last: StreamStats? = null
    private var count = 0
    private var rateSum = 0L
    private var rttMax = 0
    private var bufferMax = 0
    private var queue = 0
    private var queueMax = 0
    private var stillCount = 0

    fun add(stats: StreamStats, linkQueueMs: Int) {
        // libsrt изредка отдаёт отрицательный буфер
        val buffer = stats.sndBufferMs.coerceAtLeast(0)
        last = stats.copy(sndBufferMs = buffer)
        count++
        rateSum += stats.sendRateKbps
        rttMax = max(rttMax, stats.rttMs)
        bufferMax = max(bufferMax, buffer)
        queue = linkQueueMs
        queueMax = max(queueMax, linkQueueMs)
        if (stats.stillPicture) stillCount++
    }

    fun take(bitrateKbps: Int, links: List<LinkInfo>): StreamSecond {
        val second = StreamSecond(
            stats = last?.copy(sendRateKbps = (rateSum.toDouble() / count).roundToInt()),
            rttMaxMs = rttMax,
            sndBufferMaxMs = bufferMax,
            linkQueueMs = queue,
            linkQueueMaxMs = queueMax,
            bitrateKbps = bitrateKbps,
            links = links,
            stillPercent = if (count == 0) 0 else stillCount * 100 / count,
        )
        last = null
        count = 0
        rateSum = 0
        rttMax = 0
        bufferMax = 0
        queue = 0
        queueMax = 0
        stillCount = 0
        return second
    }
}
