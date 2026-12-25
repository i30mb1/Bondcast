package n7.bondcast.alerts

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.settings.CardPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DonationCardTest {

    private val frames = listOf(OverlaySize(1920, 1080), OverlaySize(1080, 1920), OverlaySize(1280, 720), OverlaySize(720, 1280))

    private val samples = mapOf(
        "коротко" to CardText("Лена", "500 ₽", "Привет!"),
        "без сообщения" to CardText("Лена", "500 ₽", ""),
        "голос" to CardText("Аноним", "500 ₽", "", "Голосовое сообщение"),
        "длинно" to CardText("Александр Македонский…", "1 234 567,89 ₽", "слово и ещё слово ".repeat(12).take(200).trim()),
        "одно длинное слово" to CardText("Ы".repeat(25), "999 999 999 999,99 EVILC", "Щ".repeat(200)),
        "эмодзи" to CardText("👨‍👩‍👧‍👦👨‍👩‍👧‍👦", "5 $", "👨‍👩‍👧‍👦".repeat(18)),
        "за баллы" to CardText("Лена", "", "Привет!"),
        "за баллы с длинным именем" to CardText("Щ".repeat(25), "", "Привет!"),
        "пусто" to CardText("", "", ""),
    )

    @Test
    fun `всё написанное помещается в карточку а карточка в кадр`() {
        for (frame in frames) for ((name, text) in samples) {
            val side = minOf(frame.width, frame.height)
            val card = DonationCard.of(text, side, ::measure)
            val canvas = FakeCanvas().also(card::draw)
            canvas.areas.forEach { area ->
                val isInside = area.left >= 0 && area.top >= 0 && area.right <= card.width && area.bottom <= card.height
                assertTrue(isInside, "$name, $frame: $area вне ${card.width}x${card.height}")
            }
            assertTrue(card.width <= side && card.height <= side / 2, "$name, $frame: ${card.width}x${card.height}")
        }
    }

    @Test
    fun `не влезшее обрываем между знаками а не посреди эмодзи`() {
        // три строки заголовка, как у длинного имени иероглифами
        val text = CardText("東京大阪京都福岡札幌仙台広島神戸横浜東京大阪", "1 000 ₽", ("😀😁😂🤣😃😄😅😆😉😊😋😎😍 ").repeat(7).trim())
        fun wide(row: String, size: Float) = row.graphemes().sumOf { if (it == " ") 0.3 else if (it.length == 2) 1.17 else 1.0 }.toFloat() * size
        for (side in listOf(720, 1080)) {
            val card = DonationCard.of(text, side) { row, size, _ -> wide(row, size) }
            val last = card.lines.last()
            assertTrue(last.text.endsWith("…"), last.text)
            assertFalse(last.text.dropLast(1).last().isHighSurrogate(), last.text)
            assertTrue(card.lines.all { it.center + it.width / 2 <= card.width }, "$side")
        }
    }

    @Test
    fun `карточка внизу кадра и не выходит за край даже пока появляется`() = runTest {
        val start = testScheduler.timeSource.markNow()
        for (side in listOf(720, 1080)) for (text in samples.values) {
            val card = DonationCard.of(text, side, ::measure)
            val overlay = DonationOverlay(FakePicture(card.width, card.height, emptyList()), side, start, 0, MutableStateFlow(5_000L), CardPlace())
            advanceTimeBy(40)
            for (frame in frames + OverlaySize(1440, 1080)) {
                val canvas = FakeCanvas().also { overlay.draw(OverlayFrame(it, frame, rotationDegrees = 0, isMirror = false)) }
                val drawn = canvas.picture!!
                val bounds = overlay.bounds(frame)
                val isInBounds = drawn.left >= bounds.left && drawn.top >= bounds.top && drawn.right <= bounds.right && drawn.bottom <= bounds.bottom
                assertTrue(isInBounds, "$drawn вне $bounds")
                assertTrue(bounds.left >= 0 && bounds.top >= 0 && bounds.right <= frame.width && bounds.bottom <= frame.height, "$bounds вне $frame")
                assertTrue(drawn.bottom > frame.height * 0.85f)
            }
        }
    }

    @Test
    fun `карточка целиком в кадре в любом углу и пока появляется`() = runTest {
        val text = samples.getValue("длинно")
        for (frame in frames) for (x in listOf(0f, 0.3f, 1f)) for (y in listOf(0f, 0.99f, 1f)) {
            val side = minOf(frame.width, frame.height)
            val card = DonationCard.of(text, side, ::measure)
            val overlay = DonationOverlay(FakePicture(card.width, card.height, emptyList()), side, testScheduler.timeSource.markNow(), 0, MutableStateFlow(5_000L), CardPlace(x, y))
            fun drawn() = FakeCanvas().also { overlay.draw(OverlayFrame(it, frame, rotationDegrees = 0, isMirror = false)) }.picture!!
            val bounds = overlay.bounds(frame)
            repeat(3) {
                advanceTimeBy(100)
                val at = drawn()
                assertTrue(at.left >= 0 && at.top >= 0 && at.right <= frame.width && at.bottom <= frame.height, "$x $y: $at вне $frame")
                assertTrue(at.left >= bounds.left && at.top >= bounds.top && at.right <= bounds.right && at.bottom <= bounds.bottom, "$x $y: $at вне $bounds")
            }
            assertEquals((frame.width - card.width) * x, drawn().left, 0.5f)
            assertEquals((frame.height - card.height) * y, drawn().top, 0.5f)
            // слой на iPhone не меняет размер на ходу
            assertEquals(bounds, overlay.bounds(frame))
        }
    }

    @Test
    fun `карточка под пальцем там же где отпустили а у края останавливается`() {
        for (frame in frames) {
            val at = cardPlaceAt(frame.width * 0.45f, frame.height * 0.6f, 300f, 100f, frame).rect(300f, 100f, frame)
            assertEquals(frame.width * 0.45f, (at.left + at.right) / 2, 0.1f)
            assertEquals(frame.height * 0.6f, (at.top + at.bottom) / 2, 0.1f)
            assertEquals(CardPlace(0f, 1f), cardPlaceAt(-50f, 9_000f, 300f, 100f, frame))
        }
    }

    @Test
    fun `в повёрнутом буфере карточка на том же месте вертикального кадра`() = runTest {
        val overlay = DonationOverlay(FakePicture(600, 200, emptyList()), 1080, testScheduler.timeSource.markNow(), 0, MutableStateFlow(5_000L), CardPlace())
        advanceTimeBy(1_000)
        val frame = OverlayFrame(FakeCanvas(), OverlaySize(1920, 1080), rotationDegrees = 90, isMirror = false)
        overlay.draw(frame)
        val drawn = (frame.canvas as FakeCanvas).picture!!
        assertEquals(240f, drawn.left - frame.uprightLeft)
        assertEquals(1548f, drawn.top - frame.uprightTop)
    }

    @Test
    fun `появляется и гаснет плавно а между этим не перерисовывается`() = runTest {
        val overlay = DonationOverlay(FakePicture(600, 200, emptyList()), 1080, testScheduler.timeSource.markNow(), 0, MutableStateFlow(5_000L), CardPlace())
        fun alpha() = FakeCanvas().also { overlay.draw(OverlayFrame(it, OverlaySize(1920, 1080), 0, false)) }
        assertNull(alpha().picture)
        advanceTimeBy(140)
        assertEquals(0.75f, alpha().alpha, 0.01f)
        advanceTimeBy(1_000)
        assertEquals(1f, alpha().alpha)
        advanceTimeBy(3_790)
        assertTrue(alpha().alpha in 0.1f..0.6f)
        val redraws = DonationOverlay(FakePicture(600, 200, emptyList()), 1080, testScheduler.timeSource.markNow(), 0, MutableStateFlow(5_000L), CardPlace()).changes.toList()
        assertTrue(redraws.size in 15..25, "${redraws.size}")
        assertEquals(4_930L + 5_000, currentTime)
    }

    @Test
    fun `конец ещё не известен - карточка стоит и гаснет когда он нашёлся`() = runTest {
        val end = MutableStateFlow<Long?>(null)
        val overlay = DonationOverlay(FakePicture(600, 200, emptyList()), 1080, testScheduler.timeSource.markNow(), 0, end, CardPlace())
        fun alpha() = FakeCanvas().also { overlay.draw(OverlayFrame(it, OverlaySize(1920, 1080), 0, false)) }.alpha
        val redraws = async { overlay.changes.toList().size }
        advanceTimeBy(60_000)
        assertEquals(1f, alpha())
        end.value = 61_000
        assertEquals(1f, alpha())
        advanceTimeBy(900)
        assertTrue(alpha() in 0.1f..0.9f)
        assertTrue(redraws.await() in 15..30)
        assertEquals(61_000, currentTime)
    }

    @Test
    fun `длинное слово переносим а строки не рвём посреди слова`() {
        fun wrap(text: String, width: Int) = wrapped(text, width.toFloat()) { it.length.toFloat() }
        assertEquals(listOf("раз два", "три"), wrap("раз два три", 7))
        assertEquals(listOf("да", "абвгд", "еж ну"), wrap("да абвгдеж ну", 5))
        assertEquals(listOf("😀😀", "😀"), wrap("😀😀😀", 5))
        assertEquals(emptyList(), wrap("", 5))
    }

    @Test
    fun `длинное читать дольше`() {
        assertEquals(5_000, readingMs(""))
        assertEquals(6_000, readingMs("а".repeat(20)))
        assertEquals(15_000, readingMs("а".repeat(200)))
    }
}
