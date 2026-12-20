package n7.bondcast.ui

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.NETWORK_ORDER
import n7.srtla.scheduler.Transport
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Имя сети во всех падежах, какие нужны запискам. Собирать их из окончаний нельзя: в английском их нет, а в русском они у
 * каждой сети свои.
 */
internal class NetworkWords(val name: StringResource, val inList: StringResource, val via: StringResource, val feminine: Boolean)

internal val Transport.words: NetworkWords
    get() = when (this) {
        Transport.WIFI -> NetworkWords(Res.string.network_wifi, Res.string.network_wifi, Res.string.network_wifi, feminine = false)
        Transport.CELLULAR -> NetworkWords(Res.string.network_cellular, Res.string.network_cellular_list, Res.string.network_cellular_via, feminine = true)
        Transport.ETHERNET -> NetworkWords(Res.string.network_cable, Res.string.network_cable_list, Res.string.network_cable_list, feminine = false)
        Transport.RELAY -> NetworkWords(Res.string.network_relay, Res.string.network_relay, Res.string.network_relay, feminine = false)
        Transport.UNKNOWN -> NetworkWords(Res.string.network_other, Res.string.network_other_list, Res.string.network_other_via, feminine = true)
    }

/** «Wi-Fi и сотовая», «Wi-Fi, кабель и сотовая». */
@Composable
internal fun Set<Transport>.listed(word: (NetworkWords) -> StringResource): String {
    val names = sortedBy(NETWORK_ORDER::indexOf).map { stringResource(word(it.words)) }
    if (names.size < 2) return names.firstOrNull().orEmpty()
    return stringResource(Res.string.network_and, names.dropLast(1).joinToString(), names.last())
}

@Composable
internal fun NetworkIcon(network: Transport, color: Color, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(
            when (network) {
                Transport.WIFI -> Res.drawable.wifi
                Transport.CELLULAR -> Res.drawable.cellular
                Transport.ETHERNET, Transport.RELAY, Transport.UNKNOWN -> Res.drawable.network
            },
        ),
        contentDescription = null,
        tint = color,
        modifier = modifier,
    )
}
