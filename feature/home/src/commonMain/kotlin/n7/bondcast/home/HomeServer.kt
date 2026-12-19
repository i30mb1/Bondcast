package n7.bondcast.home

/**
 * Сервер стримера: где он может быть в домашней сети, где его искать снаружи и чем он докажет, что это он.
 *
 * Порты дома — собственные порты сервера, а снаружи их мог переназначить роутер.
 */
public data class HomeServer(
    val hosts: List<String>,
    val outsideHost: String,
    val outsidePort: Int,
    val password: String,
    val homePort: Int = HOME_PORT,
) {
    /** Настройки попадают в журнал, а его отправляют письмом. */
    override fun toString(): String = "HomeServer(hosts=$hosts, outside=$outsideHost:$outsidePort)"
}

/** Бондинг — UDP, проверка и данные об эфире — TCP, номер один. */
public const val HOME_PORT: Int = 5000

/** Порт прямого SRT на самом сервере. */
public const val HOME_SRT_PORT: Int = 10080

/**
 * Домашние адреса из строки: через запятую, если у компьютера и кабель, и Wi-Fi.
 *
 * Только частные IPv4 (RFC 1918). Адрес приходит из QR-кода и от сервера, и посторонний в этом списке увёл бы телефон
 * проверять чужие адреса в интернете.
 */
public fun homeAddresses(text: String): List<String> = homeAddresses(text.split(',', ';', ' '))

public fun homeAddresses(hosts: List<String>): List<String> =
    hosts.map(String::trim).filter(::isPrivateIpv4).distinct().take(MAX_HOSTS)

private fun isPrivateIpv4(host: String): Boolean {
    val octets = host.split('.').map { part -> part.takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt() ?: -1 }
    if (octets.size != 4 || octets.any { it !in 0..255 }) return false
    val (a, b) = octets
    return a == 10 || a == 172 && b in 16..31 || a == 192 && b == 168
}

private const val MAX_HOSTS = 4
