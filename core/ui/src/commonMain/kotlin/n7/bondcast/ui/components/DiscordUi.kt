package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.ButtonShape
import n7.bondcast.DiscordColors
import n7.bondcast.core.ui.generated.resources.Res
import n7.bondcast.core.ui.generated.resources.street_back
import n7.bondcast.core.ui.generated.resources.street_info
import n7.bondcast.ui.street.BackIcon
import n7.bondcast.ui.street.BackIconSize
import n7.bondcast.ui.street.InfoIcon
import n7.bondcast.ui.street.InfoIconSize
import n7.bondcast.ui.street.StreetSwitch
import n7.bondcast.ui.street.StreetTooltip
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.shrinkToFit
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.street.streetLabel
import n7.bondcast.ui.street.streetPress
import n7.bondcast.ui.street.streetTitle
import n7.bondcast.ui.street.upper
import org.jetbrains.compose.resources.stringResource

private val TopBarTitle = streetTitle.copy(fontSize = 21.sp)

@Composable
public fun DiscordTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            val description = stringResource(Res.string.street_back)
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 48.dp)
                    .streetClickable(ButtonShape, onClick = onBack)
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                BackIcon(color = DiscordColors.textPrimary, modifier = Modifier.size(BackIconSize))
            }
            Spacer(Modifier.width(4.dp))
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = title.upper(),
            color = DiscordColors.textPrimary,
            style = TopBarTitle,
            modifier = Modifier.weight(1f).padding(end = 8.dp).semantics { heading() },
            maxLines = 1,
            autoSize = TopBarTitle.shrinkToFit(0.45f),
        )
        if (trailing != null) {
            trailing()
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
public fun SectionLabel(text: String) {
    Text(
        text = text.upper(),
        color = DiscordColors.textPrimary,
        style = streetLabel.copy(fontSize = 13.sp),
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp, top = 6.dp).semantics { heading() },
    )
}

@Composable
public fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ButtonShape)
            .background(DiscordColors.card)
            .border(1.dp, DiscordColors.divider, ButtonShape),
        content = content,
    )
}

@Composable
public fun RowDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = DiscordColors.divider,
        modifier = Modifier.padding(start = 16.dp),
    )
}

private val InfoButtonTouchSize = 28.dp

/** Значок ⓘ, по тапу открывающий всплывающую подсказку с треугольником-указателем на себя. */
@Composable
public fun InfoButton(info: String, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val description = stringResource(Res.string.street_info)
    Box(
        modifier = modifier
            .size(InfoButtonTouchSize)
            .streetClickable(CircleShape) { expanded = !expanded }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        InfoIcon(color = DiscordColors.textSecondary, modifier = Modifier.size(InfoIconSize))
        if (expanded) {
            StreetTooltip(text = info, onDismissRequest = { expanded = false })
        }
    }
}

/**
 * Строка-подпись поля с опциональной ⓘ. Минимальная высота = высоте ⓘ,
 * чтобы соседние поля в Row не разъезжались по вертикали, когда ⓘ есть не у всех.
 */
@Composable
private fun FieldLabel(label: String, info: String?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.heightIn(min = 32.dp),
    ) {
        Text(
            text = label,
            color = DiscordColors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
        if (info != null) {
            Spacer(Modifier.width(6.dp))
            InfoButton(info)
        }
    }
}

@Composable
public fun DiscordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    isError: Boolean = false,
    info: String? = null,
    /** Многострочный ввод: поле сразу занимает [minLines] строк и растёт по мере набора. */
    minLines: Int = 1,
    placeholder: String? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    /** Прятать введённое точками. */
    secret: Boolean = false,
) {
    Column(modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        FieldLabel(label, info)
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = if (minLines > 1) Alignment.Top else Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(DiscordColors.inputBackground, ButtonShape)
                .border(
                    width = 1.dp,
                    color = if (isError) MaterialTheme.colorScheme.error else Color.Transparent,
                    shape = ButtonShape,
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = minLines == 1,
                minLines = minLines,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = DiscordColors.textPrimary),
                cursorBrush = SolidColor(DiscordColors.blurple),
                keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboardType),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    // BasicTextField своего placeholder'а не имеет — подкладываем подсказку под текст
                    Box {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                color = DiscordColors.textMuted,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        inner()
                    }
                },
            )
            if (trailingIcon != null) {
                Spacer(Modifier.width(8.dp))
                trailingIcon()
            }
        }
    }
}

@Composable
public fun DiscordRangeField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    min: Int,
    max: Int,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Number,
    isError: Boolean = false,
    info: String? = null,
) {
    Column(modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        FieldLabel(label, info)
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoundButton(min.toString()) { onValueChange(min.toString()) }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(DiscordColors.inputBackground, ButtonShape)
                    .border(
                        width = 1.dp,
                        color = if (isError) MaterialTheme.colorScheme.error else Color.Transparent,
                        shape = ButtonShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = DiscordColors.textPrimary),
                    cursorBrush = SolidColor(DiscordColors.blurple),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BoundButton(max.toString()) { onValueChange(max.toString()) }
        }
    }
}

/** Числовое поле с кнопками −/+ по краям (шаг [step], значение зажимается в [min]..[max]). */
@Composable
public fun DiscordStepperField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    min: Int,
    max: Int,
    modifier: Modifier = Modifier,
    step: Int = 100,
    isError: Boolean = false,
    info: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    fun nudge(delta: Int) {
        val current = value.toIntOrNull() ?: min
        onValueChange((current + delta).coerceIn(min, max).toString())
    }
    Column(modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        FieldLabel(label, info)
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoundButton("−") { nudge(-step) }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(DiscordColors.inputBackground, ButtonShape)
                    .border(
                        width = 1.dp,
                        color = if (isError) MaterialTheme.colorScheme.error else Color.Transparent,
                        shape = ButtonShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = DiscordColors.textPrimary),
                    cursorBrush = SolidColor(DiscordColors.blurple),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BoundButton("+") { nudge(step) }
            trailing?.invoke()
        }
    }
}

/** Приглушённая строка-подсказка под полем; с [onClick] становится тапабельной. */
@Composable
public fun DiscordHint(
    text: String,
    onClick: (() -> Unit)? = null,
) {
    val base = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 12.dp)
    Text(
        text = text,
        color = if (onClick != null) DiscordColors.blurple else DiscordColors.textMuted,
        style = MaterialTheme.typography.bodySmall,
        modifier = if (onClick != null) {
            Modifier
                .clickable(onClick = onClick)
                .then(base)
        } else {
            base
        },
    )
}

@Composable
private fun BoundButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .streetClickable(ButtonShape, onClick = onClick)
            .background(DiscordColors.elevated)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = DiscordColors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Подпись слева, пилюли выбора справа в той же строке — компактнее, чем подпись над во всю ширину. */
@Composable
public fun DiscordSegmentedRow(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    info: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = DiscordColors.textSecondary,
                style = MaterialTheme.typography.labelLarge,
            )
            if (info != null) {
                Spacer(Modifier.width(6.dp))
                InfoButton(info)
            }
        }
        DiscordSegment(options, selectedIndex, onSelect, fill = false)
    }
}

/** Выбор одного из нескольких. [fill] — поделить всю ширину поровну. */
@Composable
public fun DiscordSegment(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
) {
    Row(
        modifier = modifier
            .height(IntrinsicSize.Min)
            .background(DiscordColors.inputBackground, SegmentShape)
            .padding(3.dp)
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .then(if (fill) Modifier.weight(1f) else Modifier)
                    .fillMaxHeight()
                    .heightIn(min = 44.dp)
                    .streetClickable(ButtonShape, role = Role.RadioButton) { onSelect(index) }
                    .background(if (selected) DiscordColors.accent else Color.Transparent)
                    .semantics { this.selected = selected }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option,
                    color = if (selected) DiscordColors.onAccent else DiscordColors.textSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
public fun DiscordSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    info: String? = null,
    enabled: Boolean = true,
    /** Одной строкой, что изменится. */
    description: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .streetPress(source, ButtonShape)
                .toggleable(checked, source, indication = null, enabled, Role.Switch, onCheckedChange)
                .heightIn(min = 48.dp)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = label,
                    color = if (enabled) DiscordColors.textPrimary else DiscordColors.textMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (description != null) Text(description, color = DiscordColors.textSecondary, style = streetBody)
            }
            Spacer(Modifier.width(12.dp))
            StreetSwitch(checked, enabled = enabled)
        }
        if (info != null) {
            Spacer(Modifier.width(4.dp))
            InfoButton(info)
        }
    }
}

private val SegmentShape = RoundedCornerShape(10.dp)

@Composable
public fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color, RoundedCornerShape(50)),
    )
}
