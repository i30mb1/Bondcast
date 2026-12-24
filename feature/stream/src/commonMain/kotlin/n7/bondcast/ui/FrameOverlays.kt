package n7.bondcast.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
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

/**
 * Датчик крутится, только пока счётчик включён: пробуждения стоят батареи.
 *
 * Запуск — на каждом возврате на экран: доступ могли выдать в системном окне или в настройках.
 */
@Composable
internal fun StepsSensor(counter: StepsCounter) {
    LifecycleResumeEffect(counter) {
        counter.start()
        onPauseOrDispose { }
    }
    DisposableEffect(counter) { onDispose { counter.stop() } }
}

/** Шагомер в кадре. */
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
    SideEffect(settings.stepsOverlayX, settings.stepsOverlayY) { overlay.position = settings.stepsPosition }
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
                val position = remember(settings.stepsOverlayX, settings.stepsOverlayY) { mutableStateOf(settings.stepsPosition) }
                StepsDragTarget(
                    position = { position.value },
                    onPositionChange = { moved ->
                        position.value = moved
                        steps.position = moved
                    },
                    onDragEnd = { onUpdateSettings(settings.copy(stepsOverlayX = position.value.x, stepsOverlayY = position.value.y)) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (pip) {
                val layout = host.pipLayout.collectAsState()
                PipDragTarget({ layout.value }, host::setPipLayout, Modifier.fillMaxSize())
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
 *
 * @param layout лямбдой: место меняется на каждое движение пальца, и читать его надо при раскладке, а не в композиции
 */
@Composable
private fun PipDragTarget(
    layout: () -> PipLayout,
    onLayoutChange: (PipLayout) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f) return@BoxWithConstraints

        Box(
            modifier = Modifier
                .offset {
                    val place = layout()
                    IntOffset((place.offsetX * frameWidth).roundToInt(), (place.offsetY * frameHeight).roundToInt())
                }
                .layout { measurable, _ ->
                    val scale = layout().scale
                    val area = measurable.measure(Constraints.fixed((scale * frameWidth).roundToInt(), (scale * frameHeight).roundToInt()))
                    layout(area.width, area.height) { area.place(0, 0) }
                }
                .dragged(
                    frameWidth,
                    frameHeight,
                    from = { layout().let { OverlayPoint(it.offsetX, it.offsetY) } },
                    onMove = { to -> onLayoutChange(layout().copy(offsetX = to.x, offsetY = to.y).coerced()) },
                ),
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
 *
 * @param position лямбдой — по той же причине, что и место врезки в [PipDragTarget]
 */
@Composable
private fun StepsDragTarget(
    position: () -> OverlayPoint,
    onPositionChange: (OverlayPoint) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f) return@BoxWithConstraints

        val density = LocalDensity.current
        val scale = OverlayLayout.scale(frameHeight.roundToInt())
        // хват не меньше 64dp: сама рамка ниже этого, а в неё ещё надо попасть пальцем на ходу.
        // Лишнее раздаём поровну на обе стороны, чтобы хват остался по центру рамки
        val minTouch = with(density) { 64.dp.toPx() }
        val touchWidth = (StepsBadge.WIDTH * scale).coerceAtLeast(minTouch)
        val touchHeight = (StepsBadge.HEIGHT * scale).coerceAtLeast(minTouch)
        val padX = (touchWidth - StepsBadge.WIDTH * scale) / 2f
        val padY = (touchHeight - StepsBadge.HEIGHT * scale) / 2f
        Box(
            modifier = Modifier
                .offset {
                    val place = position()
                    IntOffset((place.x * frameWidth - padX).roundToInt(), (place.y * frameHeight - padY).roundToInt())
                }
                .size(
                    width = with(density) { touchWidth.toDp() },
                    height = with(density) { touchHeight.toDp() },
                )
                // в настройки пишем только на отпускании: DataStore отвечает медленнее, чем идут события жеста
                .dragged(
                    frameWidth,
                    frameHeight,
                    from = position,
                    onMove = { to -> onPositionChange(StepsBadge.coerce(to, frameWidth, frameHeight)) },
                    onEnd = onDragEnd,
                ),
            // без .border: рамку рисует сам оверлей, и её видят зрители. Своя обводка была бы
            // только на экране стримера и разъезжалась бы с эфиром — та же логика, что у врезки PiP
        )
    }
}

/**
 * Ведёт прямоугольник за пальцем; места — в долях кадра.
 *
 * Сдвиг копится здесь, а не от места с экрана: событий за кадр бывает несколько, экран успевает лишь за последним, и
 * рамка отставала бы от пальца. А обработчики берутся свежие: жест живёт дольше одной композиции, и со старыми второе
 * перетаскивание писало бы в уже выброшенное состояние.
 */
@Composable
private fun Modifier.dragged(
    frameWidth: Float,
    frameHeight: Float,
    from: () -> OverlayPoint,
    onMove: (OverlayPoint) -> Unit,
    onEnd: () -> Unit = {},
): Modifier {
    val start by rememberUpdatedState(from)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    return pointerInput(frameWidth, frameHeight) {
        awaitEachGesture {
            // без порога жеста: здесь нечего путать с нажатием, а с ним рамка трогалась рывком и короткий сдвиг не замечала
            val finger = awaitFirstDown().id
            val place = start()
            var x = place.x
            var y = place.y
            var moved = false
            drag(finger) { change ->
                val shift = change.positionChange()
                change.consume()
                moved = true
                x += shift.x / frameWidth
                y += shift.y / frameHeight
                move(OverlayPoint(x, y))
            }
            if (moved) end()
        }
    }
}
