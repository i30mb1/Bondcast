package n7.bondcast.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import n7.bondcast.home.HomeServer
import n7.bondcast.home.homeAddresses

/** Имя файла настроек: на Android — files/datastore/stream_settings.preferences_pb, как и раньше. */
internal const val SETTINGS_STORE_NAME = "stream_settings"

/** Хранилище настроек эфира. Создаётся платформенной фабрикой `SettingsRepository(...)`. */
public class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    val settings: Flow<StreamSettings> = dataStore.data.map { preferences ->
        val default = StreamSettings()
        val passphrase = preferences[PASSPHRASE] ?: default.passphrase
        val fps = preferences[FPS] ?: default.fps
        val latencyMs = preferences[LATENCY_MS] ?: default.latencyMs
        val bondingEnabled = preferences[BONDING_ENABLED] ?: default.bondingEnabled
        val obsEnabled = preferences[OBS_ENABLED] ?: default.obsEnabled
        // адрес эмулятора раньше стоял сам собой и сохранялся вместе со всем остальным: человек видел чужие цифры в поле адреса,
        // а приложение просило доступ к домашней сети, где у него ничего нет. С кодом из панели он настоящий
        val ownAddresses = preferences[ADDRESSES_OWN] == true || bondingEnabled || !preferences[TELEMETRY_PASSWORD].isNullOrEmpty()
        fun address(key: Preferences.Key<String>): String? = preferences[key]?.takeIf { ownAddresses || it != OLD_DEFAULT_HOST }
        val twitchIngestUrl = preferences[TWITCH_INGEST_URL] ?: default.twitchIngestUrl
        // до появления явного переключателя режим угадывали по «продвинутости» настроек —
        // оставляем эту эвристику как фолбэк для тех, кто ещё ни разу не тронул переключатель
        val legacyExpertGuess = bondingEnabled || obsEnabled || passphrase.isNotBlank() ||
            latencyMs != default.latencyMs || fps >= 60 || twitchIngestUrl != default.twitchIngestUrl
        StreamSettings(
            host = address(HOST) ?: default.host,
            port = preferences[PORT] ?: default.port,
            streamName = preferences[STREAM_NAME] ?: default.streamName,
            passphrase = passphrase,
            width = preferences[WIDTH] ?: default.width,
            height = preferences[HEIGHT] ?: default.height,
            fps = fps,
            videoCodec = preferences[VIDEO_CODEC]
                ?.let { name -> VideoCodec.entries.firstOrNull { it.name == name } }
                ?: default.videoCodec,
            videoBitrateKbps = preferences[VIDEO_BITRATE_KBPS] ?: default.videoBitrateKbps,
            bitrateChosen = preferences[BITRATE_CHOSEN] ?: default.bitrateChosen,
            abrEnabled = preferences[ABR_ENABLED] ?: default.abrEnabled,
            minVideoBitrateKbps = preferences[MIN_VIDEO_BITRATE_KBPS] ?: default.minVideoBitrateKbps,
            latencyMs = latencyMs,
            bondingEnabled = bondingEnabled,
            srtlaHost = address(SRTLA_HOST) ?: default.srtlaHost,
            srtlaPort = preferences[SRTLA_PORT] ?: default.srtlaPort,
            homeHost = preferences[HOME_HOST] ?: default.homeHost,
            obsEnabled = obsEnabled,
            obsHost = address(OBS_HOST) ?: default.obsHost,
            obsPort = preferences[OBS_PORT] ?: default.obsPort,
            obsPassword = preferences[OBS_PASSWORD] ?: default.obsPassword,
            chatEnabled = preferences[CHAT_ENABLED] ?: default.chatEnabled,
            chatChannel = preferences[CHAT_CHANNEL] ?: default.chatChannel,
            // до 1.1.2 чужой канал лежал только в chat_channel
            chatOtherChannel = preferences[CHAT_OTHER_CHANNEL] ?: preferences[CHAT_CHANNEL] ?: default.chatOtherChannel,
            chatShowNicknames = preferences[CHAT_SHOW_NICKNAMES] ?: default.chatShowNicknames,
            chatShowBadges = preferences[CHAT_SHOW_BADGES] ?: default.chatShowBadges,
            chatHideCommands = preferences[CHAT_HIDE_COMMANDS] ?: default.chatHideCommands,
            chatFontSizeSp = preferences[CHAT_FONT_SIZE_SP] ?: default.chatFontSizeSp,
            chatOpacityPercent = preferences[CHAT_OPACITY_PERCENT] ?: default.chatOpacityPercent,
            chatMessageLimit = preferences[CHAT_MESSAGE_LIMIT] ?: default.chatMessageLimit,
            chatFadeTopEnabled = preferences[CHAT_FADE_TOP_ENABLED] ?: default.chatFadeTopEnabled,
            chatAutoEraseEnabled = preferences[CHAT_AUTO_ERASE_ENABLED] ?: default.chatAutoEraseEnabled,
            stepsOverlayEnabled = preferences[STEPS_OVERLAY_ENABLED] ?: default.stepsOverlayEnabled,
            stepsOverlayX = preferences[STEPS_OVERLAY_X] ?: default.stepsOverlayX,
            stepsOverlayY = preferences[STEPS_OVERLAY_Y] ?: default.stepsOverlayY,
            stepsBaseline = preferences[STEPS_BASELINE] ?: default.stepsBaseline,
            memesEnabled = preferences[MEMES_ENABLED] ?: default.memesEnabled,
            memesVolume = (preferences[MEMES_VOLUME] ?: default.memesVolume).coerceIn(0f, 1f),
            memesPlace = MemePlace(
                x = (preferences[MEMES_X] ?: default.memesPlace.x).coerceIn(0f, 1f),
                y = (preferences[MEMES_Y] ?: default.memesPlace.y).coerceIn(0f, 1f),
                size = (preferences[MEMES_SIZE] ?: default.memesPlace.size).coerceIn(MemePlace.MIN_SIZE, 1f),
            ),
            donationsEnabled = preferences[DONATIONS_ENABLED] ?: default.donationsEnabled,
            donationsVoice = preferences[DONATIONS_VOICE] ?: default.donationsVoice,
            cardPlace = CardPlace(x = preferences.share(CARD_X, default.cardPlace.x), y = preferences.share(CARD_Y, default.cardPlace.y)),
            onboardingCompleted = preferences[ONBOARDING_COMPLETED] ?: default.onboardingCompleted,
            twitchDirectEnabled = preferences[TWITCH_DIRECT_ENABLED] ?: default.twitchDirectEnabled,
            twitchStreamKey = preferences[TWITCH_STREAM_KEY] ?: default.twitchStreamKey,
            twitchIngestUrl = twitchIngestUrl,
            telemetryEnabled = preferences[TELEMETRY_ENABLED] ?: default.telemetryEnabled,
            telemetryPassword = preferences[TELEMETRY_PASSWORD] ?: default.telemetryPassword,
            expertMode = preferences[EXPERT_MODE] ?: legacyExpertGuess,
        )
    }

    suspend fun save(settings: StreamSettings) {
        dataStore.edit { preferences ->
            preferences[ADDRESSES_OWN] = true
            preferences[HOST] = settings.host
            preferences[PORT] = settings.port
            preferences[STREAM_NAME] = settings.streamName
            preferences[PASSPHRASE] = settings.passphrase
            preferences[WIDTH] = settings.width
            preferences[HEIGHT] = settings.height
            preferences[FPS] = settings.fps
            preferences[VIDEO_CODEC] = settings.videoCodec.name
            preferences[VIDEO_BITRATE_KBPS] = settings.videoBitrateKbps
            preferences[BITRATE_CHOSEN] = settings.bitrateChosen
            preferences[ABR_ENABLED] = settings.abrEnabled
            preferences[MIN_VIDEO_BITRATE_KBPS] = settings.minVideoBitrateKbps
            preferences[LATENCY_MS] = settings.latencyMs
            preferences[BONDING_ENABLED] = settings.bondingEnabled
            preferences[SRTLA_HOST] = settings.srtlaHost
            preferences[SRTLA_PORT] = settings.srtlaPort
            preferences[HOME_HOST] = settings.homeHost
            preferences[OBS_ENABLED] = settings.obsEnabled
            preferences[OBS_HOST] = settings.obsHost
            preferences[OBS_PORT] = settings.obsPort
            preferences[OBS_PASSWORD] = settings.obsPassword
            preferences[CHAT_ENABLED] = settings.chatEnabled
            preferences[CHAT_CHANNEL] = settings.chatChannel
            preferences[CHAT_OTHER_CHANNEL] = settings.chatOtherChannel
            preferences[CHAT_SHOW_NICKNAMES] = settings.chatShowNicknames
            preferences[CHAT_SHOW_BADGES] = settings.chatShowBadges
            preferences[CHAT_HIDE_COMMANDS] = settings.chatHideCommands
            preferences[CHAT_FONT_SIZE_SP] = settings.chatFontSizeSp
            preferences[CHAT_OPACITY_PERCENT] = settings.chatOpacityPercent
            preferences[CHAT_MESSAGE_LIMIT] = settings.chatMessageLimit
            preferences[CHAT_FADE_TOP_ENABLED] = settings.chatFadeTopEnabled
            preferences[CHAT_AUTO_ERASE_ENABLED] = settings.chatAutoEraseEnabled
            preferences[STEPS_OVERLAY_ENABLED] = settings.stepsOverlayEnabled
            preferences[STEPS_OVERLAY_X] = settings.stepsOverlayX
            preferences[STEPS_OVERLAY_Y] = settings.stepsOverlayY
            preferences[STEPS_BASELINE] = settings.stepsBaseline
            preferences[MEMES_ENABLED] = settings.memesEnabled
            preferences[MEMES_VOLUME] = settings.memesVolume
            preferences[MEMES_X] = settings.memesPlace.x
            preferences[MEMES_Y] = settings.memesPlace.y
            preferences[MEMES_SIZE] = settings.memesPlace.size
            preferences[DONATIONS_ENABLED] = settings.donationsEnabled
            preferences[DONATIONS_VOICE] = settings.donationsVoice
            preferences[CARD_X] = settings.cardPlace.x
            preferences[CARD_Y] = settings.cardPlace.y
            preferences[ONBOARDING_COMPLETED] = settings.onboardingCompleted
            preferences[TWITCH_DIRECT_ENABLED] = settings.twitchDirectEnabled
            preferences[TWITCH_STREAM_KEY] = settings.twitchStreamKey
            preferences[TWITCH_INGEST_URL] = settings.twitchIngestUrl
            preferences[TELEMETRY_ENABLED] = settings.telemetryEnabled
            preferences[TELEMETRY_PASSWORD] = settings.telemetryPassword
            preferences[EXPERT_MODE] = settings.expertMode
        }
    }

    /**
     * Сервер назвал другие домашние адреса. Только этот ключ и только если пароль и адреса всё ещё те, с которыми искали:
     * иначе запись вернула бы настройки, которые человек тем временем поменял.
     *
     * @param known сервер, каким его знал поиск до этой новости.
     */
    public suspend fun saveHome(known: HomeServer, hosts: List<String>) {
        dataStore.edit { preferences ->
            val now = homeAddresses(preferences[HOME_HOST].orEmpty()) - known.outsideHost
            val untouched = now.isNotEmpty() && now.toSet() == known.hosts.toSet()
            if (untouched && preferences[TELEMETRY_PASSWORD] == known.password) preferences[HOME_HOST] = hosts.joinToString(",")
        }
    }

    /** Просит панель: остальное человек в это время мог поменять на телефоне. null — не менять. */
    public suspend fun saveDonations(enabled: Boolean?, voice: Boolean?, volume: Float?, place: CardPlace?) {
        dataStore.edit { preferences ->
            enabled?.let { preferences[DONATIONS_ENABLED] = it }
            voice?.let { preferences[DONATIONS_VOICE] = it }
            volume?.let { preferences[MEMES_VOLUME] = it }
            place?.let {
                preferences[CARD_X] = it.x
                preferences[CARD_Y] = it.y
            }
        }
    }

    /** Доля от 0 до 1. Не число — как будто ничего не записано. */
    private fun Preferences.share(key: Preferences.Key<Float>, default: Float): Float =
        (this[key]?.takeIf { it.isFinite() } ?: default).coerceIn(0f, 1f)

    private companion object {
        const val OLD_DEFAULT_HOST = "10.0.2.2"

        /** Адреса записаны уже этой версией: каким бы ни был адрес, его выбрал человек. */
        val ADDRESSES_OWN = booleanPreferencesKey("addresses_own")
        val HOST = stringPreferencesKey("host")
        val PORT = intPreferencesKey("port")
        val STREAM_NAME = stringPreferencesKey("stream_name")
        val PASSPHRASE = stringPreferencesKey("passphrase")
        val WIDTH = intPreferencesKey("width")
        val HEIGHT = intPreferencesKey("height")
        val FPS = intPreferencesKey("fps")
        val VIDEO_CODEC = stringPreferencesKey("video_codec")
        val VIDEO_BITRATE_KBPS = intPreferencesKey("video_bitrate_kbps")
        val BITRATE_CHOSEN = booleanPreferencesKey("bitrate_chosen")
        val ABR_ENABLED = booleanPreferencesKey("abr_enabled")
        val MIN_VIDEO_BITRATE_KBPS = intPreferencesKey("min_video_bitrate_kbps")
        val LATENCY_MS = intPreferencesKey("latency_ms")
        val BONDING_ENABLED = booleanPreferencesKey("bonding_enabled")
        val SRTLA_HOST = stringPreferencesKey("srtla_host")
        val SRTLA_PORT = intPreferencesKey("srtla_port")
        val HOME_HOST = stringPreferencesKey("home_host")
        val OBS_ENABLED = booleanPreferencesKey("obs_enabled")
        val OBS_HOST = stringPreferencesKey("obs_host")
        val OBS_PORT = intPreferencesKey("obs_port")
        val OBS_PASSWORD = stringPreferencesKey("obs_password")
        val CHAT_ENABLED = booleanPreferencesKey("chat_enabled")
        val CHAT_CHANNEL = stringPreferencesKey("chat_channel")
        val CHAT_OTHER_CHANNEL = stringPreferencesKey("chat_other_channel")
        val CHAT_SHOW_NICKNAMES = booleanPreferencesKey("chat_show_nicknames")
        val CHAT_SHOW_BADGES = booleanPreferencesKey("chat_show_badges")
        val CHAT_HIDE_COMMANDS = booleanPreferencesKey("chat_hide_commands")
        val CHAT_FONT_SIZE_SP = intPreferencesKey("chat_font_size_sp")
        val CHAT_OPACITY_PERCENT = intPreferencesKey("chat_opacity_percent")
        val CHAT_MESSAGE_LIMIT = intPreferencesKey("chat_message_limit")
        val CHAT_FADE_TOP_ENABLED = booleanPreferencesKey("chat_fade_top_enabled")
        val CHAT_AUTO_ERASE_ENABLED = booleanPreferencesKey("chat_auto_erase_enabled")
        val STEPS_OVERLAY_ENABLED = booleanPreferencesKey("steps_overlay_enabled")
        val STEPS_OVERLAY_X = floatPreferencesKey("steps_overlay_x")
        val STEPS_OVERLAY_Y = floatPreferencesKey("steps_overlay_y")
        val STEPS_BASELINE = intPreferencesKey("steps_baseline")
        val MEMES_ENABLED = booleanPreferencesKey("memes_enabled")
        val MEMES_VOLUME = floatPreferencesKey("memes_volume")
        val MEMES_X = floatPreferencesKey("memes_x")
        val MEMES_Y = floatPreferencesKey("memes_y")
        val MEMES_SIZE = floatPreferencesKey("memes_size")
        val DONATIONS_ENABLED = booleanPreferencesKey("donations_enabled")
        val DONATIONS_VOICE = booleanPreferencesKey("donations_voice")
        val CARD_X = floatPreferencesKey("card_x")
        val CARD_Y = floatPreferencesKey("card_y")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val TWITCH_DIRECT_ENABLED = booleanPreferencesKey("twitch_direct_enabled")
        val TWITCH_STREAM_KEY = stringPreferencesKey("twitch_stream_key")
        val TWITCH_INGEST_URL = stringPreferencesKey("twitch_ingest_url")
        val TELEMETRY_ENABLED = booleanPreferencesKey("telemetry_enabled")
        val TELEMETRY_PASSWORD = stringPreferencesKey("telemetry_password")
        val EXPERT_MODE = booleanPreferencesKey("expert_mode")
    }
}
