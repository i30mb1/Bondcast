package n7.bondcast.bonding.net

import n7.bondcast.bonding.LinkInfo
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport.CELLULAR
import n7.srtla.scheduler.Transport.WIFI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Какими адресами ходят линки и замечает ли переход эфир. */
class HomeLinksTest {

    private val street = TestPath(40)
    private val never = TestPath(40) { false }

    private fun stand(vararg uplinks: TestUplink) = HomeStand(uplinks.toList())

    private fun check(value: Int, atMost: Int) = assertTrue(value in 0..atMost, "$value мс, а можно $atMost")

    /** Приёмник ждёт опоздавший пакет полторы секунды. */
    private fun HomeStand.unbroken(from: Int = 0, until: Int = nowMs - 2_000) = check(worstDelay(from, until), atMost = 1_500)

    @Test
    fun `отвечают оба адреса и эфир переезжает на домашний незаметно`() {
        val stand = stand(TestUplink(WIFI, street, TestPath(2)))
        stand.runUntil(1_500)
        assertEquals(listOf("улица", "дом"), stand.addresses(0))
        stand.runUntil(20_000)
        assertEquals(listOf("дом"), stand.addresses(0))
        check(stand.liveAtMs, atMost = 300)
        check(stand.worstDelay(0, 18_000), atMost = 350)
    }

    @Test
    fun `домашний не отвечает и старт не позже чем без него`() {
        val one = stand(TestUplink(WIFI, street)).apply { runUntil(5_000) }
        val two = stand(TestUplink(WIFI, street, never)).apply { runUntil(5_000) }
        assertEquals(one.liveAtMs, two.liveAtMs)
        assertEquals(listOf("улица"), two.addresses(0))
    }

    @Test
    fun `роутер не пускает из дома на внешний адрес и эфир идёт через домашний`() {
        val stand = stand(TestUplink(WIFI, never, TestPath(2))).apply { runUntil(20_000) }
        check(stand.liveAtMs, atMost = 100)
        assertEquals(listOf("дом"), stand.addresses(0))
        stand.unbroken()
    }

    @Test
    fun `проверка домашнего запоздала и эфир всё равно выходит`() {
        val stand = stand(TestUplink(WIFI, never, TestPath(2), checkMs = 420)).apply { runUntil(5_000) }
        check(stand.liveAtMs, atMost = 1_200)
    }

    @Test
    fun `сотовая всегда идёт на внешний`() {
        val stand = stand(TestUplink(CELLULAR, street, TestPath(2)), TestUplink(WIFI, never, TestPath(2))).apply { runUntil(20_000) }
        assertEquals(listOf("улица"), stand.addresses(0))
        assertEquals(listOf("дом"), stand.addresses(1))
        stand.unbroken()
    }

    @Test
    fun `вернулись домой посреди эфира и Wi-Fi входит через домашний адрес`() {
        val stand = stand(TestUplink(CELLULAR, street), TestUplink(WIFI, never, TestPath(2), present = { it >= 10_000 }))
        stand.runUntil(10_500)
        assertEquals(listOf("улица", "дом"), stand.addresses(1))
        stand.runUntil(30_000)
        assertEquals(listOf("дом"), stand.addresses(1))
        stand.unbroken()
    }

    @Test
    fun `ушли из дома и эфир остаётся на сотовой`() {
        val stand = stand(TestUplink(CELLULAR, street), TestUplink(WIFI, never, TestPath(2), present = { it < 10_000 })).apply { runUntil(30_000) }
        assertEquals(emptyList(), stand.addresses(1))
        stand.unbroken()
    }

    @Test
    fun `домашний пропал и вернулся посреди эфира`() {
        val home = TestPath(2) { it !in 10_000 until 25_000 }
        val stand = stand(TestUplink(WIFI, street, home))
        stand.runUntil(12_000)
        assertTrue("улица" in stand.addresses(0))
        stand.runUntil(20_000)
        assertEquals(listOf("улица"), stand.addresses(0))
        stand.runUntil(40_000)
        assertEquals(listOf("дом"), stand.addresses(0))
        stand.unbroken()
    }

    @Test
    fun `домашний моргнул и линк не закрывается`() {
        val stand = stand(TestUplink(WIFI, street, TestPath(2) { it !in 10_000 until 12_000 })).apply { runUntil(30_000) }
        assertEquals(listOf("дом"), stand.addresses(0))
        stand.unbroken()
    }

    @Test
    fun `проверку прошёл а бондинг не принимает и внешний линк не трогаем`() {
        // ответил по TCP, а UDP режет брандмауэр
        val stand = object {
            val inner = stand(TestUplink(WIFI, street, null))
        }.inner
        stand.runUntil(1_000)
        stand.homeLinks.onHome(0, "192.168.31.133", 1_001_000_000_000L)
        stand.runUntil(2_000)
        assertEquals(listOf("улица", "дом"), stand.addresses(0))
        stand.runUntil(10_000)
        assertEquals(listOf("улица"), stand.addresses(0))
        stand.unbroken()
    }

    @Test
    fun `смена адреса не выглядит новыми придержанными пакетами`() {
        val stand = stand(TestUplink(WIFI, street, TestPath(2)))
        stand.runUntil(500)
        fun held() = stand.homeLinks.snapshot { id -> LinkInfo(id, WIFI, RegState.ACTIVE, true, 0, 0, 0, 0, held = if (id == 1) 34 else 0) }.single().held
        assertEquals(34, held())
        stand.runUntil(1_500)
        assertTrue(stand.snapshot().single().home)
        assertEquals(34, held())
    }

    @Test
    fun `для экрана и автобитрейта сеть одна даже пока адресов два`() {
        val stand = stand(TestUplink(WIFI, street, TestPath(2) { it !in 10_000 until 25_000 }))
        val seen = ArrayList<Pair<Int, Boolean>>()
        var alive = true
        while (stand.nowMs < 40_000) {
            stand.runUntil(stand.nowMs + 100)
            val link = stand.snapshot().single()
            if (seen.lastOrNull() != link.id to link.home) seen += link.id to link.home
            // с самого начала переезда и до конца хоть один из двух отвечает, кроме мига, когда домашний умер
            if (stand.nowMs in 1_000..9_900 || stand.nowMs > 26_000) alive = alive && link.alive
        }
        assertEquals(1, seen.map { it.first }.toSet().size, "номер сети менялся: $seen")
        assertEquals(listOf(false, true, false, true), seen.map { it.second })
        assertTrue(alive)
    }

    @Test
    fun `дома сервер ожил и эфир выходит сразу а не через полминуты`() {
        // роутер наружу не пускает, приёмник данных жив, а бондинг на компьютере лежал двенадцать секунд
        val stand = stand(TestUplink(WIFI, never, TestPath(2) { it !in 10_000 until 22_000 }, receiver = { true }))
        stand.runUntil(40_000)
        check(stand.backAfter(22_000), atMost = 3_000)
    }

    @Test
    fun `компьютер перезагрузился целиком и телефон находит его за три секунды`() {
        val stand = stand(TestUplink(WIFI, never, TestPath(2) { it !in 10_000 until 100_000 }))
        stand.runUntil(140_000)
        check(stand.backAfter(100_000), atMost = 3_000)
    }

    @Test
    fun `эфир идёт по сотовой и дома телефон не частит`() {
        val stand = stand(TestUplink(CELLULAR, street), TestUplink(WIFI, never, TestPath(2) { false }, receiver = { true })).apply { runUntil(60_000) }
        val calm = stand.homeOpened
        assertTrue(calm in 1..3, "за минуту $calm")
        stand.unbroken()
    }

    @Test
    fun `сотовая пропала посреди большой паузы и домашний пробуем сразу`() {
        val cellular = TestUplink(CELLULAR, street, present = { it < 20_000 })
        val stand = stand(cellular, TestUplink(WIFI, never, TestPath(2) { it >= 15_000 }, receiver = { true })).apply { runUntil(40_000) }
        check(stand.backAfter(20_000), atMost = 3_000)
    }
}
