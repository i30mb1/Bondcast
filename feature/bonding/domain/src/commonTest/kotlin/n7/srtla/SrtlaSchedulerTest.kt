package n7.srtla

import n7.srtla.protocol.GroupId
import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.protocol.SrtlaCodec
import n7.srtla.scheduler.SchedulerAction
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import n7.srtla.scheduler.WindowParams
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SrtlaSchedulerTest {

    private val senderId = GroupId.random(Random(42))
    private val t0 = 1_000_000_000_000L
    private val params = WindowParams.DEFAULT
    private val defWindow = params.windowDef * params.windowMult

    private fun newScheduler() = SrtlaScheduler(senderId, params)

    private fun List<SchedulerAction>.sends() = filterIsInstance<SchedulerAction.SendOnLink>()
    private fun List<SchedulerAction>.locals() = filterIsInstance<SchedulerAction.SendToLocal>()
    private fun SchedulerAction.SendOnLink.type() = SrtInspector.srtType(data, data.size)

    private fun SrtlaScheduler.bringUp(linkId: Int, transport: Transport, now: Long, first: Boolean) {
        onEvent(SchedulerEvent.LinkUp(linkId, transport), now)
        if (first) {
            val reg2 = TestPackets.reg2(TestPackets.receiverId(senderId))
            onEvent(SchedulerEvent.LinkPacket(linkId, reg2, reg2.size), now)
        }
        val reg3 = TestPackets.reg3()
        onEvent(SchedulerEvent.LinkPacket(linkId, reg3, reg3.size), now)
    }

    @Test
    fun firstLinkAsksThenSendsReg1ThenActivatesOnReg3() {
        val s = newScheduler()
        val up = s.onEvent(SchedulerEvent.LinkUp(1, Transport.WIFI), t0)
        assertEquals(1, up.sends().size)
        assertEquals(PacketType.SRTLA_REG2, up.sends().first().type())

        val noGroup = TestPackets.regNgp()
        val afterNoGroup = s.onEvent(SchedulerEvent.LinkPacket(1, noGroup, noGroup.size), t0)
        assertEquals(PacketType.SRTLA_REG1, afterNoGroup.sends().single().type())

        val reg2 = TestPackets.reg2(TestPackets.receiverId(senderId))
        val afterReg2 = s.onEvent(SchedulerEvent.LinkPacket(1, reg2, reg2.size), t0)
        assertEquals(PacketType.SRTLA_REG2, afterReg2.sends().first().type())
        assertFalse(s.isActive(1))

        val reg3 = TestPackets.reg3()
        s.onEvent(SchedulerEvent.LinkPacket(1, reg3, reg3.size), t0)
        assertTrue(s.isActive(1))
    }

    @Test
    fun secondLinkRegistersWithReg2() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        val up = s.onEvent(SchedulerEvent.LinkUp(2, Transport.CELLULAR), t0)
        assertEquals(PacketType.SRTLA_REG2, up.sends().first().type())
        val reg3 = TestPackets.reg3()
        s.onEvent(SchedulerEvent.LinkPacket(2, reg3, reg3.size), t0)
        assertTrue(s.isActive(2))
    }

    /** Иначе libsrt, уже соединившись, отвечает на него отказом, и сервер рвёт эфир. */
    @Test
    fun lateReplyToFirstHandshakeStepDoesNotReachLibsrt() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)
        fun handshake(step: Int) = ByteArray(64).also {
            TestPackets.putU16(it, 0, PacketType.SRT_HANDSHAKE)
            TestPackets.putU32(it, 36, step)
        }
        fun reply(link: Int, step: Int) = s.onEvent(SchedulerEvent.LinkPacket(link, handshake(step), 64), t0).locals().size

        assertEquals(2, s.onEvent(SchedulerEvent.LocalSrtPacket(handshake(1), 64), t0).sends().size)
        assertEquals(1, reply(link = 1, step = 1))
        s.onEvent(SchedulerEvent.LocalSrtPacket(handshake(-1), 64), t0)
        assertEquals(1, reply(link = 1, step = -1))
        assertEquals(0, reply(link = 2, step = 1))

        // новая попытка — новый первый шаг, его ответ нужен
        s.onEvent(SchedulerEvent.LocalSrtPacket(handshake(1), 64), t0)
        assertEquals(1, reply(link = 2, step = 1))
    }

    @Test
    fun dataBalancesAcrossLinks() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)

        val p1 = TestPackets.srtData(100)
        val p2 = TestPackets.srtData(101)
        assertEquals(1, s.onEvent(SchedulerEvent.LocalSrtPacket(p1, p1.size), t0).sends().size)
        s.onEvent(SchedulerEvent.LocalSrtPacket(p2, p2.size), t0)

        assertEquals(1, s.inFlightOf(1))
        assertEquals(1, s.inFlightOf(2))
    }

    @Test
    fun disabledLinkIsExcluded() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)
        s.setLinkEnabled(1, false)

        val p = TestPackets.srtData(200)
        s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0)

        assertEquals(0, s.inFlightOf(1))
        assertEquals(1, s.inFlightOf(2))
    }

    @Test
    fun srtlaAckDecrementsInFlight() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)

        val p = TestPackets.srtData(500)
        s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0)
        assertEquals(1, s.inFlightOf(1))

        val ack = TestPackets.srtlaAck(500)
        s.onEvent(SchedulerEvent.LinkPacket(1, ack, ack.size), t0)
        assertEquals(0, s.inFlightOf(1))
        assertEquals(defWindow + 1, s.windowOf(1))
    }

    @Test
    fun nakShrinksWindowAndForwards() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)

        val p = TestPackets.srtData(700)
        s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0)

        val nak = TestPackets.srtNakSingle(700)
        val out = s.onEvent(SchedulerEvent.LinkPacket(1, nak, nak.size), t0)
        assertEquals(defWindow - params.windowDecr, s.windowOf(1))
        assertEquals(1, out.locals().size)
    }

    @Test
    fun srtAckResyncsInFlight() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)

        for (sn in intArrayOf(10, 11, 12)) {
            val p = TestPackets.srtData(sn)
            s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0)
        }
        assertEquals(3, s.inFlightOf(1))

        val ack = TestPackets.srtAck(12)
        val out = s.onEvent(SchedulerEvent.LinkPacket(1, ack, ack.size), t0)
        assertEquals(1, s.inFlightOf(1))
        assertEquals(1, out.locals().size)
    }

    @Test
    fun keepaliveSentWhenIdle() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)

        val out = s.onEvent(SchedulerEvent.Tick(t0 + 1_500_000_000L), t0 + 1_500_000_000L)
        val keepalives = out.sends().filter { it.type() == PacketType.SRTLA_KEEPALIVE }
        assertEquals(2, keepalives.size)
        assertTrue(keepalives.all { it.data.size == 10 })
    }

    @Test
    fun timedOutLinkResendsReg2AndDropsActive() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        assertTrue(s.isActive(1))

        val late = t0 + 5_000_000_000L
        val out = s.onEvent(SchedulerEvent.Tick(late), late)
        assertEquals(PacketType.SRTLA_REG2, out.sends().first().type())
        assertFalse(s.isActive(1))
    }

    @Test
    fun timedOutLinkThrottlesReg2Resend() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)

        val late = t0 + 5_000_000_000L
        assertEquals(1, s.onEvent(SchedulerEvent.Tick(late), late).sends().size)

        // тики каждые 200мс не должны спамить REG2, пока не пройдёт reg2ResendNanos
        var now = late
        repeat(4) {
            now += 200_000_000L
            assertTrue(s.onEvent(SchedulerEvent.Tick(now), now).sends().isEmpty())
        }

        now = late + params.reg2ResendNanos + 1
        val resend = s.onEvent(SchedulerEvent.Tick(now), now).sends()
        assertEquals(1, resend.size)
        assertEquals(PacketType.SRTLA_REG2, resend.first().type())
    }

    /** Приёмник действий, у которого сокет одного линка отдаёт ошибку. */
    private class BrokenLinkSink(private val brokenId: Int) : SchedulerActionSink {
        val sent = mutableListOf<Int>()
        var locals = 0

        override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
            if (linkId == brokenId) return false
            sent += linkId
            return true
        }

        override fun sendToLocal(data: ByteArray, length: Int) {
            locals++
        }
    }

    @Test
    fun packetGoesToAnotherLinkWhenSocketFails() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)

        val sink = BrokenLinkSink(brokenId = 2)
        repeat(100) {
            val p = TestPackets.srtData(1_000 + it)
            s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0, sink)
        }

        assertEquals(List(100) { 1 }, sink.sent)
        assertEquals(0, s.inFlightOf(2))
    }

    @Test
    fun packetIsDroppedWhenAllSocketsFail() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)

        val p = TestPackets.srtData(1)
        s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0, BrokenLinkSink(brokenId = 1))
        assertEquals(0, s.inFlightOf(1))

        // сокет ожил — линк снова в деле
        assertEquals(1, s.onEvent(SchedulerEvent.LocalSrtPacket(p, p.size), t0).sends().size)
    }

    @Test
    fun nakCopyFromAnotherLinkIsIgnored() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)

        val nak = TestPackets.srtNakSingle(700).also { it[11] = 1 }
        assertEquals(1, s.onEvent(SchedulerEvent.LinkPacket(1, nak, nak.size), t0).locals().size)
        assertEquals(0, s.onEvent(SchedulerEvent.LinkPacket(2, nak, nak.size), t0).locals().size)

        // тот же пакет потерян снова: метка времени другая, переспрос настоящий
        val again = nak.copyOf().also { it[11] = 2 }
        assertEquals(1, s.onEvent(SchedulerEvent.LinkPacket(2, again, again.size), t0).locals().size)
    }

    private fun SrtlaScheduler.sendData(count: Int, firstSeq: Int, now: Long): List<Int> = (0 until count).flatMap { i ->
        val data = TestPackets.srtData(firstSeq + i)
        onEvent(SchedulerEvent.LocalSrtPacket(data, data.size), now).sends().map { it.linkId }
    }

    @Test
    fun stalledLinkGetsNoDataUntilItAnswers() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)
        val used = s.sendData(80, 0, t0)
        assertTrue(1 in used && 2 in used)

        // по линку 2 подтверждения идут, по линку 1 — только общий SRT ACK: вверх он не работает
        val later = t0 + params.stallMaxNanos + 1
        val ack = TestPackets.srtlaAck(79)
        s.onEvent(SchedulerEvent.LinkPacket(2, ack, ack.size), later)
        val srtAck = TestPackets.srtAck(1)
        s.onEvent(SchedulerEvent.LinkPacket(1, srtAck, srtAck.size), later)
        assertFalse(s.isAlive(1, later))
        assertTrue(s.isAlive(2, later))
        assertEquals(setOf(2), s.sendData(30, 100, later).toSet())

        // зависший линк проверяем на каждом тике, ответ возвращает его в работу
        val tick = s.onEvent(SchedulerEvent.Tick(later), later).sends()
        assertTrue(tick.any { it.linkId == 1 && it.type() == PacketType.SRTLA_KEEPALIVE })
        // keepalive, который сервер шлёт сам, ничего не говорит о пути вверх
        val own = TestPackets.keepalive()
        s.onEvent(SchedulerEvent.LinkPacket(1, own, own.size), later)
        assertFalse(s.isAlive(1, later))
        val echo = SrtlaCodec.keepalive(later)
        s.onEvent(SchedulerEvent.LinkPacket(1, echo, echo.size), later + 1)
        assertTrue(s.isAlive(1, later))
        assertTrue(1 in s.sendData(60, 200, later))
    }

    @Test
    fun rareBurstsAreNotAStall() {
        val s = newScheduler()
        s.bringUp(1, Transport.CELLULAR, t0, first = true)
        s.sendData(9, 0, t0)
        // девять пакетов сервер не подтверждает — ждёт десятый; через секунду пришёл новый залп
        val later = t0 + 1_000_000_000L
        s.sendData(15, 9, later)
        assertTrue(s.isAlive(1, later + 100_000_000L))
    }

    @Test
    fun allStalledLinksStillCarryData() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.sendData(40, 0, t0)
        val later = t0 + params.stallMaxNanos + 1
        assertFalse(s.isAlive(1, later))
        assertEquals(setOf(1), s.sendData(5, 40, later).toSet())
    }

    @Test
    fun lostReg3IsAskedAgain() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        s.bringUp(2, Transport.CELLULAR, t0, first = false)
        // обрыв линка 2: таймаут, регистрация заново
        var now = t0 + params.connTimeoutNanos + 1
        val srtAck = TestPackets.srtAck(1)
        s.onEvent(SchedulerEvent.LinkPacket(1, srtAck, srtAck.size), now)
        s.onEvent(SchedulerEvent.Tick(now), now)
        assertFalse(s.isAlive(2, now))

        // REG3 потерялся, но SRT ACK по линку уже идут: таймаута нет, а REG2 всё равно повторяем
        now += params.reg2ResendNanos + 1
        s.onEvent(SchedulerEvent.LinkPacket(2, srtAck, srtAck.size), now)
        val tick = s.onEvent(SchedulerEvent.Tick(now), now).sends()
        assertTrue(tick.any { it.linkId == 2 && it.type() == PacketType.SRTLA_REG2 })
    }

    @Test
    fun queueIsSeenPerLink() {
        val s = newScheduler()
        s.bringUp(1, Transport.WIFI, t0, first = true)
        var now = t0
        fun ackAfter(delayMs: Long) {
            val echo = SrtlaCodec.keepalive(now)
            now += delayMs * 1_000_000L
            s.onEvent(SchedulerEvent.LinkPacket(1, echo, echo.size), now)
        }
        repeat(10) { ackAfter(20) }
        assertEquals(0, s.queueMsOf(1, now))
        repeat(10) { ackAfter(220) }
        assertTrue(s.queueMsOf(1, now) in 150..200, "${s.queueMsOf(1, now)}")
    }
}
