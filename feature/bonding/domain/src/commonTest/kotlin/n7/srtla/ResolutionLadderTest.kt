package n7.srtla

import n7.srtla.abr.LadderGap
import n7.srtla.abr.ResolutionLadder
import n7.srtla.abr.resolutionLadder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Лестница разрешений: когда кадр меньше, когда снова полный и как не скакать. */
class ResolutionLadderTest {
    private val log = ArrayList<String>()
    private val ladder: ResolutionLadder = resolutionLadder(fps = 24) { log += it }
    private var nanos = 1_000_000_000L

    /** Пять замеров в секунду, как в приложении. @return высоты после каждого. */
    private fun hold(seconds: Double, kbps: Int, queueMs: Int = 0): List<Int> = List((seconds * 5).toInt()) {
        nanos += 200_000_000L
        ladder.onSample(nanos, kbps, queueMs)
    }

    @Test
    fun `на хорошей сети полный кадр`() {
        assertEquals(1_080, ladder.height)
        assertTrue(hold(60.0, 4_500).all { it == 1_080 })
        assertTrue(hold(60.0, 300).all { it == 1_080 })
        assertTrue(log.isEmpty())
    }

    @Test
    fun `ниже 300 четыре секунды подряд кадр 720`() {
        assertTrue(hold(3.8, 280).all { it == 1_080 })
        assertEquals(720, hold(0.4, 280).last())
        assertEquals(listOf("кадр вниз 1080p → 720p (битрейт 280, очередь 0 мс)"), log)
    }

    @Test
    fun `короткий провал кадр не трогает`() {
        repeat(10) {
            hold(3.0, 250)
            hold(0.2, 900)
        }
        assertEquals(1_080, ladder.height)
    }

    @Test
    fun `у дна и с забитой сетью вниз через секунду`() {
        assertEquals(720, hold(1.2, 150, queueMs = 600).last())
    }

    @Test
    fun `у дна без очереди ждём как обычно`() {
        assertTrue(hold(3.8, 150, queueMs = 100).all { it == 1_080 })
        assertEquals(720, hold(0.4, 150).last())
    }

    @Test
    fun `каждая ступень вниз ждёт своего`() {
        assertEquals(720, hold(1.2, 150, queueMs = 600).last())
        // на 720 кодер держит и 150: дальше вниз — только после своих четырёх секунд
        assertTrue(hold(3.8, 150, queueMs = 600).all { it == 720 })
        assertEquals(540, hold(0.4, 150).last())
        assertEquals(540, hold(30.0, 150).last())
    }

    @Test
    fun `на 720 между 220 и 400 стоим`() {
        hold(5.0, 250)
        assertTrue(hold(120.0, 250).all { it == 720 })
        assertTrue(hold(120.0, 390).all { it == 720 })
    }

    @Test
    fun `наверх после пятнадцати секунд от 400`() {
        hold(5.0, 250)
        assertEquals(720, ladder.height)
        assertTrue(hold(14.8, 450).all { it == 720 })
        assertEquals(1_080, hold(0.4, 450).last())
    }

    @Test
    fun `сеть намного лучше порога наверх через пять секунд`() {
        hold(5.0, 250)
        assertTrue(hold(4.8, 900).all { it == 720 })
        assertEquals(1_080, hold(0.4, 900).last())
    }

    @Test
    fun `сброс автобитрейта начинает подъём заново`() {
        // эмулятор 21.12.2026: проба автобитрейта до 1004, сброс на 800 по rtt — и кадр шёл наверх через 0,35 с
        hold(5.0, 250)
        hold(4.8, 1_004)
        assertTrue(hold(0.4, 900).all { it == 720 })
        assertTrue(hold(4.6, 900).all { it == 720 })
        assertEquals(1_080, hold(0.6, 900).last())
    }

    @Test
    fun `ровно на пороге быстрого подъёма ждём как обычно`() {
        hold(5.0, 250)
        assertTrue(hold(14.8, 800).all { it == 720 })
        assertEquals(1_080, hold(0.4, 800).last())
    }

    @Test
    fun `провал посреди хорошей полосы начинает отсчёт заново`() {
        hold(5.0, 250)
        hold(10.0, 450)
        hold(0.2, 350)
        assertTrue(hold(14.6, 450).all { it == 720 })
        assertEquals(1_080, hold(0.6, 450).last())
    }

    @Test
    fun `очередь в сети держит кадр меньше`() {
        hold(5.0, 250)
        assertTrue(hold(30.0, 1_000, queueMs = 600).all { it == 720 })
        assertEquals(1_080, hold(5.2, 1_000, queueMs = 100).last())
    }

    @Test
    fun `с 540 наверх по ступени за раз`() {
        hold(10.0, 150)
        assertEquals(540, ladder.height)
        assertEquals(720, hold(15.2, 350).last())
        assertEquals(1_080, hold(15.2, 450).last())
    }

    @Test
    fun `новое соединение с полного кадра`() {
        hold(10.0, 150)
        ladder.reset()
        assertEquals(1_080, ladder.height)
        assertTrue(hold(3.0, 280).all { it == 1_080 })
        assertEquals("кадр с начала: 540p → 1080p", log.last())
    }

    @Test
    fun `пороги в битах на кадр`() {
        val at30 = LadderGap.auto(30).first()
        assertEquals(listOf(375, 500, 250), listOf(at30.downBelowKbps, at30.upFromKbps, at30.rushAtOrBelowKbps))
        val at24 = LadderGap.auto(24)
        assertEquals(listOf(1_080, 720, 540), listOf(at24[0].upper, at24[0].lower, at24[1].lower))
        assertEquals(listOf(300, 400, 220, 300), listOf(at24[0].downBelowKbps, at24[0].upFromKbps, at24[1].downBelowKbps, at24[1].upFromKbps))
    }
}
