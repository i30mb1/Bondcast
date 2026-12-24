package n7.bondcast.ui.street

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import n7.bondcast.DiscordColors
import n7.bondcast.core.ui.generated.resources.Res
import n7.bondcast.core.ui.generated.resources.close
import n7.bondcast.core.ui.generated.resources.street_back
import n7.bondcast.core.ui.generated.resources.street_close
import n7.bondcast.core.ui.generated.resources.street_info
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

public val StreetShape: RoundedCornerShape = RoundedCornerShape(4.dp)
public val ChipShape: RoundedCornerShape = RoundedCornerShape(6.dp)
public val PanelShape: RoundedCornerShape = RoundedCornerShape(10.dp)

/** Плашка выбора или действия. Выбранная — синяя. */
@Composable
public fun StreetChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .streetClickable(ChipShape, enabled, role, onClick)
            .background(
                when {
                    selected && enabled -> DiscordColors.accent
                    selected -> DiscordColors.accent.copy(alpha = 0.4f)
                    else -> DiscordColors.plate
                },
            )
            .semantics { this.selected = selected }
            .padding(vertical = 6.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.upper(),
            style = streetChip,
            color = when {
                !enabled -> DiscordColors.disabled
                selected -> DiscordColors.onAccent
                else -> DiscordColors.textPrimary
            },
            textAlign = TextAlign.Center,
            // переносить можно только между словами
            maxLines = if (' ' in text) 2 else 1,
            autoSize = streetChip.shrinkToFit(),
        )
    }
}

/** Второстепенное действие: рамка без заливки. [strong] — ждёт подтверждения. */
@Composable
public fun StreetOutlineButton(
    text: String,
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .streetClickable(ChipShape, enabled, onClick = onClick)
            .border(2.dp, if (strong) DiscordColors.yellow else DiscordColors.outline, ChipShape)
            .padding(vertical = 8.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.upper(),
            style = streetChip,
            color = when {
                !enabled -> DiscordColors.disabled
                strong -> DiscordColors.yellow
                else -> DiscordColors.textPrimary
            },
            textAlign = TextAlign.Center,
        )
    }
}

/** Значок «i»: что значит эта строка. */
@Composable
public fun StreetInfo(info: String, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val description = stringResource(Res.string.street_info)
    Box(
        modifier = modifier
            .size(width = 34.dp, height = 40.dp)
            .streetClickable(StreetShape) { expanded = !expanded }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        InfoIcon(color = DiscordColors.textSecondary, modifier = Modifier.size(InfoIconSize))
        if (expanded) StreetTooltip(text = info, onDismissRequest = { expanded = false })
    }
}

@Composable
public fun StreetStatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    sub: String? = null,
    labelColor: Color = DiscordColors.textPrimary,
    info: String? = null,
    // текстовый статус (слово/фраза) на всю ширину карточки визуально давит сильнее,
    // чем короткое число в том же 22sp — здесь можно подать размер поменьше
    valueFontSize: TextUnit = streetValue.fontSize,
) {
    var expanded by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val anchors = remember { StatAnchors() }
    var valueOffsetPx by remember { mutableFloatStateOf(0f) }
    Column(
        modifier = modifier
            .clip(StreetShape)
            .background(DiscordColors.plate)
            .then(
                if (info != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = {
                            valueOffsetPx = anchors.valueBelowIconPx()
                            expanded = !expanded
                        },
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label.upper(), style = streetLabel, color = labelColor, modifier = Modifier.weight(1f))
            if (info != null) {
                Box(modifier = Modifier.onPlaced { anchors.icon = it }) {
                    InfoIcon(color = labelColor, modifier = Modifier.size(InfoIconSize))
                    if (expanded) {
                        StreetTooltip(
                            text = info,
                            onDismissRequest = { expanded = false },
                            valueAnchorOffsetPx = valueOffsetPx,
                        )
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = if (info != null) Modifier.onPlaced { anchors.value = it } else Modifier,
        ) {
            Text(text = value, style = streetValue.copy(fontSize = valueFontSize), color = DiscordColors.textPrimary)
            if (unit != null) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unit,
                    style = streetUnit,
                    color = DiscordColors.textMuted,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }
        if (sub != null) {
            Text(text = sub, style = streetUnit, color = DiscordColors.textMuted)
        }
    }
}

/**
 * Где в карточке значок «i» и строка значения. Если подсказке некуда встать снизу, она уедет вправо, и указывать должна не на
 * «i», а на значение: оно и меняется.
 *
 * Места спрашиваем в момент нажатия, а не следим за ними: карточек в окне десяток, и при прокрутке каждая отвечала бы на
 * каждый кадр.
 */
private class StatAnchors {
    var icon: LayoutCoordinates? = null
    var value: LayoutCoordinates? = null

    fun valueBelowIconPx(): Float {
        val from = icon?.takeIf { it.isAttached } ?: return 0f
        val to = value?.takeIf { it.isAttached } ?: return 0f
        return to.centerY() - from.centerY()
    }

    private fun LayoutCoordinates.centerY(): Float = positionInRoot().y + size.height / 2f
}

/** Заголовок секции панели с опциональной подсказкой. */
@Composable
public fun StreetSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    info: String? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        StreetRowLabel(text)
        if (info != null) StreetInfo(info)
    }
}

public val InfoIconSize: Dp = 14.dp

/** Значок «i»: кольцо + точка + ножка, в стиле остальных street-иконок. */
@Composable
public fun InfoIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val c = center
        val r = size.minDimension / 2f
        val sw = size.minDimension * 0.14f
        drawCircle(color = color, radius = r - sw / 2f, style = Stroke(width = sw))
        drawCircle(color = color, radius = size.minDimension * 0.09f, center = Offset(c.x, c.y - r * 0.42f))
        drawLine(
            color = color,
            start = Offset(c.x, c.y - r * 0.02f),
            end = Offset(c.x, c.y + r * 0.55f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
        )
    }
}

/** С какой стороны подсказки вырезан треугольник-указатель. */
private enum class TooltipArrowSide { TOP, START }

/** [arrowCenterPx] — позиция вершины треугольника вдоль стороны [side], в пикселях от начала координат. */
private class TooltipShape(
    private val cornerRadius: Dp,
    private val arrowWidth: Dp,
    private val arrowHeight: Dp,
    private val arrowCenterPx: Float,
    private val side: TooltipArrowSide,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { cornerRadius.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val aw = with(density) { arrowWidth.toPx() }
        val ah = with(density) { arrowHeight.toPx() }
        val w = size.width
        val h = size.height
        val path = when (side) {
            TooltipArrowSide.TOP -> {
                val cx = arrowCenterPx.coerceIn(r + aw / 2f, w - r - aw / 2f)
                Path().apply {
                    moveTo(cx - aw / 2f, ah)
                    lineTo(cx, 0f)
                    lineTo(cx + aw / 2f, ah)
                    lineTo(w - r, ah)
                    arcTo(Rect(w - 2 * r, ah, w, ah + 2 * r), -90f, 90f, false)
                    lineTo(w, h - r)
                    arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
                    lineTo(r, h)
                    arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90f, 90f, false)
                    lineTo(0f, ah + r)
                    arcTo(Rect(0f, ah, 2 * r, ah + 2 * r), 180f, 90f, false)
                    close()
                }
            }

            TooltipArrowSide.START -> {
                val cy = arrowCenterPx.coerceIn(r + aw / 2f, h - r - aw / 2f)
                Path().apply {
                    moveTo(ah, cy + aw / 2f)
                    lineTo(0f, cy)
                    lineTo(ah, cy - aw / 2f)
                    lineTo(ah, r)
                    arcTo(Rect(ah, 0f, ah + 2 * r, 2 * r), 180f, 90f, false)
                    lineTo(w - r, 0f)
                    arcTo(Rect(w - 2 * r, 0f, w, 2 * r), -90f, 90f, false)
                    lineTo(w, h - r)
                    arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
                    lineTo(ah + r, h)
                    arcTo(Rect(ah, h - 2 * r, ah + 2 * r, h), 90f, 90f, false)
                    lineTo(ah, cy + aw / 2f)
                    close()
                }
            }
        }
        return Outline.Generic(path)
    }
}

/**
 * Ставит поповер под якорем (значком «i»), центрируя треугольник по X. Если снизу не хватает
 * места до края окна — переезжает вправо от якоря, а треугольник рисует слева и целит по вертикали
 * не в сам значок, а в [valueAnchorOffsetPx] — обычно это строка с меняющимся числом.
 */
private class AdaptiveTooltipPositionProvider(
    private val gapPx: Int,
    private val valueAnchorOffsetPx: Float,
    private val onPlacement: (side: TooltipArrowSide, arrowOffsetPx: Float) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val fitsBelow = anchorBounds.bottom + gapPx + popupContentSize.height <= windowSize.height
        return if (fitsBelow) {
            val anchorCenterX = (anchorBounds.left + anchorBounds.right) / 2
            val idealX = anchorCenterX - popupContentSize.width / 2
            val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
            val x = idealX.coerceIn(0, maxX)
            onPlacement(TooltipArrowSide.TOP, (anchorCenterX - x).toFloat())
            IntOffset(x = x, y = anchorBounds.bottom + gapPx)
        } else {
            val targetY = anchorBounds.top + valueAnchorOffsetPx.toInt()
            val idealY = targetY - popupContentSize.height / 2
            val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
            val y = idealY.coerceIn(0, maxY)
            onPlacement(TooltipArrowSide.START, (targetY - y).toFloat())
            IntOffset(x = anchorBounds.right + gapPx, y = y)
        }
    }
}

/**
 * Всплывающая подсказка поверх контента, с треугольником-указателем на якорь.
 * [valueAnchorOffsetPx] — на сколько пикселей ниже якоря лежит «интересное» значение
 * (строка с меняющимся числом); используется только когда подсказка уезжает вправо.
 */
@Composable
public fun StreetTooltip(
    text: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    valueAnchorOffsetPx: Float = 0f,
) {
    var arrowOffsetPx by remember { mutableFloatStateOf(0f) }
    var side by remember { mutableStateOf(TooltipArrowSide.TOP) }
    val arrowHeight = 7.dp
    val shape = remember(arrowOffsetPx, side) {
        TooltipShape(
            cornerRadius = 0.dp,
            arrowWidth = 14.dp,
            arrowHeight = arrowHeight,
            arrowCenterPx = arrowOffsetPx,
            side = side,
        )
    }
    val gapPx = with(LocalDensity.current) { 4.dp.roundToPx() }
    val positionProvider = remember(gapPx, valueAnchorOffsetPx) {
        AdaptiveTooltipPositionProvider(gapPx, valueAnchorOffsetPx) { newSide, offset ->
            side = newSide
            arrowOffsetPx = offset
        }
    }
    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
    ) {
        Text(
            text = text,
            style = streetBody,
            color = Color.White,
            modifier = modifier
                .widthIn(max = 280.dp)
                .background(DiscordColors.background, shape)
                .border(2.dp, Color.White, shape)
                // отступы ФИКСИРОВАНЫ независимо от side (не читают его): иначе размер поповера
                // менялся бы вместе со стороной стрелки, а от размера зависит сама сторона
                // (calculatePosition) — получалась бы бесконечная дрожащая обратная связь
                .padding(
                    top = arrowHeight + 8.dp,
                    start = arrowHeight + 10.dp,
                    end = 10.dp,
                    bottom = 8.dp,
                ),
        )
    }
}

/**
 * Окно настроек поверх эфира: по высоте содержимого, длинное прокручивается.
 *
 * @param scrollable false — прокрутка у содержимого своя: ленивый список внутри прокручиваемой колонки не живёт.
 * @param onBack это страница внутри окна: стрелка к главной.
 */
@Composable
public fun StreetPanelScaffold(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    info: String? = null,
    scrollable: Boolean = true,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            // касания мимо кнопок остаются в окне, а не уходят в закрывающую его подложку
            .pointerInput(Unit) { detectTapGestures {} }
            .clip(PanelShape)
            .background(DiscordColors.panel)
            .border(2.dp, DiscordColors.iconBorder, PanelShape)
            .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp)
            .semantics { paneTitle = title },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) StreetBackButton(onBack)
            if (leading != null) {
                leading()
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = title.upper(),
                color = Color.White,
                style = streetTitle,
                autoSize = streetTitle.shrinkToFit(),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (info != null) StreetInfo(info)
            StreetCloseButton(onClose)
        }
        Column(
            // weight ограничивает высоту, иначе verticalScroll не прокручивает, а обрезает
            modifier = Modifier
                .weight(1f, fill = false)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

/** Стрелка стоит левым краем там же, где заголовок окна без неё. */
@Composable
private fun StreetBackButton(onBack: () -> Unit) {
    val description = stringResource(Res.string.street_back)
    Box(
        modifier = Modifier
            .offset(x = (-10).dp)
            .size(width = 40.dp, height = 44.dp)
            .streetClickable(StreetShape, onClick = onBack)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        BackIcon(DiscordColors.textPrimary, Modifier.size(BackIconSize))
    }
}

@Composable
private fun StreetCloseButton(onClose: () -> Unit) {
    val description = stringResource(Res.string.street_close)
    Box(
        // видимый квадратик маленький, а попасть в него надо на ходу
        modifier = Modifier
            .offset(x = 10.dp)
            .size(width = 48.dp, height = 44.dp)
            .streetClickable(StreetShape, onClick = onClose)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).border(2.dp, DiscordColors.iconBorder, StreetShape), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(Res.drawable.close),
                contentDescription = null,
                tint = DiscordColors.textSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
