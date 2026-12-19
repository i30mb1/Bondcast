package n7.bondcast.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors

internal enum class AttentionLevel { NONE, WARN, BAD }

/** Цвет значка и свечения; null — внимания не требует, красим как обычно. */
internal val AttentionLevel.color: Color?
    get() = when (this) {
        AttentionLevel.NONE -> null
        AttentionLevel.WARN -> DiscordColors.yellow
        AttentionLevel.BAD -> DiscordColors.danger
    }

/**
 * Свечение вокруг кнопки: WARN — узкое жёлтое, BAD — широкое красное.
 *
 * Стоит на месте: пульсация держала экран на 60 перерисовках в секунду весь эфир и сама грела телефон.
 * По той же причине это несколько полупрозрачных слоёв, а не blur: размытие считается на каждый кадр.
 */
@Composable
internal fun AttentionGlow(level: AttentionLevel, modifier: Modifier = Modifier) {
    val color = level.color ?: return
    val bad = level == AttentionLevel.BAD
    val appear = remember(level) { Animatable(0f) }
    LaunchedEffect(level) { appear.animateTo(1f, tween(durationMillis = 260)) }
    Spacer(
        modifier.drawBehind {
            val spread = (if (bad) 14.dp else 9.dp).toPx()
            val peak = (if (bad) 0.7f else 0.5f) * appear.value
            val radius = RAIL_BUTTON_RADIUS.toPx()
            for (layer in GLOW_LAYERS downTo 1) {
                val outset = spread * layer / GLOW_LAYERS
                drawRoundRect(
                    // к кнопке слои плотнее — край свечения сходит на нет плавно
                    color = color.copy(alpha = peak * 2f * (GLOW_LAYERS + 1 - layer) / (GLOW_LAYERS * (GLOW_LAYERS + 1))),
                    topLeft = Offset(-outset, -outset),
                    size = Size(size.width + outset * 2f, size.height + outset * 2f),
                    cornerRadius = CornerRadius(radius + outset),
                )
            }
        },
    )
}

private const val GLOW_LAYERS = 14
