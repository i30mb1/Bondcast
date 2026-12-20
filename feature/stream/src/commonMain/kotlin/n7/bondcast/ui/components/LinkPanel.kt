package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.LinkSignal
import n7.bondcast.stream.LinkSummary
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.NetworkRow
import n7.bondcast.stream.NetworkState
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.linkSummary
import n7.bondcast.ui.NetworkIcon
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.shrinkToFit
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetRow
import n7.bondcast.ui.street.streetValue
import n7.bondcast.ui.street.upper
import n7.bondcast.ui.words
import n7.srtla.scheduler.Transport
import org.jetbrains.compose.resources.stringResource

/**
 * Окно «Связь»: сколько уходит, через какие сети и сколько каждая унесла за эфир.
 *
 * Числа собирает само раз в секунду и только пока открыто: закрытое окно не стоит ничего.
 */
@Composable
internal fun LinkPanel(
    controller: StreamController,
    watch: LinkWatch,
    expert: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase by controller.phase.collectAsState()
    val weak by watch.weak.collectAsState()
    val signal by watch.signal.collectAsState()
    val broken = signal == LinkSignal.BAD
    val view by produceState(read(controller, watch), controller, watch) {
        while (true) {
            delay(REFRESH_MS)
            value = read(controller, watch)
        }
    }
    val rows = view.summary.rows
    val silent = rows.find { it.state == NetworkState.SILENT }
    StreetPanelScaffold(
        title = when {
            broken -> stringResource(Res.string.link_title_broken)
            phase == StreamPhase.Idle -> stringResource(Res.string.link_title)
            phase !is StreamPhase.Live -> stringResource(Res.string.link_title_connecting)
            weak -> stringResource(Res.string.link_title_weak)
            silent != null -> stringResource(Res.string.notice_no_use, stringResource(silent.network.words.name))
            else -> stringResource(Res.string.link_title_good)
        },
        onClose = onClose,
        modifier = modifier,
    ) {
        when {
            broken -> Note(stringResource(Res.string.link_broken))
            phase == StreamPhase.Idle -> Note(stringResource(if (rows.isEmpty()) Res.string.link_idle else Res.string.link_after))
            phase !is StreamPhase.Live -> Note(stringResource(Res.string.link_connecting))
            else -> {
                Speed(view)
                if (weak) Note(stringResource(Res.string.link_weak))
            }
        }
        for (row in rows) NetworkCard(row, onAir = phase != StreamPhase.Idle)
        if (expert) ExpertStats(controller)
    }
}

/** Снимок на одну секунду. [single] — скорость, когда сетей по отдельности не видно: эфир идёт одним соединением. */
private data class LinkView(val summary: LinkSummary, val single: Int?)

private fun read(controller: StreamController, watch: LinkWatch): LinkView {
    val summary = linkSummary(controller.links.value, watch.networks.value, controller.traffic.snapshot())
    val single = if (watch.networks.value.isEmpty()) controller.stats.value?.let { (it.sendRateKbps + 50) / 100 } else null
    return LinkView(summary, single)
}

@Composable
private fun Speed(view: LinkView) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(speed(view.single ?: view.summary.tenths), color = Color.White, style = streetValue.copy(fontSize = 27.sp))
        Note(
            stringResource(
                when {
                    view.single != null -> Res.string.link_through_phone_choice
                    view.summary.carrying == 2 -> Res.string.link_through_two
                    view.summary.carrying > 2 -> Res.string.link_through_many
                    else -> Res.string.link_through_one
                },
            ),
        )
    }
}

@Composable
private fun NetworkCard(row: NetworkRow, onAir: Boolean) {
    val name = stringResource(row.network.words.name)
    val status = when (row.state) {
        NetworkState.WORKS -> speed(row.tenths)
        NetworkState.SPARE -> stringResource(Res.string.network_state_spare)
        NetworkState.CONNECTING -> stringResource(Res.string.network_state_connecting)
        NetworkState.SILENT -> stringResource(Res.string.network_state_silent)
        null -> if (onAir) stringResource(Res.string.network_state_gone) else null
    }
    val why = when (row.state) {
        NetworkState.SPARE -> stringResource(Res.string.network_why_spare)
        NetworkState.SILENT -> stringResource(if (row.network == Transport.WIFI) Res.string.network_why_silent_wifi else Res.string.network_why_silent)
        else -> null
    }
    val carried = if (row.bytes == 0L) null else stringResource(
        if (row.network == Transport.CELLULAR) Res.string.network_carried_mobile else Res.string.network_carried,
        bytes(row.bytes),
    )
    val spoken = listOfNotNull(name, status, carried, why).joinToString()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DiscordColors.plate, ChipShape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            NetworkIcon(row.network, if (row.state == NetworkState.SILENT) DiscordColors.yellow else Color.White, Modifier.size(22.dp))
            Text(name.upper(), color = Color.White, style = NameStyle, modifier = Modifier.weight(1f), maxLines = 1, autoSize = NameStyle.shrinkToFit())
            if (status != null) {
                if (row.state == NetworkState.WORKS) {
                    Text(status, color = Color.White, style = streetValue.copy(fontSize = 15.sp))
                } else {
                    Text(status, color = if (row.state == NetworkState.SILENT) DiscordColors.yellow else DiscordColors.textSecondary, style = streetBody)
                }
            }
        }
        if (row.state == NetworkState.WORKS) ShareBar(row.share)
        if (carried != null) Note(carried)
        if (why != null) Note(why)
    }
}

@Composable
private fun ShareBar(share: Float) {
    Box(Modifier.fillMaxWidth().height(6.dp).clip(BarShape).background(DiscordColors.iconBorder)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().background(DiscordColors.accent, BarShape))
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = DiscordColors.textSecondary, style = streetBody)
}

@Composable
private fun speed(tenths: Int): String = stringResource(Res.string.unit_mbps, formatDecimal(tenths / 10.0, 1))

/** Десятичные мегабайты — в них же считает трафик и сам телефон, и оператор. */
@Composable
private fun bytes(count: Long): String = when {
    count < MB -> stringResource(Res.string.unit_mb_less)
    count < GB -> stringResource(Res.string.unit_mb, (count / MB).toInt())
    else -> stringResource(Res.string.unit_gb, formatDecimal(count.toDouble() / GB, 1))
}

private const val MB = 1_000_000L
private const val GB = 1_000_000_000L
private const val REFRESH_MS = 1_000L
private val NameStyle = streetRow.copy(fontSize = 15.sp)
private val BarShape = RoundedCornerShape(2.dp)
