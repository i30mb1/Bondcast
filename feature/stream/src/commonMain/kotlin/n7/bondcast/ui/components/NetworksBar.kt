package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.NetworkRow
import n7.bondcast.stream.NetworkState
import n7.bondcast.stream.networkShares
import n7.bondcast.ui.NetworkIcon
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetRow
import n7.bondcast.ui.words
import n7.srtla.scheduler.Transport
import org.jetbrains.compose.resources.stringResource

/**
 * Сети делят одну полосу: чей кусок больше, та и несёт больше. После эфира — кто сколько унёс.
 */
@Composable
internal fun NetworksBar(rows: List<NetworkRow>, onAir: Boolean, expert: Boolean) {
    val shares = networkShares(rows, onAir)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().height(44.dp).clip(BarShape).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (row in rows) {
                val share = shares[row.network]
                if (share != null) {
                    Carrying(row.network, share)
                } else if (row.state != null) {
                    // не несёт никто — пустые места делят полосу, иначе она обрывается на трети
                    Idle(row, if (shares.isEmpty()) Modifier.weight(1f) else Modifier.width(44.dp))
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (row in rows) Caption(row, onAir, expert)
        }
    }
}

@Composable
private fun RowScope.Carrying(network: Transport, share: Int) {
    Row(
        // даже крошечной доле нужно место под значок
        Modifier.weight(share.coerceAtLeast(SMALLEST_SHARE).toFloat()).fillMaxHeight().background(network.color, PieceShape),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetworkIcon(network, DiscordColors.onAccent, Modifier.size(20.dp))
        if (share >= LABEL_SHARE) {
            Text(
                stringResource(Res.string.network_percent, share),
                color = DiscordColors.onAccent,
                style = streetRow.copy(fontSize = 16.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Сеть есть, но эфира не несёт: пустое место с пунктиром. */
@Composable
private fun Idle(row: NetworkRow, modifier: Modifier) {
    val color = row.idleColor
    Box(
        modifier.fillMaxHeight().drawBehind {
            val line = 2.dp.toPx()
            drawRoundRect(
                color,
                topLeft = Offset(line / 2, line / 2),
                size = Size(size.width - line, size.height - line),
                cornerRadius = CornerRadius(4.dp.toPx()),
                style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))),
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        NetworkIcon(row.network, color, Modifier.size(20.dp))
    }
}

/** Мегабайты новичку в эфире — только мобильные: за них платят. */
@Composable
private fun Caption(row: NetworkRow, onAir: Boolean, expert: Boolean) {
    val name = stringResource(row.network.words.name)
    val works = row.state == NetworkState.WORKS
    val status = when (row.state) {
        NetworkState.WORKS -> null
        NetworkState.SPARE -> stringResource(Res.string.network_state_spare)
        NetworkState.CONNECTING -> stringResource(Res.string.network_state_connecting)
        NetworkState.SILENT -> stringResource(Res.string.network_state_silent)
        null -> if (onAir) stringResource(Res.string.network_state_gone) else null
    }
    val speed = if (expert && works) stringResource(Res.string.unit_mbps, formatDecimal(row.tenths / 10.0, 1)) else null
    val counted = row.bytes > 0 && (!onAir || expert || row.network == Transport.CELLULAR && works)
    val carried = if (counted) bytes(row.bytes) else null
    val percent = if (works) stringResource(Res.string.network_percent_spoken, row.percent) else null
    val spoken = listOfNotNull(name, percent, status, speed, carried).joinToString()
    Text(
        text = if (row.state == null && status != null) {
            listOfNotNull("$name: $status", carried).joinToString()
        } else {
            listOfNotNull(name, listOfNotNull(status, speed, carried).joinToString().ifEmpty { null }).joinToString(" ")
        },
        color = if (row.state == NetworkState.SILENT) DiscordColors.yellow else DiscordColors.textSecondary,
        style = streetBody,
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
    )
}

private val NetworkRow.idleColor: Color
    get() = if (state == NetworkState.SILENT) DiscordColors.yellow else DiscordColors.textMuted

/** Отличаются и светлотой: различить их должен и тот, кто не видит оттенков. */
private val Transport.color: Color
    get() = when (this) {
        Transport.WIFI -> DiscordColors.accent
        Transport.CELLULAR -> DiscordColors.textPrimary
        Transport.ETHERNET -> DiscordColors.link
        Transport.RELAY, Transport.UNKNOWN -> DiscordColors.textMuted
    }

private val BarShape = RoundedCornerShape(6.dp)
private val PieceShape = RoundedCornerShape(2.dp)
private const val SMALLEST_SHARE = 17
private const val LABEL_SHARE = 35
