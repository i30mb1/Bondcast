package n7.bondcast.stream

import n7.srtla.scheduler.Transport

/** Главное о связи одной строкой — заголовок окна «Связь». */
internal enum class LinkHeadline {
    IDLE,
    CONNECTING,

    /** В этот раз эфир ещё ни разу не вышел: «оборвалась» было бы неправдой. */
    NO_CONNECTION,
    BROKEN,

    /** Эфир шёл, а сетей у телефона не осталось: обрыв ещё не замечен, но сказать «отлично» уже нельзя. */
    NO_NETWORK,

    /** Сети есть, а сервер не отвечает ни через одну: дело в нём, а не в Wi-Fi кафе. */
    SERVER_SILENT,
    WEAK,

    /** Одна из сетей не помогает, эфир держит другая. */
    NO_USE,

    /** Эфир хорош, но держится на одном Wi-Fi: сотовой телефон не даёт, и за дверью всё оборвётся. */
    ONLY_WIFI,
    GOOD,
}

/** Кроме Wi-Fi у эфира ничего нет. С одной сотовой — обычная прогулка, о ней не предупреждаем. */
internal fun onlyWifi(networks: Set<Transport>): Boolean = networks.singleOrNull() == Transport.WIFI

/** @param bonded в этом эфире сети уже были видны по отдельности. Без этого пустой список значит «бондинга нет», а не «сетей нет». */
internal fun linkHeadline(
    phase: StreamPhase,
    signal: LinkSignal,
    reached: Boolean,
    bonded: Boolean,
    states: Collection<NetworkState>,
    weak: Boolean,
    onlyWifi: Boolean,
): LinkHeadline = when {
    phase == StreamPhase.Idle -> LinkHeadline.IDLE
    phase is StreamPhase.Retrying || signal == LinkSignal.BAD -> if (reached) LinkHeadline.BROKEN else LinkHeadline.NO_CONNECTION
    phase !is StreamPhase.Live -> LinkHeadline.CONNECTING
    bonded && states.isEmpty() -> LinkHeadline.NO_NETWORK
    bonded && states.all { it == NetworkState.SILENT } -> LinkHeadline.SERVER_SILENT
    bonded && states.none { it.connected } -> LinkHeadline.CONNECTING
    weak -> LinkHeadline.WEAK
    states.any { it == NetworkState.SILENT } -> LinkHeadline.NO_USE
    bonded && onlyWifi -> LinkHeadline.ONLY_WIFI
    else -> LinkHeadline.GOOD
}
