package n7.bondcast.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/** Столбики связи, как у сотовой сети: горят все три — хорошо, два — так себе, один — обрыв, ни одного — эфира нет. */
@Composable
internal fun LinkIcon(color: Color, bars: Int, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(22.dp)) {
        val stroke = size.width * 0.14f
        val bottom = size.height - stroke / 2f
        HEIGHTS.forEachIndexed { i, height ->
            val x = size.width * (0.1f + 0.4f * i)
            drawLine(
                color = color,
                start = Offset(x, bottom),
                end = Offset(x, bottom - (size.height - stroke) * height),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
                alpha = if (i < bars) 1f else UNLIT_ALPHA,
            )
        }
    }
}

private val HEIGHTS = floatArrayOf(0.36f, 0.66f, 1f)
private const val UNLIT_ALPHA = 0.3f
