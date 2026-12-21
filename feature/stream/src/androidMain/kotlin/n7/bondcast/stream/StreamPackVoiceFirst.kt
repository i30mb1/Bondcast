package n7.bondcast.stream

import android.util.Log
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal
import io.github.thibaultbee.streampack.core.streamers.single.SingleStreamer
import n7.srtla.abr.Sparing

/** Тонкий звук, замершая картинка и смена размера кадра в пайплайне StreamPack. Один на [SingleStreamer]. */
internal class StreamPackVoiceFirst(muxer: IMuxerInternal) : VoiceFirstTract {
    private var streamer: SingleStreamer? = null
    private val audio = MuxerWithThinAudio(MuxerWithSoloPackets(muxer)) { streamer?.audioEncoder?.info?.name }
    private val counted = MuxerWithFrameCount(audio)
    val picture = StillPictureSwitch()

    /** Смена размера кадра на ходу: свои кодеры пишут в ту же упаковку, см. [LiveResize]. */
    val resize = LiveResize(picture.targets)
    val muxer: IMuxerInternal = resize.wrap(MuxerWithSafeStop(counted))

    /** Кадров видео, ушедших в эфир, см. [FrameRate]. */
    val videoFrames: Long get() = counted.videoFrames

    private var applied = Sparing.None

    val audioKbps: Int get() = if (audio.thin) THIN_AUDIO_KBPS else AUDIO_KBPS

    fun attach(streamer: SingleStreamer) {
        this.streamer = streamer
        streamer.audioInput.processor.add(audio)
    }

    override fun apply(sparing: Sparing) {
        if (sparing != applied) Log.i("StreamSession", "голос вперёд: звук ${if (sparing.thinAudio) "тонкий" else "обычный"}, картинка ${if (sparing.stillPicture) "стоит" else "живая"}")
        applied = sparing
        audio.request(sparing.thinAudio)
        picture.still = sparing.stillPicture
    }
}
