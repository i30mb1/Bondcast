package n7.bondcast.ui.street

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.core.ui.generated.resources.Res
import n7.bondcast.core.ui.generated.resources.street_less
import n7.bondcast.core.ui.generated.resources.street_more
import org.jetbrains.compose.resources.stringResource

/** Только рисунок: нажимается вся строка, см. [StreetSwitchRow]. */
@Composable
public fun StreetSwitch(checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shift by animateDpAsState(
        targetValue = if (checked) SWITCH_TRAVEL else 0.dp,
        animationSpec = if (reduceMotion()) snap() else tween(SWITCH_MS),
        label = "switch",
    )
    val track = if (checked) DiscordColors.accent else DiscordColors.iconBorder
    Box(
        modifier = modifier
            .size(width = 52.dp, height = 28.dp)
            .background(if (enabled) track else track.copy(alpha = 0.4f), SwitchShape)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .offset { IntOffset(shift.roundToPx(), 0) }
                .size(width = 22.dp, height = 20.dp)
                .background(if (checked) DiscordColors.onAccent else DiscordColors.switchOff, SwitchThumbShape),
        )
    }
}

/** Строка с переключателем: одно слово вместо пары «Вкл/Выкл», и TalkBack сам скажет, включено ли. */
@Composable
public fun StreetSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    info: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = ROW_HEIGHT)
                .streetPress(source, StreetShape)
                .toggleable(checked, source, indication = null, enabled, Role.Switch, onCheckedChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(10.dp))
            }
            StreetRowLabel(label, Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            StreetSwitch(checked, enabled = enabled)
        }
        if (info != null) StreetInfo(info)
    }
}

/** Число с кнопками «меньше» и «больше». */
@Composable
public fun StreetStepperRow(
    label: String,
    value: String,
    onLess: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    lessEnabled: Boolean = true,
    moreEnabled: Boolean = true,
    info: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            StreetRowLabel(label, Modifier.weight(1f))
            if (info != null) StreetInfo(info)
        }
        StepButton("−", stringResource(Res.string.street_less, label), lessEnabled, onLess)
        Text(
            text = value,
            color = DiscordColors.textPrimary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 36.dp),
        )
        StepButton("+", stringResource(Res.string.street_more, label), moreEnabled, onMore)
    }
}

/** Строка, за которой открывается страница. @param value что про неё сказать справа. */
@Composable
public fun StreetNavRow(label: String, modifier: Modifier = Modifier, value: String = "", onClick: () -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).streetClickable(StreetShape, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StreetRowLabel(label, Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, color = DiscordColors.textSecondary, style = streetBody)
        Canvas(Modifier.size(width = 8.dp, height = 14.dp)) {
            val path = Path().apply {
                moveTo(0f, 0f)
                lineTo(size.width, size.height / 2)
                lineTo(0f, size.height)
            }
            drawPath(path, DiscordColors.textSecondary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun StepButton(sign: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 40.dp)
            .streetClickable(ChipShape, enabled, onClick = onClick)
            .background(DiscordColors.plate)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(sign, color = if (enabled) DiscordColors.textPrimary else DiscordColors.disabled, fontSize = 20.sp)
    }
}

/** Подпись строки в окне: белая, синий оставлен тому, что выбрано. */
@Composable
public fun StreetRowLabel(text: String, modifier: Modifier = Modifier) {
    Text(text = text.upper(), color = DiscordColors.textPrimary, style = streetRow, modifier = modifier, autoSize = streetRow.shrinkToFit())
}

private val SwitchShape = RoundedCornerShape(8.dp)
private val SwitchThumbShape = RoundedCornerShape(5.dp)
private val SWITCH_TRAVEL = 22.dp
private val ROW_HEIGHT = 40.dp
private const val SWITCH_MS = 120
