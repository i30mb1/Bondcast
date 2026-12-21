package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.HealthLevel
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.isAutoMinBitrate
import n7.bondcast.ui.street.StreetStatCard
import n7.bondcast.ui.street.StreetStepperRow
import n7.bondcast.ui.street.StreetSwitchRow
import org.jetbrains.compose.resources.stringResource

/** Всё, что нужно тому, кто понимает SRT: замеры и ручки прямо в эфире. Стоит под сетями, новичок этого не видит. */
@Composable
internal fun ExpertStats(controller: StreamController) {
    HudStats(controller)
    val max by controller.maxBitrateKbps.collectAsState()
    StreetStepperRow(
        label = stringResource(Res.string.stream_max_bitrate_label),
        value = max.toString(),
        onLess = { controller.setMaxBitrate(max - 500) },
        onMore = { controller.setMaxBitrate(max + 500) },
        info = stringResource(Res.string.stream_info_max_bitrate),
    )
    val latency by controller.latencyMs.collectAsState()
    StreetStepperRow(
        label = stringResource(Res.string.stream_latency_label),
        value = latency.toString(),
        onLess = { controller.setLatency(latency - 250) },
        onMore = { controller.setLatency(latency + 250) },
        info = stringResource(Res.string.stream_info_latency),
    )
    val abr by controller.abrEnabled.collectAsState()
    StreetSwitchRow(stringResource(Res.string.stream_abr_label), abr, controller::setAbrEnabled, info = stringResource(Res.string.stream_info_abr))
    if (abr) {
        val min by controller.minBitrateKbps.collectAsState()
        StreetStepperRow(
            label = stringResource(Res.string.stream_abr_min_label),
            value = if (isAutoMinBitrate(min)) stringResource(Res.string.stream_abr_min_auto) else min.toString(),
            onLess = { controller.setMinBitrate(min - 100) },
            onMore = { controller.setMinBitrate(min + 100) },
        )
    }
}

@Composable
private fun HudStats(controller: StreamController) {
    val stats by controller.stats.collectAsState()
    val health by controller.health.collectAsState()
    val bitrate by controller.videoBitrateKbps.collectAsState()
    // вне эфира данных нет — показываем полную раскладку с прочерками,
    // чтобы панель сразу выглядела так, какой будет в эфире
    val s = stats
    val h = health
    val msUnit = stringResource(Res.string.stream_unit_ms)
    val perSecUnit = stringResource(Res.string.stream_unit_per_sec)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StreetStatCard(
            label = stringResource(Res.string.stream_stat_bitrate_label),
            value = s?.sendRateKbps?.toString() ?: "—",
            unit = "kbps",
            sub = if (bitrate > 0) stringResource(Res.string.stream_stat_bitrate_target, bitrate) else null,
            modifier = Modifier.fillMaxWidth(),
            labelColor = healthColor(h?.rateLevel),
            info = stringResource(Res.string.stream_info_bitrate),
        )
        // база сети рядом: RTT — задержка, Полоса — сколько ещё есть в запасе
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                "RTT",
                s?.rttMs?.toString() ?: "—",
                Modifier.weight(1f),
                unit = msUnit,
                labelColor = healthColor(h?.rttLevel),
                info = stringResource(Res.string.stream_info_rtt),
            )
            StreetStatCard(
                stringResource(Res.string.stream_stat_bandwidth_label),
                s?.bandwidthKbps?.toString() ?: "—",
                Modifier.weight(1f),
                unit = "kbps",
                labelColor = DiscordColors.textSecondary,
                info = stringResource(Res.string.stream_info_bandwidth),
            )
        }
        // причина рядом со следствием: Потери → Ретр их же лечит
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                stringResource(Res.string.stream_stat_loss_label),
                h?.lossPerSec?.toString() ?: "—",
                Modifier.weight(1f),
                unit = perSecUnit,
                labelColor = healthColor(h?.lossLevel),
                info = stringResource(Res.string.stream_info_loss),
            )
            StreetStatCard(
                stringResource(Res.string.stream_stat_retrans_label),
                h?.retransPerSec?.toString() ?: "—",
                Modifier.weight(1f),
                unit = perSecUnit,
                labelColor = healthColor(h?.retransLevel),
                info = stringResource(Res.string.stream_info_retrans),
            )
        }
        // причина рядом со следствием: Буфер переполняется → идут Дропы
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                stringResource(Res.string.stream_stat_buffer_label),
                s?.sndBufferMs?.toString() ?: "—",
                Modifier.weight(1f),
                unit = msUnit,
                labelColor = healthColor(h?.bufLevel),
                info = stringResource(Res.string.stream_info_buffer),
            )
            StreetStatCard(
                stringResource(Res.string.stream_stat_drops_label),
                h?.dropPerSec?.toString() ?: "—",
                Modifier.weight(1f),
                unit = perSecUnit,
                labelColor = healthColor(h?.dropLevel),
                info = stringResource(Res.string.stream_info_drop),
            )
        }
        // кадр рядом с кодером: лестница разрешений уменьшает его на слабой сети, новичок этого не видит
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                stringResource(Res.string.stream_stat_encoder_label),
                s?.let { formatLag(it.encoderLagMs) } ?: "—",
                Modifier.weight(1f),
                labelColor = healthColor(h?.encoderLevel),
                info = stringResource(Res.string.stream_info_encoder),
            )
            StreetStatCard(
                stringResource(Res.string.stream_stat_frame_label),
                s?.videoSize?.let { "${it.width}×${it.height}" } ?: "—",
                Modifier.weight(1f),
                labelColor = DiscordColors.textSecondary,
                info = stringResource(Res.string.stream_info_frame),
            )
        }
    }
}

/** Цвет подписи по состоянию показателя. */
private fun healthColor(level: HealthLevel?): Color = when (level) {
    null -> DiscordColors.textSecondary
    HealthLevel.OK -> DiscordColors.green
    HealthLevel.WARN -> DiscordColors.yellow
    HealthLevel.BAD -> DiscordColors.danger
}

private fun formatLag(ms: Int): String {
    val tenths = (ms + 50) / 100
    return if (ms >= 1000) "+${tenths / 10}.${tenths % 10}s" else "${ms}ms"
}
