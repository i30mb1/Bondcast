package n7.bondcast.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import n7.bondcast.home.HomeRoute
import n7.bondcast.memes.serverTalk
import n7.bondcast.settings.SettingsRepository

public fun voice(context: Context, settings: SettingsRepository, homeRoute: HomeRoute): Voice =
    voice(settings, serverTalk(homeRoute), AndroidPhoneVoice(context.applicationContext, Dispatchers.IO))

/** Только голос телефона, без сети. */
public fun phoneVoice(context: Context): Voice =
    voice({ _, _ -> ComputerReply.Unavailable("не спрашиваем") }, AndroidPhoneVoice(context.applicationContext, Dispatchers.IO))
