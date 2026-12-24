package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import n7.bondcast.stream.ViewerPicture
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
import n7.bondcast.ui.street.upper
import n7.bondcast.ui.words
import n7.srtla.scheduler.Transport
import org.jetbrains.compose.resources.stringResource

/**
 * Окно «Связь»: какую картинку видят зрители, не пора ли отойти и какие сети несут эфир.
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
    val picture by watch.picture.collectAsState()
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
            // битрейт ещё разгоняется или сеть средняя: «отличная» рядом с жёлтой полоской было бы неправдой
            LinkHeadline.GOOD -> stringResource(if ((picture ?: ViewerPicture.GREAT) >= ViewerPicture.GOOD) Res.string.link_title_good else Res.string.link_title)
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
                picture?.let { Picture(it) }
                if (headline == LinkHeadline.WEAK) Note(stringResource(Res.string.link_weak))
                if (!view.bonded) OneNetwork(view.singleBytes)
                if (headline == LinkHeadline.ONLY_WIFI) Note(stringResource(Res.string.notice_no_cellular))
            }
        }
        if (qrAddsNetwork && rows.isEmpty() && reached) Note(stringResource(Res.string.link_add_network))
        val held = states.any { it.connected }
        if (rows.isNotEmpty()) Networks(rows, held, onAir = phase != StreamPhase.Idle, expert)
        if (expert) ExpertStats(controller)
    }
}

/**
 * Снимок на одну секунду. Когда эфир идёт одним соединением ([bonded] = false), сетей по отдельности не видно, и есть только
 * [singleBytes] на всё вместе.
 */
private data class LinkView(val summary: LinkSummary, val bonded: Boolean, val singleBytes: Long)

private fun read(controller: StreamController, watch: LinkWatch) = LinkView(
    summary = linkSummary(controller.links.value, watch.networks.value, controller.traffic.snapshot()),
    bonded = watch.bonded.value,
    singleBytes = watch.singleBytes,
)

/** Главное в окне: по этой полоске решают, оставаться на месте или отойти. */
@Composable
private fun Picture(picture: ViewerPicture) {
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.picture_label), color = DiscordColors.textSecondary, style = streetBody, modifier = Modifier.padding(end = 10.dp))
            Text(stringResource(picture.word).upper(), color = picture.color, style = streetRow)
        }
        PictureBar(picture, height = 12.dp, unlit = DiscordColors.iconBorder, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun OneNetwork(carried: Long) {
    Note(stringResource(Res.string.link_one_network))
    if (carried > 0) Note(stringResource(Res.string.network_carried, bytesText(carried)))
}

/** Эфира нет: итог прошедшего, а до первого — что тут будет. */
@Composable
private fun Finished(view: LinkView, reached: Boolean) {
    Note(
        when {
            view.summary.rows.isNotEmpty() -> stringResource(Res.string.link_after)
            !reached -> stringResource(Res.string.link_idle)
            view.singleBytes > 0 -> stringResource(Res.string.link_after_one, bytesText(view.singleBytes))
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

/** @param held эфир держит хотя бы одна сеть. Не держит никакая — виноват сервер, и советы про кафе под каждой сетью лишние. */
@Composable
private fun Networks(rows: List<NetworkRow>, held: Boolean, onAir: Boolean, expert: Boolean) {
    Column(
        Modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape).padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        for (row in rows) NetworkLine(row, held, onAir, expert)
    }
}

/** Одна сеть — одна строка: какую часть эфира она несёт. Мегабайты новичку — только мобильные: за них платят. */
@Composable
private fun NetworkLine(row: NetworkRow, held: Boolean, onAir: Boolean, expert: Boolean) {
    val name = stringResource(row.network.words.name)
    val carried = if (row.bytes == 0L || onAir && !expert && row.network != Transport.CELLULAR) null else bytesText(row.bytes)
    val status = when (row.state) {
        NetworkState.WORKS -> stringResource(Res.string.network_percent, row.percent)
        NetworkState.SPARE -> stringResource(Res.string.network_state_spare)
        NetworkState.CONNECTING -> stringResource(Res.string.network_state_connecting)
        NetworkState.SILENT -> stringResource(Res.string.network_state_silent)
        null -> if (onAir) stringResource(Res.string.network_state_gone) else null
    }
    val speed = if (expert && row.state == NetworkState.WORKS) stringResource(Res.string.unit_mbps, formatDecimal(row.tenths / 10.0, 1)) else null
    val why = if (row.state != NetworkState.SILENT || !held) {
        null
    } else {
        stringResource(if (row.network == Transport.WIFI) Res.string.network_why_silent_wifi else Res.string.network_why_silent)
    }
    val color = when (row.state) {
        NetworkState.WORKS -> Color.White
        NetworkState.SILENT -> DiscordColors.yellow
        else -> DiscordColors.textSecondary
    }
    val spoken = listOfNotNull(
        name,
        if (row.state == NetworkState.WORKS) stringResource(Res.string.network_percent_spoken, row.percent) else status,
        speed,
        carried,
        why,
    ).joinToString()
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // при крупном шрифте состояние уходит под имя: вдвоём в строке они не помещаются
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NetworkIcon(row.network, if (row.state == NetworkState.SILENT) DiscordColors.yellow else Color.White, Modifier.size(18.dp))
                Text(name, color = Color.White, style = streetBody, fontWeight = FontWeight.Bold)
                if (carried != null && status != null) Note(carried)
            }
            // и скорость, и проценты в строку не влезут: эксперту нужнее скорость
            Text(speed ?: status ?: carried.orEmpty(), color = color, style = streetBody, fontWeight = if (row.state == NetworkState.WORKS) FontWeight.Bold else null)
        }
        if (why != null) Note(why)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = DiscordColors.textSecondary, style = streetBody)
}

/** Десятичные мегабайты — в них же считает трафик и сам телефон, и оператор. */
@Composable
internal fun bytesText(count: Long): String = when {
    count < MB -> stringResource(Res.string.unit_mb_less)
    count < GB -> stringResource(Res.string.unit_mb, (count / MB).toInt())
    else -> stringResource(Res.string.unit_gb, formatDecimal(count.toDouble() / GB, 1))
}

private const val MB = 1_000_000L
private const val GB = 1_000_000_000L
private const val REFRESH_MS = 1_000L
