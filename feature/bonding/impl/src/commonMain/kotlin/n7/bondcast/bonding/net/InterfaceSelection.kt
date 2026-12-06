package n7.bondcast.bonding.net

import n7.srtla.scheduler.Transport

/*
 * Выбор сетевых интерфейсов под линки бондинга по списку getifaddrs (iOS, Darwin).
 * Чистая логика без указателей лежит в commonMain, чтобы тесты шли на хосте,
 * а не только компилировались под iOS. Android её не использует — там линки даёт ConnectivityManager.
 */

internal enum class IpFamily { V4, V6 }

/** Одна запись getifaddrs, уже без указателей. [family] и [address] — null у не-IP записей (AF_LINK). */
internal data class InterfaceEntry(
    val name: String,
    val up: Boolean,
    val running: Boolean,
    val loopback: Boolean,
    val family: IpFamily?,
    val address: String?,
)

/**
 * Интерфейс, на котором стоит поднять линк: семейство адресов выбрано под сервер.
 * [key] меняется вместе с адресом — сменился адрес (переподключилась сотовая), значит,
 * старый сокет мёртв и линк надо пересоздать, как новый Network на Android.
 */
internal data class LinkCandidate(
    val name: String,
    val transport: Transport,
    val family: IpFamily,
    val address: String,
) {
    val key: String get() = "$name/$address"
}

/**
 * Транспорт по имени интерфейса Darwin: `pdp_ip*` — сотовая, `en0` — Wi-Fi на iPhone,
 * прочие `en*` — проводные (USB-Ethernet). Всё остальное (lo, utun, ipsec, awdl, llw,
 * bridge, anpi, ap и т.п.) для бондинга не годится — null.
 */
internal fun transportOfInterface(name: String): Transport? = when {
    name.startsWith(CELLULAR_PREFIX) && name.length > CELLULAR_PREFIX.length &&
        name.substring(CELLULAR_PREFIX.length).all(Char::isDigit) -> Transport.CELLULAR
    name == WIFI_NAME -> Transport.WIFI
    name.startsWith(ETHERNET_PREFIX) && name.length > ETHERNET_PREFIX.length &&
        name.substring(ETHERNET_PREFIX.length).all(Char::isDigit) -> Transport.ETHERNET
    else -> null
}

/** Локальный адрес канала (169.254/16, fe80::/10): в интернет через него не выйти. */
internal fun isLinkLocal(family: IpFamily, address: String): Boolean = when (family) {
    IpFamily.V4 -> address.startsWith("169.254.")
    IpFamily.V6 -> address.lowercase().let { a ->
        a.startsWith("fe8") || a.startsWith("fe9") || a.startsWith("fea") || a.startsWith("feb")
    }
}

/**
 * Кандидаты в линки: интерфейс поднят (UP и RUNNING), не loopback, известного транспорта
 * и с пригодным адресом того же семейства, что и у сервера. IPv4 предпочтительнее, если он есть
 * и у интерфейса, и у сервера. Порядок — как в выдаче getifaddrs, по одному кандидату на имя.
 */
internal fun selectLinkCandidates(
    entries: List<InterfaceEntry>,
    serverFamilies: Set<IpFamily>,
): List<LinkCandidate> {
    // имя → первый пригодный адрес каждого семейства
    val v4 = LinkedHashMap<String, String>()
    val v6 = LinkedHashMap<String, String>()
    val order = LinkedHashSet<String>()
    for (entry in entries) {
        if (!entry.up || !entry.running || entry.loopback) continue
        val family = entry.family ?: continue
        val address = entry.address ?: continue
        if (transportOfInterface(entry.name) == null) continue
        if (isLinkLocal(family, address)) continue
        val map = if (family == IpFamily.V4) v4 else v6
        if (entry.name !in map) map[entry.name] = address
        order.add(entry.name)
    }
    return order.mapNotNull { name ->
        val transport = transportOfInterface(name) ?: return@mapNotNull null
        when {
            IpFamily.V4 in serverFamilies && name in v4 -> LinkCandidate(name, transport, IpFamily.V4, v4.getValue(name))
            IpFamily.V6 in serverFamilies && name in v6 -> LinkCandidate(name, transport, IpFamily.V6, v6.getValue(name))
            else -> null
        }
    }
}

private const val CELLULAR_PREFIX = "pdp_ip"
private const val WIFI_NAME = "en0"
private const val ETHERNET_PREFIX = "en"
