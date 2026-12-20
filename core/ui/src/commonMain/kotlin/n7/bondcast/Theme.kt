package n7.bondcast

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val White = Color(0xFFFFFFFF)
private val Accent = Color(0xFF3B82F6)
private val AccentPressed = Color(0xFF2563EB)

/**
 * Тёмный текст/иконки поверх акцента: белое на #3B82F6 даёт всего 3.7:1,
 * тёмное — 5.2:1, поэтому onPrimary тут не White.
 */
private val OnAccent = Color(0xFF04121C)
private val Green = Color(0xFF2FBF5B)
private val Red = Color(0xFFFF3C3C)
private val IconBorder = Color(0xFF4A4A4A)

/** Рамка кнопки без заливки: она одна держит кнопку, поэтому ярче обычной. */
private val Outline = Color(0xFF5A5A5A)
private val Yellow = Color(0xFFFFC85C)
private val Background = Color(0xFF0E0E0E)
private val CardSurface = Color(0xFF0E0E0E)
private val Elevated = Color(0xFF232323)
private val InputBackground = Color(0xFF1B1B1B)
private val TextPrimary = Color(0xFFEEEEEE)
private val TextSecondary = Color(0xFFC4C4C4)

/** Самый бледный текст, который ещё читают: на плашке #232323 контраст 5.6:1. */
private val TextMuted = Color(0xFF9A9A9A)

/** Выключенное: его не читают, а узнают. */
private val Disabled = Color(0xFF666666)
private val SwitchOff = Color(0xFFD8D8D8)
private val Live = Color(0xFFE5262B)
private val Link = Color(0xFF8AB4F8)
private val Divider = Color(0xFF333333)
private val Sticker = Color(0xFFFFFFFF)
private val Stripe = Color(0xFF161616)

private val ColorScheme = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    primaryContainer = AccentPressed,
    secondary = Elevated,
    onSecondary = TextPrimary,
    tertiary = Green,
    onTertiary = White,
    error = Red,
    onError = White,
    background = Background,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = Elevated,
    onSurfaceVariant = TextSecondary,
    outline = Divider,
    outlineVariant = Divider,
)

/** Обычный текст без разрядки Material: рядом с плотным курсивом заголовков она смотрится рыхло. */
private val AppTypography = Typography().run {
    copy(
        bodyLarge = bodyLarge.copy(letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(letterSpacing = 0.sp),
    )
}

public object DiscordColors {
    val background = Background
    val card = CardSurface
    val elevated = Elevated
    val inputBackground = InputBackground
    val textPrimary = TextPrimary
    val textSecondary = TextSecondary
    val textMuted = TextMuted
    val disabled = Disabled
    val switchOff = SwitchOff

    /** Точка «в эфире» на белой наклейке. */
    val live = Live
    val link = Link
    val divider = Divider
    val blurple = Accent
    val green = Green
    val danger = Red
    val yellow = Yellow
    val accent = Accent
    val onAccent = OnAccent
    val iconBorder = IconBorder
    val outline = Outline
    val plate = Elevated
    val panel = Background
    val sticker = Sticker
    val stripe = Stripe
    fun temperature(heat: Float): Color = temperatureColor(heat)
}

public fun temperatureColor(heat: Float): Color {
    val clamped = heat.coerceIn(0f, 1f)
    return Color.hsv(240f - clamped * 240f, 0.9f, 1f)
}

// одно скругление на все кнопки — то же, что у карточек/полей (SettingsCard, DiscordField).
// M3 Button/TextButton не всегда берут форму из темы (см. ниже), поэтому передаём его же явно.
public val ButtonShape: RoundedCornerShape = RoundedCornerShape(8.dp)
private val AppShapes = Shapes(
    extraSmall = ButtonShape,
    small = ButtonShape,
    medium = ButtonShape,
    large = ButtonShape,
    extraLarge = ButtonShape,
)

@Composable
public fun AppTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = ColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
