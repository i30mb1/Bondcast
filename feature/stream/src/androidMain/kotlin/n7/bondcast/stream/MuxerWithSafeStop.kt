package n7.bondcast.stream

import android.util.Log
import io.github.thibaultbee.streampack.core.elements.data.Frame
import io.github.thibaultbee.streampack.core.elements.encoders.CodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal

/**
 * Останавливает упаковку, только когда дописан текущий кадр.
 *
 * Кадр лежит в памяти кодера. StreamPack 3.2.0 по «Завершить» сперва останавливает муксер, а сразу за ним кодеры, и не смотрит,
 * пишется ли ещё кадр: память исчезала под записью, и приложение падало (на эмуляторе — раз в пятнадцать остановок).
 */
internal class MuxerWithSafeStop(private val origin: IMuxerInternal) : IMuxerInternal by origin {
    private val gate = StopGate()

    override fun write(frame: Frame, streamPid: Int) {
        if (!gate.pass { origin.write(frame, streamPid) }) frame.close()
    }

    // кодеры запускаются сразу после этого, ещё до startStream
    override fun addStreams(streamsConfig: List<CodecConfig>): Map<CodecConfig, Int> {
        gate.open()
        return origin.addStreams(streamsConfig)
    }

    override fun addStream(streamConfig: CodecConfig): Int {
        gate.open()
        return origin.addStream(streamConfig)
    }

    override fun stopStream() {
        if (!gate.close(WAIT_MS)) Log.w("StreamCamera", "запись кадра не кончилась за $WAIT_MS мс, останавливаем так")
        origin.stopStream()
    }

    private companion object {
        /** Кадр пишется за миллисекунды; дольше — сокет встал, и отпустит его только закрытие. */
        const val WAIT_MS = 1_000L
    }
}
