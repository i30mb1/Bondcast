package n7.bondcast

import android.content.Intent
import n7.bondcast.settings.StreamSettings

/**
 * Настройки и запуск эфира с компьютера, для проверок:
 * adb shell am start -n n7.bondcast/.MainActivity --ez autostart true \
 *   --ez cfg_bonding true --es cfg_srtla_host 192.168.31.133 --ei cfg_srtla_port 5000
 * Эффект на лице без эфира и награды: --es face vomit (или rainbow, hole, gum, midas, crazy, rage, cry, tipsy), минуту ищет лицо и играет трижды.
 * Из чего собрать — через двоеточие: --es face rage:steam,fire,horns
 */
internal fun launchOverride(intent: Intent?): LaunchOverride? = intent?.let {
    LaunchOverride(
        autostart = it.getBooleanExtra("autostart", false),
        change = if (SEED_KEYS.any(it::hasExtra)) { current -> current.seededFrom(it) } else null,
        face = it.getStringExtra("face"),
    )
}

private val SEED_KEYS = listOf(
    "cfg_host",
    "cfg_port",
    "cfg_stream_name",
    "cfg_bonding",
    "cfg_srtla_host",
    "cfg_srtla_port",
    "cfg_home_host",
    "cfg_server_password",
)

private fun StreamSettings.seededFrom(intent: Intent): StreamSettings = copy(
    host = intent.getStringExtra("cfg_host") ?: host,
    port = intent.getIntExtra("cfg_port", port),
    streamName = intent.getStringExtra("cfg_stream_name") ?: streamName,
    bondingEnabled = intent.getBooleanExtra("cfg_bonding", bondingEnabled),
    srtlaHost = intent.getStringExtra("cfg_srtla_host") ?: srtlaHost,
    srtlaPort = intent.getIntExtra("cfg_srtla_port", srtlaPort),
    homeHost = intent.getStringExtra("cfg_home_host") ?: homeHost,
    telemetryPassword = intent.getStringExtra("cfg_server_password") ?: telemetryPassword,
    onboardingCompleted = true,
)
