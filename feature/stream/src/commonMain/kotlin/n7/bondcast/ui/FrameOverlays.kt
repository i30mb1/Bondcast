package n7.bondcast.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import n7.bondcast.camerax.CameraHost
import n7.bondcast.camerax.PipLayout
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayLayout
import n7.bondcast.overlay.OverlayPoint
import n7.bondcast.settings.StreamSettings
import n7.bondcast.steps.StepsBadge
import n7.bondcast.steps.StepsCounter
import n7.bondcast.steps.StepsMath
import n7.bondcast.steps.StepsOverlay
import kotlin.math.roundToInt

/** Шагомер в кадре. Датчик крутится, только пока счётчик включён: пробуждения стоят батареи. */
@Composable
internal fun StepsOnAir(
    settings: StreamSettings,
    onUpdateSettings: (StreamSettings) -> Unit,
    counter: StepsCounter,
    overlay: StepsOverlay,
    compositor: OverlayCompositor,
) {
    val current by rememberUpdatedState(settings)
    val update by rememberUpdatedState(onUpdateSettings)
    DisposableEffect(counter) {
        counter.start()
        onDispose { counter.stop() }
    }
    DisposableEffect(compositor, overlay) {
        compositor.register(overlay)
        onDispose { compositor.unregister(overlay) }
    }
    // мимо композиции: каждый шаг рисуется в кадр, а экрану от него перерисовывать нечего
    LaunchedEffect(counter, settings.stepsBaseline) {
        counter.rawSteps.collect { raw ->
            overlay.steps = StepsMath.displayed(raw, current.stepsBaseline)
            // телефон перезагружали — датчик начал счёт заново, и сохранённая база стала больше сырого числа. Оставить её
            // нельзя: счётчик показывал бы прошлую сессию, а не эту
            if (raw > 0 && StepsMath.baselineStale(raw, current.stepsBaseline)) update(current.copy(stepsBaseline = 0))
        }
    }
    LaunchedEffect(settings.stepsOverlayX, settings.stepsOverlayY) { overlay.position = settings.stepsPosition }
}

private val StreamSettings.stepsPosition: OverlayPoint
    get() = StepsBadge.migrated(OverlayPoint(stepsOverlayX, stepsOverlayY))

/**
 * Хваты того, что двигают пальцем по кадру: рамки шагов и врезки второй камеры.
 *
 * Кадр превью совпадает с эфирным, поэтому доли экрана равны долям эфира, и всё встаёт у зрителей ровно туда, куда поставлено.
 */
@Composable
internal fun FrameHandles(
    aspectRatio: Float,
    host: CameraHost,
    steps: StepsOverlay?,
    settings: StreamSettings?,
    onUpdateSettings: (StreamSettings) -> Unit,
) {
    val pip by host.pipWanted.collectAsState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(aspectRatio)) {
            if (steps != null && settings != null) {
                // пока палец ведёт рамку, место живёт в памяти, а в настройки уходит один раз — на отпускании: они отвечают
                // медленнее, чем идут события жеста
                var position by remember(settings.stepsOverlayX, settings.stepsOverlayY) { mutableStateOf(settings.stepsPosition) }
                StepsDragTarget(
                    position = position,
                    onPositionChange = { moved ->
                        position = moved
                        steps.position = moved
                    },
                    onDragEnd = { moved -> onUpdateSettings(settings.copy(stepsOverlayX = moved.x, stepsOverlayY = moved.y)) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (pip) {
                val layout by host.pipLayout.collectAsState()
                PipDragTarget(layout, host::setPipLayout, Modifier.fillMaxSize())
            }
        }
    }
}

/**
 * Прозрачная область поверх превью: ловит перетаскивание врезки второй камеры.
 *
 * Саму картинку врезки рисует CameraX (композиция двух камер идёт в один поток), поэтому здесь
 * только рамка-хват и жест. Координаты — доли кадра: превью вписано в соотношение эфира, так что
 * доля на экране равна доле в эфире, и врезка встаёт у зрителей ровно туда же.
 */
@Composable
private fun PipDragTarget(
    layout: PipLayout,
    onLayoutChange: (PipLayout) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f) return@BoxWithConstraints

        val density = LocalDensity.current
        val current by rememberUpdatedState(layout)
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (layout.offsetX * frameWidth).roundToInt(),
                        (layout.offsetY * frameHeight).roundToInt(),
                    )
                }
                .size(
                    width = with(density) { (layout.scale * frameWidth).toDp() },
                    height = with(density) { (layout.scale * frameHeight).toDp() },
                )
                .pointerInput(frameWidth, frameHeight) {
                    // current, а не layout: pointerInput перезапускается только по своим ключам, и
                    // захваченный layout остался бы позицией на момент начала жеста — врезка
                    // дёргалась бы обратно на каждом событии вместо накопления сдвига
                    detectDragGestures { change, drag ->
                        change.consume()
                        val now = current
                        onLayoutChange(
                            now.copy(
                                offsetX = now.offsetX + drag.x / frameWidth,
                                offsetY = now.offsetY + drag.y / frameHeight,
                            ).coerced(),
                        )
                    }
                },
            // без .border: обводку врезки рисует сам CameraX (setBorderWidthRatio/setBorderColor
            // в CompositionSettings), поэтому её видят и зрители. Свою рамку рисовать нельзя —
            // она была бы только на экране стримера и разъезжалась бы с эфиром.
        )
    }
}

/**
 * Прозрачная область поверх превью: ловит перетаскивание рамки шагомера.
 *
 * Саму рамку рисует [StepsOverlay] в кадр (её видно и в превью, потому что оверлей-эффект
 * стоит на обоих выходах CameraX), здесь только хват под палец. Размер хвата считается по высоте
 * кадра — тем же способом, что и размер рамки в эфире, иначе они разъехались бы на не-1080p.
 */
@Composable
private fun StepsDragTarget(
    position: OverlayPoint,
    onPositionChange: (OverlayPoint) -> Unit,
    onDragEnd: (OverlayPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f) return@BoxWithConstraints

        val density = LocalDensity.current
        val scale = OverlayLayout.scale(frameHeight.roundToInt())
        val current by rememberUpdatedState(position)
        // хват не меньше 48dp: сама рамка ниже этого, а в неё ещё надо попасть пальцем на ходу.
        // Лишнее раздаём поровну на обе стороны, чтобы хват остался по центру рамки
        val minTouch = with(density) { 48.dp.toPx() }
        val touchWidth = (StepsBadge.WIDTH * scale).coerceAtLeast(minTouch)
        val touchHeight = (StepsBadge.HEIGHT * scale).coerceAtLeast(minTouch)
        val padX = (touchWidth - StepsBadge.WIDTH * scale) / 2f
        val padY = (touchHeight - StepsBadge.HEIGHT * scale) / 2f
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (position.x * frameWidth - padX).roundToInt(),
                        (position.y * frameHeight - padY).roundToInt(),
                    )
                }
                .size(
                    width = with(density) { touchWidth.toDp() },
                    height = with(density) { touchHeight.toDp() },
                )
                .pointerInput(frameWidth, frameHeight) {
                    // current, а не position: pointerInput перезапускается только по своим ключам,
                    // и захваченная позиция осталась бы той, что была в начале жеста
                    detectDragGestures(
                        // в настройки пишем только на отпускании: DataStore отвечает медленнее, чем
                        // идут события жеста, и сдвиг считался бы от последней записанной позиции
                        onDragEnd = { onDragEnd(current) },
                        onDragCancel = { onDragEnd(current) },
                    ) { change, drag ->
                        change.consume()
                        val now = current
                        onPositionChange(
                            StepsBadge.coerce(
                                OverlayPoint(now.x + drag.x / frameWidth, now.y + drag.y / frameHeight),
                                frameWidth,
                                frameHeight,
                            ),
                        )
                    }
                },
            // без .border: рамку рисует сам оверлей, и её видят зрители. Своя обводка была бы
            // только на экране стримера и разъезжалась бы с эфиром — та же логика, что у врезки PiP
        )
    }
}
