package n7.bondcast.stream

import io.github.thibaultbee.streampack.core.elements.data.Frame
import io.github.thibaultbee.streampack.core.elements.encoders.AudioCodecConfig
import io.github.thibaultbee.streampack.core.elements.encoders.CodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile

/** Считает кадры видео, которые ушли в упаковку, — из них [FrameRate] узнаёт настоящую частоту эфира. */
internal class MuxerWithFrameCount(private val origin: IMuxerInternal) : IMuxerInternal by origin {
    private val frames = AtomicLong()

    @Volatile
    private var videoPids = emptySet<Int>()

    /** Кадров видео с начала работы. */
    val videoFrames: Long get() = frames.get()

    override fun write(frame: Frame, streamPid: Int) {
        if (streamPid in videoPids) frames.incrementAndGet()
        origin.write(frame, streamPid)
    }

    override fun addStreams(streamsConfig: List<CodecConfig>): Map<CodecConfig, Int> =
        origin.addStreams(streamsConfig).also { ids -> videoPids = videoPidsOf(ids) }

    override fun addStream(streamConfig: CodecConfig): Int =
        origin.addStream(streamConfig).also { id -> videoPids = videoPids + videoPidsOf(mapOf(streamConfig to id)) }

    private fun videoPidsOf(ids: Map<CodecConfig, Int>): Set<Int> = ids.filterKeys { it !is AudioCodecConfig }.values.toSet()
}
