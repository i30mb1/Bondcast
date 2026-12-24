package n7.bondcast.memes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import n7.bondcast.settings.MemePlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MemeQueueTest {

    /** Пишет, что и когда играло. */
    private inner class FakePlayer(private val test: TestScope) : MemePlayer {
        val log = ArrayList<String>()
        var open = 0
        var behave: suspend (Meme) -> Unit = { delay(it.durationMs) }
        var heard = MemeTimings()

        override fun keepReady(on: Boolean) = Unit

        override fun place(at: MemePlace) = Unit

        override suspend fun firstFrame(meme: Meme): ByteArray? = null

        override fun prepare(meme: Meme): PreparedMeme {
            open++
            return object : PreparedMeme {
                override val timings get() = heard
                override suspend fun play(volume: Float) {
                    log += "${meme.reward}@${test.currentTime}"
                    try {
                        behave(meme)
                    } catch (e: CancellationException) {
                        log += "${meme.reward}!${test.currentTime}"
                        throw e
                    }
                }

                override fun close() {
                    open--
                }
            }
        }
    }

    private class Rig(val test: TestScope, val scope: CoroutineScope, val player: FakePlayer, val queue: MemeQueue, val fates: List<String>) {
        val log get() = player.log
        val state get() = queue.state.value
        private var number = 0

        fun order(reward: String, durationMs: Long = 1_000, id: String = "o${number++}", ageMs: Long = 0, meme: Meme? = meme(reward, durationMs)) =
            queue.order(RewardOrder(id, reward, "Мем $reward", "Вася", 1_000, 1_000 + ageMs, 2_000), meme)

        fun after(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }
    }

    private fun queueTest(air: AirState = AirState.LIVE, block: suspend Rig.() -> Unit) = runTest {
        val scope = ownScope()
        val player = FakePlayer(this)
        val fates = ArrayList<String>()
        val queue = MemeQueue(scope, player, { 1f }, testScheduler.timeSource) { order, fate -> fates += "${order.id} $fate" }
        queue.air(air)
        Rig(this, scope, player, queue, fates).block()
        scope.cancel()
    }

    @Test
    fun `по одному с паузой`() = queueTest {
        order("a")
        order("b")
        assertEquals(1, state.waiting)
        after(0)
        assertEquals(MemeOnAir("Мем a", "Вася", hasSound = true), state.playing)
        after(1_100)
        assertNull(state.playing)
        after(5_000)
        assertEquals(listOf("a@0", "b@1300"), log)
        assertEquals(0, player.open)
        assertEquals(QueueState(), state)
    }

    @Test
    fun `повтор заказа и старый заказ не играют`() = queueTest {
        order("a", id = "x")
        order("a", id = "x")
        order("b", ageMs = 120_001)
        order("c", ageMs = 120_000)
        order("d", meme = null)
        after(10_000)
        assertEquals(listOf("a@0", "c@1300"), log)
        assertEquals(0, state.dropped)
    }

    @Test
    fun `помним последние пятьсот заказов`() = queueTest(AirState.OFF) {
        repeat(501) { order("z", id = "id$it") }
        queue.air(AirState.LIVE)
        order("a", id = "id1")
        order("b", id = "id0")
        after(1_000)
        assertEquals(listOf("b@0"), log)
    }

    @Test
    fun `в очереди не больше двух минут звучания`() = queueTest {
        order("a", 10_000)
        repeat(8) { order("b$it", 15_000) }
        order("лишний", 15_000)
        order("и этот", 1)
        assertEquals(8, state.waiting)
        assertEquals(2, state.dropped)
        // новый эфир — новый счёт
        queue.air(AirState.OFF)
        assertEquals(2, state.dropped)
        queue.air(AirState.LIVE)
        assertEquals(0, state.dropped)
    }

    @Test
    fun `переподключение дождались`() = queueTest(AirState.WAITING) {
        order("a")
        after(59_999)
        assertEquals(emptyList(), log)
        queue.air(AirState.LIVE)
        after(100)
        assertEquals(listOf("a@59999"), log)
        assertEquals(0, state.dropped)
    }

    @Test
    fun `эфир не вернулся за минуту — каждый заказ ждёт свою`() = queueTest(AirState.WAITING) {
        order("a")
        after(30_000)
        order("b")
        after(30_000)
        assertEquals(1 to 1, state.waiting to state.dropped)
        after(29_999)
        assertEquals(1, state.waiting)
        after(1)
        assertEquals(0 to 2, state.waiting to state.dropped)
        queue.air(AirState.LIVE)
        after(1_000)
        assertEquals(emptyList(), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `камеры в эфире нет — играют только мемы со звуком`() = queueTest(AirState.NO_PICTURE) {
        order("немой", meme = meme("немой", sound = null), id = "n")
        order("a", id = "a")
        after(5_000)
        assertEquals(listOf("a@0"), log)
        assertEquals(1, state.waiting)
        // картинка вернулась
        queue.air(AirState.LIVE)
        after(5_000)
        assertEquals(listOf("a@0", "немой@5000"), log)
    }

    @Test
    fun `камера не вернулась за минуту — немой мем отбрасываем и баллы вернутся`() = queueTest {
        order("a", 10_000, id = "a")
        order("немой", meme = meme("немой", sound = null), id = "n")
        queue.air(AirState.NO_PICTURE)
        // обрыв посреди ожидания счёт не начинает заново
        after(30_000)
        queue.air(AirState.WAITING)
        after(29_999)
        assertEquals(1, state.waiting)
        after(1)
        assertEquals(0 to 1, state.waiting to state.dropped)
        assertEquals(listOf("a STARTED", "a PLAYED", "n NO_AIR"), fates)
        assertEquals(0, player.open)
    }

    @Test
    fun `ожидание очереди в минуту не засчитывается`() = queueTest {
        order("a", 15_000)
        order("b", 15_000)
        after(10_000)
        queue.air(AirState.WAITING)
        // играющий доигрывает: из динамика он уже звучит
        after(59_000)
        assertEquals(listOf("a@0"), log)
        assertEquals(1, state.waiting)
        after(1_000)
        assertEquals(1, state.dropped)
    }

    @Test
    fun `завис — через три секунды после конца идёт следующий`() = queueTest {
        player.behave = { if (it.reward == "a") withContext(NonCancellable) { awaitCancellation() } else delay(it.durationMs) }
        order("a")
        order("b")
        after(10_000)
        assertEquals(listOf("a@0", "b@4300"), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `сломанный мем не держит очередь`() = queueTest {
        player.behave = { if (it.reward == "a") error("битый") else delay(it.durationMs) }
        order("a")
        order("b")
        after(5_000)
        assertEquals(listOf("a@0", "b@300"), log)
    }

    @Test
    fun `стоп обрывает и чистит очередь а следующий заказ играет сразу`() = queueTest {
        order("a")
        order("b")
        after(500)
        queue.stop()
        assertEquals(QueueState(), state)
        order("c")
        after(100)
        assertEquals("Мем c", state.playing?.title)
        after(5_000)
        assertEquals(listOf("a@0", "a!500", "c@500"), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `стоп в тот же миг что и заказ ничего не оставляет`() = queueTest {
        order("a")
        order("b")
        queue.stop()
        after(5_000)
        assertEquals(0, player.open)
        assertEquals(QueueState(), state)
    }

    @Test
    fun `эфир кончился — тишина`() = queueTest {
        order("a")
        order("b")
        after(500)
        queue.air(AirState.OFF)
        order("c")
        after(5_000)
        assertEquals(listOf("a@0", "a!500"), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `вне эфира играет только проба и новая сменяет прежнюю`() = queueTest(AirState.OFF) {
        order("a")
        queue.probe(meme("p"))
        after(500)
        assertEquals(MemeOnAir("Мем p", "", hasSound = true), state.playing)
        queue.probe(meme("q"))
        after(5_000)
        assertEquals(listOf("p@0", "p!500", "q@500"), log)
    }

    @Test
    fun `в эфире проба идёт следующей`() = queueTest {
        order("a")
        order("b")
        queue.probe(meme("p"))
        after(10_000)
        assertEquals(listOf("a@0", "p@1300", "b@2600"), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `у каждого заказа своя судьба а у пробы её нет`() = queueTest {
        player.behave = { if (it.reward == "битый") error("битый") else delay(it.durationMs) }
        order("нет", meme = null, id = "нет")
        order("старый", ageMs = 120_001, id = "старый")
        order("a", id = "a")
        order("a", id = "a")
        order("битый", id = "битый")
        queue.probe(meme("p"))
        after(10_000)
        assertEquals(listOf("нет NO_MEME", "старый TOO_OLD", "a STARTED", "a PLAYED", "битый STARTED", "битый FAILED"), fates)
    }

    @Test
    fun `сломался на полпути — зритель уже получил своё`() = queueTest {
        player.behave = { error("битый") }
        player.heard = MemeTimings(soundMs = 40)
        order("a", id = "a")
        after(1_000)
        assertEquals(listOf("a STARTED", "a PLAYED"), fates)
    }

    @Test
    fun `пропуск обрывает только играющий мем`() = queueTest {
        order("a", id = "a")
        order("b", id = "b")
        after(500)
        queue.skip()
        after(100)
        assertEquals(1, state.waiting)
        after(5_000)
        assertEquals(listOf("a STARTED", "a STOPPED", "b STARTED", "b PLAYED"), fates)
        assertEquals(0, player.open)
        queue.skip()
        order("c", id = "c")
        after(5_000)
        assertEquals("c PLAYED", fates.last())
    }

    @Test
    fun `стоп и конец эфира говорят об оставшихся разное`() = queueTest {
        order("a", id = "a")
        order("b", id = "b")
        after(100)
        queue.stop()
        after(100)
        assertEquals(listOf("a STARTED", "b STOPPED", "a STOPPED"), fates)
        order("c", id = "c")
        order("d", id = "d")
        after(100)
        queue.air(AirState.OFF)
        order("e", id = "e")
        after(100)
        assertEquals(listOf("c STARTED", "d NO_AIR", "e NO_AIR", "c STOPPED"), fates.drop(3))
    }

    @Test
    fun `не дождался эфира и не влез в очередь`() = queueTest(AirState.WAITING) {
        order("a", id = "a")
        repeat(8) { order("b", 15_000, id = "b$it") }
        assertEquals(listOf("b7 QUEUE_FULL"), fates)
        after(60_000)
        assertEquals(listOf("a NO_AIR") + List(7) { "b$it NO_AIR" }, fates.drop(1))
    }

    @Test
    fun `снятый заказ не играет и вернувшись а начавшийся не снять`() = queueTest {
        order("a", id = "a")
        order("b", id = "b")
        order("c", id = "c")
        assertEquals(true, queue.withdraw("b"))
        assertEquals(1, state.waiting)
        order("b", id = "b")
        assertEquals(true, queue.withdraw("ещё не пришёл"))
        order("d", id = "ещё не пришёл")
        assertEquals(false, queue.withdraw("a"))
        after(10_000)
        assertEquals(listOf("a@0", "c@1300"), log)
        assertEquals(false, queue.withdraw("c"))
        assertEquals(0, player.open)
        assertEquals(listOf("a STARTED", "a PLAYED", "c STARTED", "c PLAYED"), fates)
    }

    @Test
    fun `сколько ни жми пробу в эфире ждёт одна`() = queueTest {
        order("a")
        order("b")
        repeat(20) { queue.probe(meme("p$it")) }
        // память под кадры — у играющего, пробы и следующего заказа
        assertEquals(3, player.open)
        assertEquals(2, state.waiting)
        after(10_000)
        assertEquals(listOf("a@0", "p19@1300", "b@2600"), log)
        assertEquals(0, player.open)
    }
}
