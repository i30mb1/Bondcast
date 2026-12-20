package n7.bondcast.stream

import io.github.thibaultbee.streampack.core.elements.data.Frame
import io.github.thibaultbee.streampack.core.elements.encoders.AudioCodecConfig
import io.github.thibaultbee.streampack.core.elements.encoders.CodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.data.Packet
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.data.SrtPacket
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal
import io.github.thibaultbee.streampack.core.elements.utils.av.audio.aac.ADTSFrameWriter
import io.github.thibaultbee.streampack.core.elements.utils.time.TimeUtils
import java.nio.ByteBuffer

/**
 * Кадры, которые влезают в один пакет TS, упаковывает сам: штатный муксер их портит, см. [SoloTsPacket]. Всё остальное идёт
 * через него, меняется только номер пакета — он должен быть общим.
 */
internal class MuxerWithSoloPackets(private val origin: IMuxerInternal) : IMuxerInternal by origin {
    private class Track(val audio: AudioCodecConfig?, val clock: Boolean) {
        var counter = 0
    }

    private var tracks = emptyMap<Int, Track>()
    private val bytes = ByteArray(SoloTsPacket.SIZE)
    private val buffer = ByteBuffer.allocateDirect(SoloTsPacket.SIZE)

    override var listener: IMuxerInternal.IMuxerListener? = null
        set(value) {
            field = value
            origin.listener = value?.let {
                object : IMuxerInternal.IMuxerListener {
                    override fun onOutputFrame(packet: Packet) {
                        renumber(packet.buffer)
                        value.onOutputFrame(packet)
                    }
                }
            }
        }

    override fun addStreams(streamsConfig: List<CodecConfig>): Map<CodecConfig, Int> =
        origin.addStreams(streamsConfig).also { ids -> tracks = tracksOf(ids) }

    override fun addStream(streamConfig: CodecConfig): Int =
        origin.addStream(streamConfig).also { id -> tracks = tracks + tracksOf(mapOf(streamConfig to id)) }

    /** Часы потока несёт видео, а без него — звук: так же решает штатный муксер. */
    private fun tracksOf(ids: Map<CodecConfig, Int>): Map<Int, Track> {
        val withVideo = ids.keys.any { it !is AudioCodecConfig }
        return ids.entries.associate { (config, pid) ->
            val audio = config as? AudioCodecConfig
            pid to Track(audio, clock = audio == null || !withVideo)
        }
    }

    override fun write(frame: Frame, streamPid: Int) {
        val track = tracks[streamPid]
        // опорному кадру видео нужны ещё и параметры кодера, да и маленьким он не бывает
        val payload = if (track == null || track.audio == null && frame.isKeyFrame) null else track.solo(frame)
        if (track == null || payload == null) return origin.write(frame, streamPid)
        frame.use {
            val streamId = if (track.audio == null) SoloTsPacket.VIDEO_STREAM else SoloTsPacket.AUDIO_STREAM
            // тот же замок, что у штатного муксера: кадры звука и видео приходят из разных потоков
            synchronized(origin) {
                SoloTsPacket.write(bytes, streamPid, track.counter++, streamId, frame.ptsInUs, payload, if (track.clock) TimeUtils.currentTime() else null)
                buffer.clear()
                buffer.put(bytes)
                buffer.flip()
                listener?.onOutputFrame(SrtPacket(buffer, isFirstPacketFrame = true, isLastPacketFrame = true, frame.ptsInUs))
            }
        }
    }

    private fun Track.solo(frame: Frame): ByteArray? {
        val size = frame.rawBuffer.remaining()
        if (!SoloTsPacket.fits(size + (if (audio == null) 0 else ADTS_SIZE), clock)) return null
        val raw = frame.rawBuffer.duplicate()
        val source = if (audio == null) raw else ADTSFrameWriter.fromAudioConfig(raw, audio).toByteBuffer()
        return ByteArray(source.remaining()).also(source::get)
    }

    private fun renumber(packets: ByteBuffer) {
        for (at in packets.position() until packets.limit() step SoloTsPacket.SIZE) {
            val pid = packets.get(at + 1).toInt() and 0x1F shl 8 or (packets.get(at + 2).toInt() and 0xFF)
            val track = tracks[pid] ?: continue
            packets.put(at + 3, (packets.get(at + 3).toInt() and 0xF0 or (track.counter++ and 0xF)).toByte())
        }
    }

    private companion object {
        const val ADTS_SIZE = 7
    }
}
