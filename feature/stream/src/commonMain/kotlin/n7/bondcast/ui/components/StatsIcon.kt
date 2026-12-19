package n7.bondcast.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.stream.HealthLevel

@Composable
internal fun healthColor(level: HealthLevel?): Color = when (level) {
    HealthLevel.OK -> DiscordColors.green
    HealthLevel.WARN -> DiscordColors.yellow
    HealthLevel.BAD -> DiscordColors.danger
    null -> DiscordColors.textMuted
}

/** Столбики связи, как у сотовой сети: горят все три — хорошо, два — так себе, один — плохо. */
@Composable
internal fun StatsIcon(
    color: Color,
    level: AttentionLevel,
    modifier: Modifier = Modifier,
) {
    val lit by animateFloatAsState(
        targetValue = when (level) {
            AttentionLevel.NONE -> 3f
            AttentionLevel.WARN -> 2f
            AttentionLevel.BAD -> 1f
        },
        animationSpec = tween(durationMillis = 260),
        label = "lit",
    )
    Canvas(modifier = modifier.size(22.dp)) {
        val strokeWidth = size.width * 0.14f
        val bottom = size.height - strokeWidth / 2f
        for (i in STATS_BARS.indices) {
            val x = size.width * (0.1f + 0.4f * i)
            drawLine(
                color = color,
                start = Offset(x, bottom),
                end = Offset(x, bottom - (size.height - strokeWidth) * STATS_BARS[i]),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
                alpha = UNLIT_ALPHA + (1f - UNLIT_ALPHA) * (lit - i).coerceIn(0f, 1f),
            )
        }
    }
}

private val STATS_BARS = floatArrayOf(0.4f, 0.7f, 1f)
private const val UNLIT_ALPHA = 0.3f
