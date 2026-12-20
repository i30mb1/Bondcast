package n7.bondcast.ios

import n7.bondcast.stream.AUDIO_KBPS
import n7.bondcast.stream.THIN_AUDIO_KBPS
import n7.bondcast.stream.VoiceFirstTract
import n7.srtla.abr.Sparing

/**
 * Голос вперёд на очень слабой сети: звук тоньше, картинка стоит, см. [Sparing].
 *
 * Отдельно от [MediaBridge], а не методами в нём: протокол в Swift требует всех методов сразу, и нынешний мост перестал бы
 * собираться. Реализует этот протокол тот же класс, что и [MediaBridge]; не реализует — автобитрейт работает как раньше.
 *
 * Зовётся с фонового потока и только когда что-то меняется. На новое соединение мост приходит с обычным звуком и живой картинкой.
 */
public interface BridgeVoiceFirst {

    /** Битрейт звука на лету. Частота, каналы и формат те же: иначе у зрителя щёлкнет или сломается декодер. */
    public fun setAudioBitrate(kbps: Int)

    /** Битрейт, с которым звук идёт на самом деле. По нему считают, сколько места осталось видео. */
    public fun audioBitrateKbps(): Int

    /**
     * true — подавать в кодер один и тот же кадр восемь раз в секунду, false — снова кадры камеры. Отправку видео не
     * останавливать: без него у зрителя пропадёт и звук.
     */
    public fun setStillPicture(still: Boolean)
}

internal class BridgeVoiceFirstTract(private val bridge: BridgeVoiceFirst) : VoiceFirstTract {
    private var applied = Sparing.None

    val stillPicture: Boolean get() = applied.stillPicture
    val audioKbps: Int get() = bridge.audioBitrateKbps()

    override fun apply(sparing: Sparing) {
        val old = applied
        applied = sparing
        if (sparing.thinAudio != old.thinAudio) bridge.setAudioBitrate(if (sparing.thinAudio) THIN_AUDIO_KBPS else AUDIO_KBPS)
        if (sparing.stillPicture != old.stillPicture) bridge.setStillPicture(sparing.stillPicture)
    }
}
