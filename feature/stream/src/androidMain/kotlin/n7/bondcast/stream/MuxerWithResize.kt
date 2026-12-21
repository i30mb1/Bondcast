package n7.bondcast.stream

import io.github.thibaultbee.streampack.core.elements.data.Frame
import io.github.thibaultbee.streampack.core.elements.encoders.AudioCodecConfig
import io.github.thibaultbee.streampack.core.elements.encoders.CodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal
import kotlin.concurrent.Volatile

/**
 * Упаковка, в которую пишут и штатный кодер StreamPack, и свои кодеры другого размера: в эфир идут кадры того, кого
 * выбрал [ResizeSwitch], остальные выбрасываются. Поток для приёмника один и тот же — тот же номер дорожки, то же
 * соединение SRT, меняется только описание кадра на ключевом.
 *
 * @param onSwitched стык случился: кодер [retired] больше не нужен, в эфире [now]. Зовётся из потока кодера.
 */
internal class MuxerWithResize(
    private val origin: IMuxerInternal,
    private val switch: ResizeSwitch,
    private val onSwitched: (retired: Int, now: Int) -> Unit,
) : IMuxerInternal by origin {
    @Volatile
    private var videoPid = -1

    /** Кадры видео пишут два потока кодеров: на стыке последний кадр старого и первый нового не должны разминуться. */
    private val videoLock = Any()

    override fun write(frame: Frame, streamPid: Int) {
        if (streamPid != videoPid) return origin.write(frame, streamPid)
        pass(ResizeSwitch.MAIN, frame)
    }

    /** Кадр своего кодера [encoder]. */
    fun writeSide(encoder: Int, frame: Frame) {
        if (videoPid < 0) {
            frame.close()
            return
        }
        pass(encoder, frame)
    }

    private fun pass(encoder: Int, frame: Frame) {
        val verdict = synchronized(videoLock) {
            switch.onFrame(encoder, frame.isKeyFrame).also { if (it != Handover.Drop) origin.write(frame, videoPid) }
        }
        when (verdict) {
            Handover.Drop -> frame.close()
            Handover.Pass -> Unit
            is Handover.Switched -> onSwitched(verdict.retired, encoder)
        }
    }

    override fun addStreams(streamsConfig: List<CodecConfig>): Map<CodecConfig, Int> =
        origin.addStreams(streamsConfig).also(::remember)

    override fun addStream(streamConfig: CodecConfig): Int =
        origin.addStream(streamConfig).also { id -> remember(mapOf(streamConfig to id)) }

    private fun remember(ids: Map<CodecConfig, Int>) {
        ids.entries.firstOrNull { it.key !is AudioCodecConfig }?.let { videoPid = it.value }
    }
}
