package n7.bondcast.voice

import n7.bondcast.home.HomeRoute
import n7.bondcast.memes.serverTalk
import n7.bondcast.settings.SettingsRepository

public fun voice(settings: SettingsRepository, homeRoute: HomeRoute): Voice = voice(settings, serverTalk(homeRoute), IosPhoneVoice())
