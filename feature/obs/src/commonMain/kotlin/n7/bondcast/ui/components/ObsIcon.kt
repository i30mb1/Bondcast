package n7.bondcast.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val OBS_TEXT = "OBS"

/**
 * Высота прописной в долях кегля: 0,71 у Roboto, 0,70 у SF. Значок центруем по чернилам заглавных,
 * а не по ascent/descent шрифта — иначе надпись заметно садится вниз.
 */
private const val CAP_HEIGHT = 0.71f

/** Значок пульта OBS. */
@Composable
public fun ObsIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    // это рисунок, а не текст: от крупного шрифта телефона он не влез бы в кнопку
    val density = Density(LocalDensity.current.density, fontScale = 1f)
    val measurer = rememberTextMeasurer()
    val layout = remember(measurer, density) {
        measurer.measure(OBS_TEXT, TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold), density = density)
    }
    val widthDp = with(density) { layout.size.width.toDp() }
    Canvas(modifier = modifier.size(width = widthDp, height = 22.dp)) {
        val inkCenter = layout.firstBaseline - CAP_HEIGHT * with(density) { 13.sp.toPx() } / 2f
        drawText(
            textLayoutResult = layout,
            color = color,
            topLeft = Offset((size.width - layout.size.width) / 2f, size.height / 2f - inkCenter),
        )
    }
}
