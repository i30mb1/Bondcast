package n7.bondcast.settings

/**
 * Пойдёт ли приложение в домашнюю сеть с этими настройками. Android 17 без отдельного разрешения
 * туда не пускает, причём молча: соединение просто зависает. Спрашиваем только тех, кому это нужно, —
 * с одним внешним адресом разрешение ни к чему.
 */
public val StreamSettings.usesLocalNetwork: Boolean
    get() = needsLocalNetwork || homeServer != null || memesAtHome

/**
 * Мемы забирают со своего сервера и тогда, когда эфир идёт в Twitch напрямую. Без пароля сервер телефону ничего не отдаст,
 * поэтому и доступ просить незачем.
 */
private val StreamSettings.memesAtHome: Boolean
    get() {
        if (!twitchDirectEnabled || !memesEnabled || telemetryPassword.isBlank()) return false
        val own = copy(twitchDirectEnabled = false)
        return own.homeServer != null || own.telemetryAddress?.let { isLocalNetworkHost(it.host) } == true
    }

/**
 * Без домашней сети не обойтись: сервер или пульт OBS только там. Если есть и внешний адрес, отказ ничего не ломает,
 * и пугать человека нечем.
 */
public val StreamSettings.needsLocalNetwork: Boolean
    get() {
        val server = when {
            twitchDirectEnabled -> ""
            bondingEnabled -> srtlaHost
            else -> host
        }
        return isLocalNetworkHost(server) || usesObsDirectly && isLocalNetworkHost(obsHost)
    }

/** Список адресов — из определения домашней сети в Android, сам телефон (127.0.0.1) к ней не относится. */
public fun isLocalNetworkHost(host: String): Boolean {
    val name = host.trim().removeSurrounding("[", "]").substringBefore('%').trimEnd('.').lowercase()
    if (name.isEmpty() || name == "localhost") return false
    if (':' in name) return isLocalIpv6(name)
    val parts = name.split('.')
    val octets = parts.map { it.toIntOrNull() ?: -1 }
    if (parts.size == 4 && octets.all { it in 0..255 }) return isLocalIpv4(octets)
    // имя без точек (my-pc) и домашние зоны роутеров знает только домашняя сеть
    return parts.size == 1 || LOCAL_ZONES.any { name.endsWith(it) }
}

private fun isLocalIpv4(octets: List<Int>): Boolean {
    val (a, b) = octets
    return a == 10 ||
        a == 172 && b in 16..31 ||
        a == 192 && b == 168 ||
        a == 169 && b == 254 ||
        a == 100 && b in 64..127
}

private fun isLocalIpv6(address: String): Boolean {
    if (address.startsWith("::ffff:") && '.' in address) return isLocalNetworkHost(address.removePrefix("::ffff:"))
    val first = address.substringBefore(':').toIntOrNull(16) ?: return false
    return first in 0xfe80..0xfebf || first in 0xfc00..0xfdff
}

private val LOCAL_ZONES = listOf(".local", ".lan", ".home", ".internal", ".home.arpa")
