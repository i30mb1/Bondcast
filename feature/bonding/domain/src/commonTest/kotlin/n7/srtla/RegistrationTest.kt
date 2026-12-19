package n7.srtla

import n7.srtla.scheduler.Transport.CELLULAR
import n7.srtla.scheduler.Transport.WIFI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Сколько проходит от кнопки до соединения. Сети и сбои — из прогулки 19.12.2026. */
class RegistrationTest {

    private fun check(waitedMs: Int, atMost: Int) = assertTrue(waitedMs <= atMost, "ждали $waitedMs мс, а можно $atMost")

    @Test
    fun `обе сети хорошие и группа одна`() {
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, 30), TestNet(WIFI, 5)))
        check(stand.untilLive(), atMost = 100)
        stand.runUntil(10_000)
        assertEquals(1, stand.groupsMade)
        assertEquals(0, stand.refusals)
        assertTrue(stand.isActive(0) && stand.isActive(1))
    }

    @Test
    fun `сотовая молчит и эфир выходит через Wi-Fi сразу`() {
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, { 30 }, dead = { true }), TestNet(WIFI, 15)))
        check(stand.untilLive(), atMost = 200)
    }

    @Test
    fun `подключён Wi-Fi без интернета и эфир выходит через сотовую сразу`() {
        val stand = RegistrationStand(listOf(TestNet(WIFI, { 5 }, dead = { true }), TestNet(CELLULAR, 30)))
        check(stand.untilLive(), atMost = 300)
    }

    @Test
    fun `медленная сотовая не задерживает Wi-Fi и вступает в ту же группу`() {
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, 1_700), TestNet(WIFI, 15)))
        check(stand.untilLive(), atMost = 200)
        stand.runUntil(12_000)
        assertTrue(stand.isActive(0))
        assertEquals(1, stand.groupsMade)
        assertEquals(0, stand.refusals)
    }

    @Test
    fun `одна сеть с ответом через три секунды`() {
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, 1_500)))
        // регистрация и два круга рукопожатия — меньше не бывает
        check(stand.untilLive(), atMost = 9_700)
        assertEquals(1, stand.groupsMade)
    }

    @Test
    fun `обе сети медленные и проигравшая меняет адрес а не ждёт смерти лишней группы`() {
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, 1_000), TestNet(CELLULAR, 700)))
        check(stand.untilLive(), atMost = 6_000)
        stand.runUntil(9_000)
        assertTrue(stand.isActive(0) && stand.isActive(1))
        assertEquals(0, stand.refusals)
    }

    @Test
    fun `после обрыва старые оклики из очереди модема не рушат новую группу`() {
        for (outage in listOf(20_000, 80_000)) {
            val back = 10_000 + outage
            val stand = RegistrationStand(listOf(TestNet(CELLULAR, { 40 }, dead = { it in 10_000 until back }, keepsQueue = true)))
            stand.untilLive()
            stand.runUntil(16_000)
            stand.redial()
            stand.runUntil(back)
            check(stand.untilLive(), atMost = 900)
            stand.runUntil(back + 20_000)
            assertTrue(stand.groupsMade <= 2, "групп ${stand.groupsMade}")
            assertEquals(0, stand.refusals)
            assertTrue(stand.isActive(0))
        }
    }

    @Test
    fun `мёртвая сеть не копит сотню окликов`() {
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, { 40 }, dead = { it in 10_000 until 90_000 }, keepsQueue = true)))
        stand.untilLive()
        stand.runUntil(100_000)
        assertTrue(stand.noGroupAnswers <= 50, "${stand.noGroupAnswers}")
    }

    @Test
    fun `ответ на регистрацию пришёл позже таймаута и всё равно годится`() {
        // 15 52 05 — сервер завёл группу, а ответ шёл дольше четырёх секунд, и клиент его выбросил
        val stand = RegistrationStand(listOf(TestNet(CELLULAR, 2_300)), handshakeMs = 20_000)
        check(stand.untilLive(), atMost = 14_500)
        assertEquals(1, stand.groupsMade)
    }

    @Test
    fun `сервер забыл группу после отказа и клиент узнаёт об этом без таймаута`() {
        val stand = RegistrationStand(listOf(TestNet(WIFI, 10)))
        stand.untilLive()
        stand.runUntil(5_000)
        stand.refuse()
        stand.runUntil(5_200)
        stand.redial()
        check(stand.untilLive(), atMost = 300)
    }
}
