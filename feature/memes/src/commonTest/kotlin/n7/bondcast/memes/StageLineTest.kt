package n7.bondcast.memes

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

/** Мемы в одной очереди с теми, кто важнее их. */
class StageLineTest {

    private val log = ArrayList<String>()

    private inner class Important(private val test: TestScope, private val line: StageLine) : StageSource {
        val waiting = ArrayList<String>()
        val left = ArrayList<String>()
        var lastsMs = 1_000L
        var behave: suspend () -> Unit = { delay(1_000) }

        init {
            line.join(this, isFirst = true)
        }

        fun add(name: String) {
            waiting += name
            line.next()
        }

        override fun take(): StageTurn? = waiting.takeIf { line.air != AirState.WAITING }?.removeFirstOrNull()?.let { name ->
            object : StageTurn {
                override val durationMs get() = lastsMs
                override fun started() {
                    log += "$name@${test.currentTime}"
                }

                override suspend fun play() = behave()
                override fun ended(end: TurnEnd) {
                    log += "$name $end@${test.currentTime}"
                }
            }
        }

        override fun airChanged(previous: AirState, unseenMs: Long) {
            if (line.air != AirState.OFF) return
            line.stop(this)
            clear()
        }

        override fun clear() {
            left += waiting
            waiting.clear()
        }
    }

    private inner class MemesOnStage(private val test: TestScope) : MemePlayer {
        override fun keepReady(on: Boolean) = Unit
        override fun place(at: MemePlace) = Unit
        override suspend fun firstFrame(meme: Meme): ByteArray? = null
        override fun prepare(meme: Meme) = object : PreparedMeme {
            override val timings = MemeTimings()
            override fun close() = Unit
            override suspend fun play(volume: Float) {
                log += "${meme.reward}@${test.currentTime}"
                delay(meme.durationMs)
            }
        }
    }

    private class Rig(val test: TestScope, val important: Important, val memes: MemeQueue, val fates: List<String>) {

        fun meme(id: String) {
            memes.order(RewardOrder(id, id, id, "Вася", 1_000, 1_000, 1_000), Meme(id, id, 1_000, 0f, MemeFile("a".repeat(64), 1), null))
        }

        fun after(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }
    }

    private fun lineTest(block: Rig.() -> Unit) = runTest {
        val scope = ownScope()
        val line = StageLine(scope)
        val fates = ArrayList<String>()
        val memes = MemeQueue(line, MemesOnStage(this), { 1f }, testScheduler.timeSource) { order, fate -> fates += "${order.id} $fate" }
        memes.air(AirState.LIVE)
        Rig(this, Important(this, line), memes, fates).block()
        scope.cancel()
    }

    @Test
    fun `важный ждёт конца мема и идёт вперёд остальных мемов`() = lineTest {
        meme("a")
        meme("b")
        after(500)
        important.add("x")
        important.add("y")
        after(10_000)
        assertEquals(listOf("a@0", "x@1300", "x Done@2300", "y@2600", "y Done@3600", "b@3900"), log)
    }

    @Test
    fun `мемы замолчали - важный продолжает`() = lineTest {
        important.add("x")
        meme("a")
        after(500)
        memes.stop()
        memes.skip()
        assertEquals(QueueState(), memes.state.value)
        after(5_000)
        assertEquals(listOf("x@0", "x Done@1000"), log)
        // и обратно: оборванный мем уступает место сразу
        meme("b")
        after(500)
        important.add("y")
        memes.stop()
        after(5_000)
        assertEquals(listOf("b@5500", "y@6000", "y Done@7000"), log.drop(2))
    }

    @Test
    fun `общий стоп обрывает любого и забывает всех`() = lineTest {
        important.add("x")
        important.add("y")
        meme("a")
        after(500)
        memes.stopAll()
        after(5_000)
        assertEquals(listOf("x@0", "x Stopped@500"), log)
        assertEquals(listOf("y"), important.left)
        assertEquals(QueueState(), memes.state.value)
        meme("b")
        after(100)
        assertEquals("b@5500", log.last())
    }

    @Test
    fun `эфир кончился при важном на сцене - заказ за ним не начался`() = lineTest {
        important.add("x")
        meme("a")
        after(500)
        memes.air(AirState.OFF)
        after(5_000)
        assertEquals(listOf("x@0", "x Stopped@500"), log)
        assertEquals(listOf("a NO_AIR"), fates)
    }

    @Test
    fun `связь вернулась - первым идёт важный хотя мем ждал дольше`() = lineTest {
        memes.air(AirState.WAITING)
        meme("a")
        important.add("x")
        after(1_000)
        memes.air(AirState.LIVE)
        after(5_000)
        assertEquals(listOf("x@1000", "x Done@2000", "a@2300"), log)
    }

    @Test
    fun `срок вырос по ходу - не завис пока не выйдет новый`() = lineTest {
        important.behave = {
            delay(1_000)
            important.lastsMs = 20_000
            delay(19_000)
        }
        important.add("x")
        after(20_000)
        assertEquals(listOf("x@0", "x Done@20000"), log)
        important.lastsMs = 1_000
        important.behave = {
            delay(1_000)
            important.lastsMs = 6_000
            awaitCancellation()
        }
        important.add("y")
        after(15_000)
        assertEquals(listOf("y@20300", "y Hung@29300"), log.drop(2))
    }

    @Test
    fun `важный завис или сломался - мемы идут дальше`() = lineTest {
        important.behave = { withContext(NonCancellable) { awaitCancellation() } }
        important.add("x")
        meme("a")
        after(6_000)
        assertEquals(listOf("x@0", "x Hung@4000", "a@4300"), log)
        important.behave = { error("нет") }
        important.add("y")
        after(5_000)
        assertEquals("y@6000", log[3])
        assertEquals(true, log[4].startsWith("y Failed"))
    }
}
