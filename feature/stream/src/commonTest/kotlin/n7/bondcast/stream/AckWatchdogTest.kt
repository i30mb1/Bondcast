package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class AckWatchdogTest {

    private val time = TestTimeSource()

    /** Опрашивает сторожа раз в 200 мс, как контроллер. @return через сколько мс он сработал; null — не сработал. */
    private fun AckWatchdog.firesAt(durationMs: Long, stats: (Long) -> StreamStats): Long? {
        for (now in 0..durationMs step POLL_MS) {
            if (onStats(stats(now))) return now
            time += POLL_MS.milliseconds
        }
        return null
    }

    @Test
    fun `подтверждений нет и соединение мертво`() {
        assertEquals(10_000, watchdog().firesAt(60_000) { stats(acks = 0, rtt = 20_558) })
    }

    @Test
    fun `подтверждения пропали посреди эфира`() {
        val fired = watchdog().firesAt(60_000) { now -> stats(acks = minOf(now, 20_000) / 10, rtt = 60) }
        assertEquals(30_000, fired)
    }

    @Test
    fun `подтверждения с опозданием в сорок секунд это ещё эфир`() {
        // пачка раз в семь с половиной секунд: столько длилась самая долгая пауза, после которой эфир ожил
        assertNull(watchdog().firesAt(240_000) { now -> stats(acks = now / 7_500, rtt = 41_209) })
    }

    @Test
    fun `большой буфер на сервере держит соединение дольше`() {
        val patient = AckWatchdog(latencyMs = 8_000, time)
        assertEquals(16_600, patient.firesAt(60_000) { stats(acks = 5) })
    }

    @Test
    fun `нечего подтверждать пока ничего не отправлено`() {
        assertNull(watchdog().firesAt(60_000) { stats(acks = 5, buffer = 0) })
    }

    @Test
    fun `ложный ноль среди полных замеров не продлевает ожидание`() {
        for (acks in listOf(5L, null)) {
            val fired = watchdog().firesAt(60_000) { now ->
                stats(acks = acks, buffer = if (now % 1_000 in 400L..800L) 0 else 1_510)
            }
            assertEquals(10_000, fired, "acks=$acks")
        }
    }

    @Test
    fun `после долгого простоя отсчёт начинается с первой отправки`() {
        val fired = watchdog().firesAt(60_000) { now -> stats(acks = 5, buffer = if (now < 30_000) 0 else 1_510) }
        assertEquals(39_800, fired)
    }

    @Test
    fun `без счётчика обрыв виден по застывшему RTT и полному буферу`() {
        assertEquals(10_000, watchdog().firesAt(60_000) { stats(acks = null, rtt = 20_558, buffer = 1_510) })
    }

    @Test
    fun `без счётчика ровная сеть не похожа на обрыв`() {
        assertNull(watchdog().firesAt(60_000) { stats(acks = null, rtt = 40, buffer = 45) })
    }

    @Test
    fun `без счётчика прогулка с RTT до сорока секунд не рвётся`() {
        // файл эфира 19.12.2026 с 18:55:50, RTT раз в секунду; буфер всё это время полный, эфир выжил
        assertNull(
            watchdog().firesAt(WALK_RTT.size * 1_000L - 1) { now ->
                stats(acks = null, rtt = WALK_RTT[(now / 1_000).toInt()], buffer = 1_510)
            },
        )
    }

    private fun watchdog() = AckWatchdog(latencyMs = 1_000, time)

    private fun stats(acks: Long?, rtt: Int = 60, buffer: Int = 1_510) = StreamStats(
        sendRateKbps = 1_000,
        rttMs = rtt,
        pktLossTotal = 0,
        pktRetransTotal = 0,
        pktDropTotal = 0,
        sndBufferMs = buffer,
        bandwidthKbps = 5_000,
        deliveredBytesTotal = 0,
        encoderLagMs = 0,
        acksTotal = acks?.toInt(),
    )

    private companion object {
        const val POLL_MS = 200L
        val WALK_RTT = listOf(
            31_206, 31_469, 32_379, 32_612, 32_612, 32_612, 32_612, 32_612, 32_612, 32_612,
            34_631, 34_631, 35_611, 35_611, 36_716, 36_716, 37_943, 41_209, 41_209, 40_036,
        )
    }
}
