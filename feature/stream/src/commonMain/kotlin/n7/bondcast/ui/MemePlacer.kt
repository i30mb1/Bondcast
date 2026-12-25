package n7.bondcast.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import n7.bondcast.DiscordColors
import n7.bondcast.alerts.DonationCard
import n7.bondcast.alerts.MessageSample
import n7.bondcast.alerts.cardPlaceAt
import n7.bondcast.alerts.rect
import n7.bondcast.alerts.sampleCard
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.largestMeme
import n7.bondcast.memes.memePlaceAt
import n7.bondcast.memes.rect
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.WHITE
import n7.bondcast.settings.CardPlace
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

/** Та же карточка, что уйдёт в эфир, только под размер кадра на экране. */
private class CardSample(sample: MessageSample, area: OverlaySize, measurer: TextMeasurer) {
    val card = sampleCard(sample, minOf(area.width, area.height)) { text, size, isBold -> measurer.line(text, size, isBold).size.width.toFloat() }
    val lines = card.lines.map { it to measurer.line(it.text, it.size, it.isBold, it.color) }
    val width = card.width.toFloat()
    val height = card.height.toFloat()
}

/**
 * Место мемов и карточки с сообщением выбирают пальцем прямо на кадре. Примеры рисуются только на экране, зрители их не видят, а
 * в эфир место уходит, как только палец отпустили.
 *
 * Кадр превью совпадает с эфирным, поэтому доли экрана равны долям эфира.
 *
 * @param memes null — мемов нет или они выключены: двигают одну карточку.
 */
@Composable
internal fun MemePlacer(
    memes: MemeController?,
    aspect: Float,
    settings: StreamSettings,
    onUpdateSettings: (StreamSettings) -> Unit,
    onDone: () -> Unit,
) {
    val current by rememberUpdatedState(settings)
    val update by rememberUpdatedState(onUpdateSettings)
    val memeSpot = remember { SharedPlace(settings.memesPlace) }
    val cardSpot = remember { SharedPlace(settings.cardPlace) }
    SideEffect {
        memeSpot.onStored(settings.memesPlace)
        cardSpot.onStored(settings.cardPlace)
    }
    // выбрана карточка, а не мем: её двигают стрелки. Выбирает палец или Tab
    var isCard by rememberSaveable { mutableStateOf(memes == null) }
    var held by remember { mutableStateOf(false) }
    val meme by produceState<Sample?>(null, memes) {
        value = memes?.let { Sample(withContext(Dispatchers.Default) { it.sample()?.let(::decoded) }) }
    }
    // оба места: в настройках второе может быть ещё прежним, если его сдвинули только что
    val save = { update(current.copy(memesPlace = memeSpot.save(), cardPlace = cardSpot.save())) }
    BackHandler(enabled = true, onBack = onDone)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val width = minOf(screen.width, screen.height * aspect)
        val frame = Rect(Offset((screen.width - width) / 2f, (screen.height - width / aspect) / 2f), Size(width, width / aspect))
        if (frame.width >= 1f && frame.height >= 1f) {
            val area = OverlaySize(frame.width.roundToInt(), frame.height.roundToInt())
            val measurer = rememberTextMeasurer()
            val words = MessageSample(stringResource(Res.string.memes_sample_name), stringResource(Res.string.memes_sample_text))
            val card = remember(words, area, measurer) { CardSample(words, area, measurer) }
            val memeFocus = remember { FocusRequester() }
            val cardFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { (if (isCard || memes == null) cardFocus else memeFocus).requestFocus() }
            if (memes != null) {
                val at = { meme?.let { memeSpot.shown.on(it, area, frame) } ?: Rect.Zero }
                KeyTarget(stringResource(Res.string.memes_place_spoken), at, memeFocus, onFocus = { isCard = false }, onSave = save) { move, zoom ->
                    val shown = meme ?: return@KeyTarget
                    val place = memeSpot.shown
                    val center = place.on(shown, area, frame).center - frame.topLeft
                    val size = (place.size * zoom).coerceAtMost(most(shown, area, place))
                    memeSpot.move(memePlaceAt(center.x + move.x * area.width, center.y + move.y * area.height, size, shown.size, area))
                }
            }
            KeyTarget(stringResource(Res.string.card_place_spoken), { cardSpot.shown.on(card, area, frame) }, cardFocus, onFocus = { isCard = true }, onSave = save) { move, _ ->
                val center = cardSpot.shown.on(card, area, frame).center - frame.topLeft
                cardSpot.move(cardPlaceAt(center.x + move.x * area.width, center.y + move.y * area.height, card.width, card.height, area))
            }
            SamplesOnFrame(
                meme = { meme },
                card = card,
                frame = frame,
                memeRect = { memeSpot.shown.on(it, area, frame) },
                cardRect = { cardSpot.shown.on(card, area, frame) },
                isCard = { isCard },
                // линии показывают, к чему прилипло, и только пока держат
                guides = {
                    val x = if (isCard) cardSpot.shown.x else memeSpot.shown.x
                    val y = if (isCard) cardSpot.shown.y else memeSpot.shown.y
                    Pair(held && abs(x - 0.5f) < SAME, held && abs(y - 0.5f) < SAME)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(card, frame) {
                        val reach = GrabReach(SLACK.toPx(), GRIP_HIT.toPx(), GRIP_TOUCH.toPx())
                        awaitEachGesture {
                            val shown = meme
                            val memeAt = { shown?.let { memeSpot.shown.on(it, area, frame) } }
                            val cardAt = { cardSpot.shown.on(card, area, frame) }
                            val (finger, grab) = awaitGrab(canPinch = shown != null) { grabAt(it, memeAt(), cardAt(), reach) } ?: return@awaitEachGesture
                            val onCard = grab == Grab.CARD
                            (if (onCard) cardFocus else memeFocus).requestFocus()
                            isCard = onCard
                            val spot = if (onCard) cardSpot else memeSpot
                            val before = memeSpot.shown
                            val start = memeAt()?.takeIf { !onCard } ?: cardAt()
                            val fromCenter = (finger.position - start.center).getDistance()
                            var pulled = grab == Grab.MEME_SIZE
                            // середина и размер копятся отдельно от места: оно остановится у края и прилипнет, а палец пойдёт дальше
                            var center = start.center - frame.topLeft
                            var size = before.size
                            var moved = false
                            spot.hold()
                            held = true
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    // жест забрала система: свайп «назад» от края не должен ничего сдвинуть
                                    if (event.changes.any { it.isConsumed }) {
                                        moved = false
                                        break
                                    }
                                    // карточку ведёт только тот палец, что её взял: другой может просто лежать на экране
                                    val own = event.changes.filter { !onCard || it.id == finger.id }
                                    if (own.size > 1) pulled = false
                                    if (onCard) {
                                        own.forEach { center += it.positionChange() }
                                    } else if (pulled) {
                                        size = before.size * (own.first().position - start.center).getDistance() / fromCenter
                                    } else {
                                        center += event.calculatePan()
                                        size *= event.calculateZoom()
                                    }
                                    if (own.any { it.position != it.previousPosition }) {
                                        moved = true
                                        val x = snapped(center.x, frame.width)
                                        val y = snapped(center.y, frame.height)
                                        if (onCard || shown == null) {
                                            cardSpot.move(cardPlaceAt(x, y, card.width, card.height, area))
                                        } else {
                                            size = size.coerceIn(MemePlace.MIN_SIZE, most(shown, area, before))
                                            memeSpot.move(memePlaceAt(x, y, size, shown.size, area))
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                } while (own.any { it.pressed })
                            } finally {
                                held = false
                                if (moved) save() else spot.release()
                            }
                        }
                    },
            )
        }
        // кнопки не мешают поставить что-нибудь под них. Под кадром места нет — они сбоку: снизу по центру карточка
        if (!held) {
            val isBeside = with(LocalDensity.current) { screen.height - frame.bottom < BUTTONS.toPx() }
            Column(
                modifier = Modifier
                    .align(if (isBeside) Alignment.CenterStart else Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp)
                    .widthIn(max = if (isBeside) BESIDE else Dp.Unspecified),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(if (memes == null) Res.string.card_place_hint else Res.string.memes_place_hint),
                    color = Color.White,
                    style = streetBody,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.background(DiscordColors.panel.copy(alpha = 0.97f), ChipShape).padding(horizontal = 14.dp, vertical = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StreetChip(stringResource(Res.string.memes_place_reset), selected = false, modifier = Modifier.widthIn(min = 120.dp)) {
                        cardSpot.move(CardPlace())
                        // мема не видно — и место его не трогаем: человек не заметил бы, что оно пропало
                        if (memes != null) memeSpot.move(MemePlace())
                        save()
                    }
                    StreetChip(stringResource(Res.string.memes_place_done), selected = true, modifier = Modifier.widthIn(min = 120.dp), onClick = onDone)
                }
            }
        }
    }
}

/**
 * Ждёт палец, который за что-нибудь взялся: первый может лежать мимо примеров. null — отпустили все или жест забрала система.
 *
 * @param canPinch маленький мем щиплют двумя пальцами по сторонам, и оба мимо него.
 */
private suspend fun AwaitPointerEventScope.awaitGrab(canPinch: Boolean, grabAt: (Offset) -> Grab?): Pair<PointerInputChange, Grab>? {
    awaitFirstDown()
    // на iPhone два пальца могут опуститься одним событием
    var event = currentEvent
    while (event.changes.any { it.pressed } && event.changes.none { it.isConsumed }) {
        val downs = event.changes.filter { it.changedToDown() }
        downs.firstNotNullOfOrNull { down -> grabAt(down.position)?.let { down to it } }?.let { return it }
        if (canPinch && downs.isNotEmpty() && event.changes.count { it.pressed } > 1) return downs.first() to Grab.MEME
        event = awaitPointerEvent()
    }
    return null
}

/**
 * Пример для клавиатуры и чтения с экрана: Tab переходит с одного на другой, стрелки двигают.
 *
 * @param at где пример на экране: лежи они друг на друге во весь экран, чтение с экрана нашло бы только верхний.
 */
@Composable
private fun KeyTarget(
    spoken: String,
    at: () -> Rect,
    focus: FocusRequester,
    onFocus: () -> Unit,
    onSave: () -> Unit,
    onKey: (move: Offset, zoom: Float) -> Unit,
) {
    Box(
        Modifier
            .layout { measurable, constraints ->
                val rect = at()
                val target = measurable.measure(Constraints.fixed(rect.width.roundToInt(), rect.height.roundToInt()))
                layout(constraints.maxWidth, constraints.maxHeight) { target.place(rect.left.roundToInt(), rect.top.roundToInt()) }
            }
            .semantics { contentDescription = spoken }
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onKeyEvent { event ->
                val (move, zoom) = KEYS[event.key] ?: return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) onKey(move, zoom) else onSave()
                true
            }
            .focusable(),
    )
}

/** Места читаются только при отрисовке: пока палец ведёт пример, экран не пересобирается. */
@Composable
private fun SamplesOnFrame(
    meme: () -> Sample?,
    card: CardSample,
    frame: Rect,
    memeRect: (Sample) -> Rect,
    cardRect: () -> Rect,
    isCard: () -> Boolean,
    guides: () -> Pair<Boolean, Boolean>,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val word = stringResource(Res.string.memes_place_sample)
    Canvas(modifier) {
        val shown = meme()
        if (shown != null) drawMeme(shown, memeRect(shown), measurer, word, edge(!isCard()))
        drawCard(card, cardRect().topLeft, edge(isCard()))
        // поверх карточки: под ней кружка не видно, и мем не растянуть
        if (shown != null) drawGrip(memeRect(shown).bottomRight)
        val (vertical, horizontal) = guides()
        val line = Color.White.copy(alpha = 0.8f)
        if (vertical) drawLine(line, frame.topCenter, frame.bottomCenter, 1.dp.toPx())
        if (horizontal) drawLine(line, frame.centerLeft, frame.centerRight, 1.dp.toPx())
    }
}

private fun DrawScope.drawMeme(sample: Sample, at: Rect, measurer: TextMeasurer, word: String, edge: Color) {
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
    drawRect(edge, at.topLeft, at.size, style = Stroke(2.dp.toPx()))
}

private fun DrawScope.drawGrip(at: Offset) {
    drawCircle(Color.White, GRIP.toPx(), at)
    drawCircle(DiscordColors.accent, (GRIP - 2.dp).toPx(), at)
}

/** То же, что [DonationCard] рисует в кадр, и рамка выбранного поверх. */
private fun DrawScope.drawCard(sample: CardSample, topLeft: Offset, edge: Color) = translate(topLeft.x, topLeft.y) {
    val card = sample.card
    val start = Offset(card.border / 2, card.border / 2)
    val inside = Size(card.width - card.border, card.height - card.border)
    val corner = CornerRadius(card.radius)
    drawRoundRect(Color(DonationCard.BACKGROUND), start, inside, corner)
    drawRoundRect(Color(DonationCard.BORDER_COLOR), start, inside, corner, Stroke(card.border))
    sample.lines.forEach { (line, text) -> drawText(text, topLeft = Offset(line.center - text.size.width / 2f, line.baseline - text.firstBaseline)) }
    drawRoundRect(edge, start, inside, corner, Stroke(2.dp.toPx()))
}

private fun edge(isPicked: Boolean) = if (isPicked) DiscordColors.accent else Color.White.copy(alpha = 0.5f)

/** Строка карточки. [size] уже в пикселях: крупный шрифт телефона карточку в эфире не меняет. */
private fun TextMeasurer.line(text: String, size: Float, isBold: Boolean, color: Int = WHITE): TextLayoutResult = measure(
    text = text,
    style = TextStyle(Color(color), size.sp, if (isBold) FontWeight.Bold else FontWeight.Normal),
    softWrap = false,
    maxLines = 1,
    density = Density(1f),
)

private fun MemePlace.on(sample: Sample, area: OverlaySize, frame: Rect): Rect = rect(sample.size, area).on(frame)

private fun CardPlace.on(sample: CardSample, area: OverlaySize, frame: Rect): Rect = rect(sample.width, sample.height, area).on(frame)

private fun OverlayRect.on(frame: Rect): Rect = Rect(left, top, right, bottom).translate(frame.topLeft)

/** Дальше пример не растёт, а остальные мемы росли бы, и этого не было бы видно. */
private fun most(sample: Sample, area: OverlaySize, now: MemePlace): Float = maxOf(largestMeme(sample.size, area), now.size)

private fun snapped(center: Float, whole: Float): Float = if (abs(center / whole - 0.5f) < SNAP) whole / 2f else center

private fun decoded(bytes: ByteArray): ImageBitmap? = runCatching { bytes.decodeToImageBitmap() }.getOrNull()

private const val SNAP = 0.02f
private const val SAME = 0.002f
private const val KEY_STEP = 0.02f
private const val KEY_ZOOM = 1.08f
private val GRIP = 10.dp

/** Сам кружок: под ним может быть карточка, и лишнего у неё не отнимаем. */
private val GRIP_HIT = 14.dp
private val GRIP_TOUCH = 28.dp

/** На маленьком кадре карточка тоньше пальца. */
private val SLACK = 8.dp

/** Столько высоты нужно подсказке с кнопками. */
private val BUTTONS = 120.dp

/** Две кнопки в ряд. */
private val BESIDE = 260.dp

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
