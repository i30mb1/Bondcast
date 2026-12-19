package n7.bondcast.bonding.net

import n7.bondcast.home.HomeNetwork
import n7.bondcast.home.IosHomeNetwork
import n7.srtla.scheduler.Transport

/** Wi-Fi или кабель телефона — сеть, в которой может быть домашний сервер. null — их нет, только сотовая. */
public fun homeInterface(): HomeNetwork? =
    runCatching { selectLinkCandidates(scanInterfaces(), setOf(IpFamily.V4)) }.getOrDefault(emptyList())
        .firstOrNull { it.transport != Transport.CELLULAR }
        ?.let { IosHomeNetwork(it.name, it.address) }
