package n7.bondcast.ui.street

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

public val streetTitle: TextStyle = TextStyle(
    fontWeight = FontWeight.Black,
    fontStyle = FontStyle.Italic,
    fontSize = 17.sp,
    letterSpacing = 1.sp,
)

public val streetLabel: TextStyle = TextStyle(
    fontWeight = FontWeight.ExtraBold,
    fontStyle = FontStyle.Italic,
    fontSize = 11.sp,
    letterSpacing = 0.8.sp,
)

/** Подпись строки в окне. */
public val streetRow: TextStyle = TextStyle(
    fontWeight = FontWeight.Black,
    fontStyle = FontStyle.Italic,
    fontSize = 14.sp,
    letterSpacing = 0.4.sp,
)

/** Надпись на плашке выбора. */
public val streetChip: TextStyle = TextStyle(
    fontWeight = FontWeight.Black,
    fontStyle = FontStyle.Italic,
    fontSize = 13.sp,
    letterSpacing = 0.6.sp,
)

public val streetButton: TextStyle = TextStyle(
    fontWeight = FontWeight.Black,
    fontStyle = FontStyle.Italic,
    fontSize = 16.sp,
    letterSpacing = 1.2.sp,
)

public val streetValue: TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = 22.sp,
)

public val streetUnit: TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
)

/** Единый размер «обычного» текста в street-панелях: статусы, подписи, инлайн-значения степперов. */
public val streetBody: TextStyle = TextStyle(
    fontSize = 14.sp,
    lineHeight = 19.sp,
)

/** Слово, которое при крупном шрифте телефона не влезло, чуть мельчает, а не рвётся посередине: «НАСТР-ОЙКИ» не прочесть. */
public fun TextStyle.shrinkToFit(smallest: Float = 0.6f): TextAutoSize =
    TextAutoSize.StepBased(minFontSize = fontSize * smallest, maxFontSize = fontSize, stepSize = 0.5.sp)

public fun String.upper(): String = uppercase()
