package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.LinkHeadline
import n7.bondcast.stream.LinkSummary
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.NetworkState
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.ViewerPicture
import n7.bondcast.stream.linkHeadline
import n7.bondcast.stream.linkSummary
import n7.bondcast.stream.onlyWifi
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetRow
import n7.bondcast.ui.street.upper
import n7.bondcast.ui.words
import org.jetbrains.compose.resources.stringResource

/**
 * Окно «Связь»: какую картинку видят зрители и какие сети несут эфир. Советов тут нет (просьба владельца): всё говорят
 * заголовок и цвет полоски.
 *
 * Числа собирает само раз в секунду и только пока открыто: закрытое окно не стоит ничего.
 */
@Composable
internal fun LinkPanel(
    controller: StreamController,
    watch: LinkWatch,
    trouble: ServerTrouble?,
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
            LinkHeadline.IDLE -> stringResource(if (reached) Res.string.link_title_after else Res.string.link_title)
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
            LinkHeadline.CONNECTING -> Unit
            // причина — одной строкой: что с ней делать, написано на карточке, она лежит на кадре под этим окном
            LinkHeadline.NO_CONNECTION, LinkHeadline.BROKEN ->
                Note(stringResource(trouble?.words?.first ?: Res.string.link_retrying))
            LinkHeadline.NO_NETWORK, LinkHeadline.SERVER_SILENT -> Note(stringResource(Res.string.link_retrying))
            LinkHeadline.WEAK, LinkHeadline.NO_USE, LinkHeadline.ONLY_WIFI, LinkHeadline.GOOD -> {
                picture?.let { Picture(it) }
                if (!view.bonded && view.singleBytes > 0) Note(stringResource(Res.string.network_carried, bytes(view.singleBytes)))
            }
        }
        if (rows.isNotEmpty()) NetworksBar(rows, onAir = phase != StreamPhase.Idle, expert)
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

/** Эфира нет: итог прошедшего, а до первого — что тут будет. Сети по отдельности покажет полоса. */
@Composable
private fun Finished(view: LinkView, reached: Boolean) {
    when {
        !reached -> Note(stringResource(Res.string.link_idle))
        view.summary.rows.isEmpty() && view.singleBytes > 0 -> Note(stringResource(Res.string.network_carried, bytes(view.singleBytes)))
    }
}

@Composable
internal fun Note(text: String) {
    Text(text, color = DiscordColors.textSecondary, style = streetBody)
}

/** Десятичные мегабайты — в них же считает трафик и сам телефон, и оператор. */
@Composable
internal fun bytes(count: Long): String = when {
    count < MB -> stringResource(Res.string.unit_mb_less)
    count < GB -> stringResource(Res.string.unit_mb, (count / MB).toInt())
    else -> stringResource(Res.string.unit_gb, formatDecimal(count.toDouble() / GB, 1))
}

private const val MB = 1_000_000L
private const val GB = 1_000_000_000L
private const val REFRESH_MS = 1_000L
