package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.painterResource

/**
 * Ряд кнопок справа. Расстояние между ними сжимается, чтобы все семь влезли на невысокий телефон; не хватило и этого —
 * прокручивается.
 */
@Composable
internal fun Rail(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier.width(48.dp)) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            verticalArrangement = RailArrangement,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

private object RailArrangement : Arrangement.Vertical {
    private val MAX_GAP = 10.dp

    // меньше нельзя: соседние кнопки начнут ловить чужие нажатия
    override val spacing = 4.dp

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val buttons = sizes.sum()
        val gaps = (sizes.size - 1).coerceAtLeast(1)
        val gap = ((totalSize - buttons) / gaps).coerceIn(spacing.roundToPx(), MAX_GAP.roundToPx())
        var y = ((totalSize - buttons - gap * (sizes.size - 1)) / 2).coerceAtLeast(0)
        sizes.forEachIndexed { i, size ->
            outPositions[i] = y
            y += size + gap
        }
    }
}

/** @param attention цвет значка, когда есть на что посмотреть. Открытое окно важнее: там уже всё написано. */
@Composable
internal fun RailButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    attention: Color? = null,
    /** Что TalkBack скажет о состоянии: цвет он не прочитает. */
    state: String? = null,
    glyph: @Composable (Color) -> Unit,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .streetClickable(RailButtonShape, enabled, onClick = onClick)
            .background(if (active) DiscordColors.accent else DiscordColors.plate)
            .border(2.dp, if (active) DiscordColors.accent else DiscordColors.iconBorder, RailButtonShape)
            .semantics {
                contentDescription = label
                selected = active
                if (state != null) stateDescription = state
            },
        contentAlignment = Alignment.Center,
    ) {
        glyph(
            when {
                active -> DiscordColors.onAccent
                !enabled -> DiscordColors.disabled
                else -> attention ?: DiscordColors.textPrimary
            },
        )
    }
}

/** Значок настроек: шестерёнка тонкой линией. */
@Composable
internal fun GearIcon(color: Color, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(Res.drawable.gear),
        contentDescription = null,
        tint = color,
        modifier = modifier.size(22.dp),
    )
}

/** Кнопки ряда скруглены сильнее, чем угловатые окна и наклейки. */
private val RailButtonShape = RoundedCornerShape(16.dp)
