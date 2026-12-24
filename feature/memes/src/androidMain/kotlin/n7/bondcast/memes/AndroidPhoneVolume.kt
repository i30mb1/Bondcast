package n7.bondcast.memes

import android.media.AudioDeviceInfo
import android.media.AudioManager
import n7.bondcast.logging.Log

internal class AndroidPhoneVolume(private val audio: AudioManager) : PhoneVolume {

    override val isSpeakers: Boolean get() = !audio.isVolumeFixed && audio.hasOnlyOwnOutputs()

    override val max: Int get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override var level: Int
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(value) {
            // режим «Не беспокоить» может запретить. Мем тогда сыграет с той громкостью, что есть
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0) }
                .onFailure { Log.w("Memes", "громкость телефона не меняется", it) }
        }
}

/** Наушников, колонки и телевизора нет: звук идёт из самого телефона. */
internal fun AudioManager.hasOnlyOwnOutputs(): Boolean = getDevices(AudioManager.GET_DEVICES_OUTPUTS).all { it.type in OWN_OUTPUTS }

private val OWN_OUTPUTS = setOf(
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
    AudioDeviceInfo.TYPE_TELEPHONY,
    AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
)
