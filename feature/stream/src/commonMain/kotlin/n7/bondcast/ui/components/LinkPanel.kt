package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.LinkHeadline
import n7.bondcast.stream.LinkSummary
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.NetworkRow
import n7.bondcast.stream.NetworkState
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.connected
import n7.bondcast.stream.linkHeadline
import n7.bondcast.stream.linkSummary
import n7.bondcast.stream.onlyWifi
import n7.bondcast.ui.NetworkIcon
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetPanelScaffold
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
    trouble: ServerTrouble?,
    /** Сеть у эфира одна, но код из панели сервера добавит вторую. */
    qrAddsNetwork: Boolean,
    expert: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase by controller.phase.collectAsState()
    val weak by watch.weak.collectAsState()
    val signal by watch.signal.collectAsState()
    val reached by watch.reached.collectAsState()
    val view by produceState(read(controller, watch), controller, watch) {
        while (true) {
            delay(REFRESH_MS)
            value = read(controller, watch)
        }
    }
    val rows = view.summary.rows
    val states = rows.mapNotNull { it.state }
    val networks = rows.filter { it.state != null }.mapTo(mutableSetOf()) { it.network }
    val headline = linkHeadline(phase, signal, reached, view.bonded, states, weak, onlyWifi(networks))
    StreetPanelScaffold(
        title = when (headline) {
            LinkHeadline.IDLE -> stringResource(Res.string.link_title)
            LinkHeadline.CONNECTING -> stringResource(Res.string.link_title_connecting)
            LinkHeadline.NO_CONNECTION -> stringResource(Res.string.link_title_no_connection)
            LinkHeadline.BROKEN -> stringResource(Res.string.link_title_broken)
            LinkHeadline.NO_NETWORK -> stringResource(Res.string.link_title_no_network)
            LinkHeadline.SERVER_SILENT -> stringResource(Res.string.stream_trouble_silent_title)
            LinkHeadline.WEAK -> stringResource(Res.string.link_title_weak)
            LinkHeadline.NO_USE ->
                stringResource(Res.string.notice_no_use, stringResource(rows.first { it.state == NetworkState.SILENT }.network.words.name))
            LinkHeadline.ONLY_WIFI -> stringResource(Res.string.notice_only_wifi)
            LinkHeadline.GOOD -> stringResource(Res.string.link_title_good)
        },
        onClose = onClose,
        modifier = modifier,
    ) {
        when (headline) {
            LinkHeadline.IDLE -> Finished(view, reached)
            LinkHeadline.CONNECTING -> Note(stringResource(Res.string.link_connecting))
            // карточка с причиной лежит на кадре под этим же окном, и прочесть её там нельзя
            LinkHeadline.NO_CONNECTION -> Reason(trouble, stringResource(Res.string.link_no_connection))
            LinkHeadline.BROKEN -> Reason(trouble, stringResource(Res.string.link_broken))
            LinkHeadline.NO_NETWORK -> Note(stringResource(Res.string.link_no_network))
            LinkHeadline.SERVER_SILENT -> Note(stringResource(Res.string.link_server_silent))
            LinkHeadline.WEAK, LinkHeadline.NO_USE, LinkHeadline.ONLY_WIFI, LinkHeadline.GOOD -> {
                if (view.bonded) Speed(view.summary) else OneNetwork(view)
                if (headline == LinkHeadline.WEAK) Note(stringResource(Res.string.link_weak))
                if (headline == LinkHeadline.ONLY_WIFI) Note(stringResource(Res.string.notice_no_cellular))
            }
        }
        if (qrAddsNetwork && rows.isEmpty() && reached) Note(stringResource(Res.string.link_add_network))
        val held = states.any { it.connected }
        for (row in rows) NetworkCard(row, held, onAir = phase != StreamPhase.Idle)
        if (expert) ExpertStats(controller)
    }
}

/**
 * Снимок на одну секунду. Когда эфир идёт одним соединением ([bonded] = false), сетей по отдельности не видно, и есть только
 * [singleTenths] и [singleBytes] на всё вместе; null — нет и этого, как у Twitch напрямую.
 */
private data class LinkView(val summary: LinkSummary, val bonded: Boolean, val singleTenths: Int?, val singleBytes: Long)

private fun read(controller: StreamController, watch: LinkWatch) = LinkView(
    summary = linkSummary(controller.links.value, watch.networks.value, controller.traffic.snapshot()),
    bonded = watch.bonded.value,
    singleTenths = controller.stats.value?.let { (it.sendRateKbps + 50) / 100 },
    singleBytes = watch.singleBytes,
)

@Composable
private fun Speed(summary: LinkSummary) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        SpeedText(summary.tenths)
        Note(
            stringResource(
                when (summary.carrying) {
                    0, 1 -> Res.string.link_through_one
                    2 -> Res.string.link_through_two
                    else -> Res.string.link_through_many
                },
            ),
        )
    }
}

@Composable
private fun OneNetwork(view: LinkView) {
    if (view.singleTenths == null) {
        Note(stringResource(Res.string.link_one_network))
        return
    }
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SpeedText(view.singleTenths)
        Note(stringResource(Res.string.link_through_phone_choice))
        if (view.singleBytes > 0) Note(stringResource(Res.string.network_carried, bytes(view.singleBytes)))
    }
}

/** Эфира нет: итог прошедшего, а до первого — что тут будет. */
@Composable
private fun Finished(view: LinkView, reached: Boolean) {
    Note(
        when {
            view.summary.rows.isNotEmpty() -> stringResource(Res.string.link_after)
            !reached -> stringResource(Res.string.link_idle)
            view.singleBytes > 0 -> stringResource(Res.string.link_after_one, bytes(view.singleBytes))
            else -> stringResource(Res.string.link_after_unknown)
        },
    )
}

@Composable
private fun Reason(trouble: ServerTrouble?, unknown: String) {
    if (trouble == null) {
        Note(unknown)
        return
    }
    val (title, text) = trouble.words
    Text(stringResource(title), color = Color.White, style = streetBody, fontWeight = FontWeight.Bold)
    Note(stringResource(text))
}

@Composable
private fun SpeedText(tenths: Int) {
    Text(speed(tenths), color = Color.White, style = streetValue.copy(fontSize = 27.sp))
}

/** @param held эфир держит хотя бы одна сеть. Не держит никакая — виноват сервер, и советы про кафе под каждой сетью лишние. */
@Composable
private fun NetworkCard(row: NetworkRow, held: Boolean, onAir: Boolean) {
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
        NetworkState.SILENT -> if (!held) null else stringResource(if (row.network == Transport.WIFI) Res.string.network_why_silent_wifi else Res.string.network_why_silent)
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
        // при крупном шрифте состояние уходит под имя: вдвоём в строке они не помещаются
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                NetworkIcon(row.network, if (row.state == NetworkState.SILENT) DiscordColors.yellow else Color.White, Modifier.size(22.dp))
                Text(name.upper(), color = Color.White, style = NameStyle)
            }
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
