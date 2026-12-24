package n7.bondcast.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import n7.bondcast.memes.ServerTalk
import n7.bondcast.memes.memeServer
import n7.bondcast.settings.SettingsRepository

/** Общая сборка для обеих платформ. */
internal fun voice(settings: SettingsRepository, talk: ServerTalk, phone: PhoneVoice): Voice =
    voice(ComputerVoiceWithLogging(ComputerVoiceImpl({ settings.settings.first().memeServer() }, talk)), phone)

internal fun voice(computer: ComputerVoice, phone: PhoneVoice): Voice =
    VoiceImpl(computer, PhoneVoiceWithLogging(PhoneVoiceWithMutex(phone)), Dispatchers.Default)
