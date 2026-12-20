package n7.bondcast.ui.street

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * Попросил ли человек в настройках телефона убрать анимации. Compose сам слушает эту настройку только на Android.
 */
public expect fun reduceMotion(): Boolean

/** Экран читают вслух: то, что уходит само, должно задержаться. */
@Composable
public expect fun screenReaderOn(): Boolean

/**
 * Отклик на касание: кнопка на миг тускнеет. Без пружин и тряски — эфир смотрят, а не играют с кнопками, и каждый лишний
 * кадр анимации греет телефон. С клавиатуры вокруг выбранного белая рамка.
 */
@Composable
public fun Modifier.streetPress(source: InteractionSource, shape: Shape): Modifier {
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val alpha = animateFloatAsState(
        targetValue = if (pressed) PRESSED_ALPHA else if (hovered) HOVERED_ALPHA else 1f,
        animationSpec = if (reduceMotion()) snap() else tween(PRESS_MS),
        label = "press",
    )
    return graphicsLayer { this.alpha = alpha.value }
        .drawWithContent {
            drawContent()
            if (focused) {
                drawOutline(shape.createOutline(size, layoutDirection, this), Color.White, style = Stroke(3.dp.toPx()))
            }
        }
}

/** Нажимаемый элемент в общем стиле. Фон и рамку ставить после него: он обрезает по форме и тускнеет вместе с ними. */
@Composable
public fun Modifier.streetClickable(
    shape: Shape,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    return streetPress(source, shape)
        .clip(shape)
        .clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
}

/** Окно выезжает коротко и без отскока: пока оно едет, перерисовывается весь экран эфира. */
public fun panelEnter(fromStart: Boolean = true): EnterTransition =
    if (reduceMotion()) {
        EnterTransition.None
    } else {
        fadeIn(tween(PANEL_MS)) + slideInHorizontally(tween(PANEL_MS)) { if (fromStart) -it / PANEL_SHIFT else it / PANEL_SHIFT }
    }

public fun panelExit(fromStart: Boolean = true): ExitTransition =
    if (reduceMotion()) {
        ExitTransition.None
    } else {
        fadeOut(tween(PANEL_MS)) + slideOutHorizontally(tween(PANEL_MS)) { if (fromStart) -it / PANEL_SHIFT else it / PANEL_SHIFT }
    }

private const val PRESSED_ALPHA = 0.6f
private const val HOVERED_ALPHA = 0.85f
private const val PRESS_MS = 90
private const val PANEL_MS = 160
private const val PANEL_SHIFT = 6
