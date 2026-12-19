package n7.bondcast.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import n7.bondcast.feature.thermal.generated.resources.*
import org.jetbrains.compose.resources.painterResource

/**
 * Пламя тонкой линией; [fill] 0..1 — насколько оно залито снизу вверх (по нагреву).
 *
 * Само по себе не колышется: значок о перегреве не должен греть телефон перерисовкой экрана.
 */
@Composable
public fun FlameIcon(
    color: Color,
    fill: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val body = painterResource(Res.drawable.flame_fill)
    val level by animateFloatAsState(fill, tween(durationMillis = 400), label = "fill")
    Icon(
        painter = painterResource(Res.drawable.flame),
        contentDescription = null,
        tint = color,
        modifier = modifier
            .size(22.dp)
            .drawBehind {
                if (level <= 0f) return@drawBehind
                clipRect(top = size.height * (1f - level)) {
                    with(body) { draw(size, colorFilter = ColorFilter.tint(color)) }
                }
            },
    )
}
