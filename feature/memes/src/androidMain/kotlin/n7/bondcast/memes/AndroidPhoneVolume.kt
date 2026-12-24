package n7.bondcast.memes

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import n7.bondcast.logging.Log

internal class AndroidPhoneVolume(private val audio: AudioManager) : PhoneVolume {

    override val isSpeakers: Boolean get() = !audio.isVolumeFixed && audio.playsFromSpeaker()

    override val max: Int get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override var level: Int
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(value) {
            // режим «Не беспокоить» может запретить. Мем тогда сыграет с той громкостью, что есть
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0) }
                .onFailure { Log.w("Memes", "громкость телефона не меняется", it) }
        }
}

/** Звук идёт из динамика самого телефона, а не в наушники, колонку или телевизор. */
internal fun AudioManager.playsFromSpeaker(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val heard = runCatching { getAudioDevicesForAttributes(MEME_SOUND) }.getOrDefault(emptyList())
        if (heard.isNotEmpty()) return heard.all { it.type in SPEAKERS }
    }
    return getDevices(AudioManager.GET_DEVICES_OUTPUTS).all { it.type in OWN_OUTPUTS }
}

internal val MEME_SOUND: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
    .build()

private val SPEAKERS = setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE)

/** Выходы, которые есть у телефона всегда. FM-радио тоже: у Nothing Phone оно в списке и без наушников. */
private val OWN_OUTPUTS = SPEAKERS + setOf(
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
    AudioDeviceInfo.TYPE_TELEPHONY,
    AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
    AudioDeviceInfo.TYPE_FM,
)
