package n7.bondcast.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.largestMeme
import n7.bondcast.memes.memePlaceAt
import n7.bondcast.memes.rect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.settings.MemePlace
import n7.bondcast.settings.StreamSettings
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetChip
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/** @param image null — мемов с картинкой ещё нет, вместо неё рамка. */
private class Sample(val image: ImageBitmap?) {
    val size = if (image == null) OverlaySize(16, 9) else OverlaySize(image.width, image.height)
}

/**
 * Место мемов выбирают пальцем прямо на кадре. Пример рисуется только на экране, зрители его не видят, а в эфир место уходит,
 * как только палец отпустили.
 *
 * Кадр превью совпадает с эфирным, поэтому доли экрана равны долям эфира.
 */
@Composable
internal fun MemePlacer(
    memes: MemeController,
    aspect: Float,
    settings: StreamSettings,
    onUpdateSettings: (StreamSettings) -> Unit,
    onDone: () -> Unit,
) {
    val current by rememberUpdatedState(settings)
    val update by rememberUpdatedState(onUpdateSettings)
    var place by remember { mutableStateOf(settings.memesPlace) }
    var held by remember { mutableStateOf(false) }
    val sample by produceState<Sample?>(null, memes) {
        value = Sample(withContext(Dispatchers.Default) { memes.sample()?.let(::decoded) })
    }
    val save = { update(current.copy(memesPlace = place)) }
    BackHandler(enabled = true, onBack = onDone)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val width = minOf(screen.width, screen.height * aspect)
        val frame = Rect(Offset((screen.width - width) / 2f, (screen.height - width / aspect) / 2f), Size(width, width / aspect))
        val shown = sample
        if (shown != null && frame.width >= 1f && frame.height >= 1f) {
            val area = OverlaySize(frame.width.roundToInt(), frame.height.roundToInt())
            val spoken = stringResource(Res.string.memes_place_spoken)
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            SampleOnFrame(
                sample = shown,
                frame = frame,
                rect = { place.on(shown, area, frame) },
                // линии показывают, к чему мем прилип, и только пока его держат
                guides = { Pair(held && abs(place.x - 0.5f) < SAME, held && abs(place.y - 0.5f) < SAME) },
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = spoken }
                    .focusRequester(focus)
                    .onKeyEvent { event ->
                        val (move, zoom) = KEYS[event.key] ?: return@onKeyEvent false
                        if (event.type == KeyEventType.KeyDown) {
                            val center = place.on(shown, area, frame).center - frame.topLeft
                            val size = (place.size * zoom).coerceAtMost(most(shown, area, place))
                            place = memePlaceAt(center.x + move.x * area.width, center.y + move.y * area.height, size, shown.size, area)
                        } else {
                            save()
                        }
                        true
                    }
                    .focusable()
                    .pointerInput(shown, frame) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val before = place
                            val start = before.on(shown, area, frame)
                            val fromCenter = (down.position - start.center).getDistance()
                            val fromGrip = (down.position - start.bottomRight).getDistance()
                            // у маленького мема кружок рядом с серединой, а взяли его за неё
                            var pulled = fromGrip < GRIP_TOUCH.toPx() && fromGrip < fromCenter
                            // середина и размер копятся отдельно от места: оно остановится у края и прилипнет, а палец пойдёт дальше
                            var center = start.center - frame.topLeft
                            var size = before.size
                            var moved = false
                            held = true
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    // жест забрала система: свайп «назад» от края не должен сдвинуть мем
                                    if (event.changes.any { it.isConsumed }) {
                                        place = before
                                        moved = false
                                        break
                                    }
                                    if (event.changes.count { it.pressed } > 1) pulled = false
                                    if (pulled) {
                                        size = before.size * (event.changes.first().position - start.center).getDistance() / fromCenter
                                    } else {
                                        center += event.calculatePan()
                                        size *= event.calculateZoom()
                                    }
                                    size = size.coerceIn(MemePlace.MIN_SIZE, most(shown, area, before))
                                    if (event.changes.any { it.position != it.previousPosition }) {
                                        moved = true
                                        place = memePlaceAt(snapped(center.x, frame.width), snapped(center.y, frame.height), size, shown.size, area)
                                    }
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            } finally {
                                held = false
                                if (moved) save()
                            }
                        }
                    },
            )
        }
        // кнопки не мешают поставить мем под них
        if (!held) {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(Res.string.memes_place_hint),
                    color = Color.White,
                    style = streetBody,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.background(DiscordColors.panel.copy(alpha = 0.97f), ChipShape).padding(horizontal = 14.dp, vertical = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StreetChip(stringResource(Res.string.memes_place_reset), selected = false, modifier = Modifier.widthIn(min = 120.dp)) {
                        place = MemePlace()
                        save()
                    }
                    StreetChip(stringResource(Res.string.memes_place_done), selected = true, modifier = Modifier.widthIn(min = 120.dp), onClick = onDone)
                }
            }
        }
    }
}

/** Место читается только при отрисовке: пока палец ведёт мем, экран не пересобирается. */
@Composable
private fun SampleOnFrame(sample: Sample, frame: Rect, rect: () -> Rect, guides: () -> Pair<Boolean, Boolean>, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val word = stringResource(Res.string.memes_place_sample)
    Canvas(modifier) {
        val at = rect()
        if (sample.image != null) {
            drawImage(
                image = sample.image,
                dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()),
                dstSize = IntSize(at.width.roundToInt().coerceAtLeast(1), at.height.roundToInt().coerceAtLeast(1)),
            )
        } else {
            drawRect(DiscordColors.panel.copy(alpha = 0.7f), at.topLeft, at.size)
            val text = measurer.measure(word, streetChip)
            drawText(text, Color.White, at.center - Offset(text.size.width / 2f, text.size.height / 2f))
        }
        drawRect(DiscordColors.accent, at.topLeft, at.size, style = Stroke(2.dp.toPx()))
        val (vertical, horizontal) = guides()
        val line = Color.White.copy(alpha = 0.8f)
        if (vertical) drawLine(line, frame.topCenter, frame.bottomCenter, 1.dp.toPx())
        if (horizontal) drawLine(line, frame.centerLeft, frame.centerRight, 1.dp.toPx())
        drawCircle(Color.White, GRIP.toPx(), at.bottomRight)
        drawCircle(DiscordColors.accent, (GRIP - 2.dp).toPx(), at.bottomRight)
    }
}

private fun MemePlace.on(sample: Sample, area: OverlaySize, frame: Rect): Rect =
    rect(sample.size, area).let { Rect(it.left, it.top, it.right, it.bottom).translate(frame.topLeft) }

/** Дальше пример не растёт, а остальные мемы росли бы, и этого не было бы видно. */
private fun most(sample: Sample, area: OverlaySize, now: MemePlace): Float = maxOf(largestMeme(sample.size, area), now.size)

private fun snapped(center: Float, whole: Float): Float = if (abs(center / whole - 0.5f) < SNAP) whole / 2f else center

private fun decoded(bytes: ByteArray): ImageBitmap? = runCatching { bytes.decodeToImageBitmap() }.getOrNull()

private const val SNAP = 0.02f
private const val SAME = 0.002f
private const val KEY_STEP = 0.02f
private const val KEY_ZOOM = 1.08f
private val GRIP = 10.dp
private val GRIP_TOUCH = 28.dp

/** Куда сдвинуть и во сколько раз увеличить. */
private val KEYS: Map<Key, Pair<Offset, Float>> = mapOf(
    Key.DirectionLeft to (Offset(-KEY_STEP, 0f) to 1f),
    Key.DirectionRight to (Offset(KEY_STEP, 0f) to 1f),
    Key.DirectionUp to (Offset(0f, -KEY_STEP) to 1f),
    Key.DirectionDown to (Offset(0f, KEY_STEP) to 1f),
    Key.Plus to (Offset.Zero to KEY_ZOOM),
    Key.Equals to (Offset.Zero to KEY_ZOOM),
    Key.Minus to (Offset.Zero to 1f / KEY_ZOOM),
)
