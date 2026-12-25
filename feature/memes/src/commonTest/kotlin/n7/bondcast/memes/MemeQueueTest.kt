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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
                private var isClosed = false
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
                    if (!isClosed) open--
                    isClosed = true
                }
            }
        }
    }

    /** Сообщение зрителя: пишет, когда голос начали готовить, когда читали и чем кончилось. */
    private class FakeMessage(private val test: TestScope, private val log: MutableList<String>, private val name: String, private val ms: Long) : ViewerMessage {
        override var durationMs = ms
        override var isDelivered = false
        var isReady = false
        var isClosed = false
        var fails = false

        override fun prepare() {
            isReady = true
        }

        override suspend fun play(volume: Float, withCard: Boolean, withChime: Boolean) {
            log += "$name@${test.currentTime}" + (if (withChime) " перезвон" else "") + if (withCard) " карточка" else ""
            if (fails) error("нет голоса")
            isDelivered = true
            try {
                delay(ms)
            } catch (e: CancellationException) {
                log += "$name!${test.currentTime}"
                throw e
            }
        }

        override fun close() {
            isClosed = true
        }
    }

    private class Rig(val test: TestScope, val scope: CoroutineScope, val player: FakePlayer, val queue: MemeQueue, val fates: List<String>) {
        val log get() = player.log
        val state get() = queue.state.value
        private var number = 0

        fun order(reward: String, durationMs: Long = 1_000, id: String = "o${number++}", ageMs: Long = 0, meme: Meme? = meme(reward, durationMs), message: ViewerMessage? = null) =
            queue.order(RewardOrder(id, reward, "Мем $reward", "Вася", 1_000, 1_000 + ageMs, 2_000), meme, message)

        fun message(name: String, ms: Long = 2_000) = FakeMessage(test, log, name, ms)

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
        order("немой", meme = meme("немой", sound = null, frames = MemeFile("b".repeat(64), 1)), id = "n")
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
        order("немой", meme = meme("немой", sound = null, frames = MemeFile("b".repeat(64), 1)), id = "n")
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

    private fun onlySpeech(reward: String) = meme(reward, 0, sound = null).copy(speak = true)

    @Test
    fun `сначала мем потом сообщение а без файла перезвон`() = queueTest {
        val messages = listOf(message("va"), message("vb"))
        order("a", id = "a", message = messages[0])
        order("b", id = "b", meme = onlySpeech("b"), message = messages[1])
        after(0)
        assertEquals(MemeOnAir("Мем a", "Вася", hasSound = true), state.playing)
        after(10_000)
        assertEquals(listOf("a@0", "va@1000 карточка", "vb@3300 перезвон карточка"), log)
        assertEquals(listOf("a STARTED", "a PLAYED", "b STARTED", "b PLAYED"), fates)
        assertTrue(messages.all { it.isClosed })
        assertEquals(0, player.open)
    }

    @Test
    fun `читать нечего — мем играет а без мема заказ не показан`() = queueTest {
        order("a", id = "a", meme = meme("a").copy(speak = true))
        order("b", id = "b", meme = onlySpeech("b"))
        after(10_000)
        assertEquals(listOf("a@0"), log)
        assertEquals(listOf("a STARTED", "b FAILED", "a PLAYED"), fates.sortedBy { it == "a PLAYED" })
    }

    @Test
    fun `голос готовят играющему и следующему`() = queueTest {
        val messages = List(3) { message("v$it") }
        messages.forEachIndexed { at, message -> order("m$at", meme = onlySpeech("m$at"), message = message) }
        after(0)
        assertEquals(listOf(true, true, false), messages.map { it.isReady })
        after(2_400)
        assertEquals(listOf(true, true, true), messages.map { it.isReady })
    }

    @Test
    fun `пока связи нет голос не готовят а картинки нет — читают без карточки`() = queueTest(AirState.WAITING) {
        val message = message("v")
        order("a", meme = onlySpeech("a"), message = message)
        after(1_000)
        assertFalse(message.isReady)
        queue.air(AirState.NO_PICTURE)
        after(1_000)
        assertEquals(listOf("v@1000 перезвон"), log)
    }

    @Test
    fun `речь обрывают и пропустить и стоп`() = queueTest {
        val messages = List(4) { message("v$it") }
        messages.forEachIndexed { at, message -> order("m$at", id = "$at", meme = onlySpeech("m$at"), message = message) }
        after(500)
        queue.skip()
        after(1_000)
        queue.stop()
        after(10_000)
        assertEquals(listOf("v0@0 перезвон карточка", "v0!500", "v1@800 перезвон карточка", "v1!1500"), log)
        assertEquals(List(4) { "$it STOPPED" }, fates.filter { "STOPPED" in it }.sorted())
        assertTrue(messages.all { it.isClosed })
    }

    @Test
    fun `длина речи считается и в пределе очереди и в ожидании зависшего`() = queueTest {
        order("a", id = "a", meme = onlySpeech("a"), message = message("va", 15_000))
        repeat(9) { order("b$it", id = "b$it", meme = onlySpeech("b$it"), message = message("v$it", 15_000)) }
        assertEquals(8 to 1, state.waiting to state.dropped)
        queue.withdraw("b0")
        val slow = message("долгий", 60_000).also { it.durationMs = 5_000 }
        queue.stop()
        order("c", id = "c", meme = onlySpeech("c"), message = slow)
        after(20_000)
        assertEquals("c PLAYED", fates.last())
        assertTrue(slow.isClosed)
    }

    @Test
    fun `сломалось одно — зритель получает другое`() = queueTest {
        player.behave = { error("мем сломан") }
        order("a", id = "a", message = message("v"))
        after(5_000)
        assertEquals(listOf("a@0", "v@0 перезвон карточка"), log)
        assertEquals("a PLAYED", fates.last())
        order("b", id = "b", meme = onlySpeech("b"), message = message("немой").also { it.fails = true })
        after(5_000)
        assertEquals("b FAILED", fates.last())
        assertEquals(0, player.open)
    }

    @Test
    fun `связь оборвалась посреди мема — сообщение дождалось её и мем второй раз не играет`() = queueTest {
        val message = message("v")
        order("a", 5_000, id = "a", message = message)
        order("b", id = "b")
        after(3_000)
        queue.air(AirState.WAITING)
        after(20_000)
        assertEquals(listOf("a@0"), log)
        assertNull(state.playing)
        assertEquals(2, state.waiting)
        assertFalse(message.isClosed)
        assertEquals(false, "a PLAYED" in fates)
        queue.air(AirState.LIVE)
        after(10_000)
        assertEquals(listOf("a@0", "v@23000 перезвон карточка", "b@25300"), log)
        assertEquals("a PLAYED", fates.last { it.startsWith("a") })
        assertTrue(message.isClosed)
        assertEquals(0, player.open)
    }

    @Test
    fun `связь к сообщению не вернулась — заказ не показан а снять его ещё можно`() = queueTest {
        val messages = List(2) { message("v$it") }
        order("a", id = "a", message = messages[0])
        after(500)
        queue.air(AirState.WAITING)
        after(60_600)
        assertEquals("a NO_AIR", fates.last())
        assertEquals(0 to 1, state.waiting to state.dropped)
        queue.air(AirState.LIVE)
        order("b", id = "b", message = messages[1])
        after(500)
        queue.air(AirState.WAITING)
        after(1_000)
        assertEquals(true, queue.withdraw("b"))
        queue.air(AirState.LIVE)
        after(5_000)
        assertEquals(listOf("a", "b"), log.map { it.substringBefore("@") })
        assertTrue(messages.all { it.isClosed })
        assertEquals(0, player.open)
    }

    @Test
    fun `кадры мема не распаковываются пока читают сообщение`() = queueTest {
        order("a", message = message("v", 15_000))
        after(500)
        assertEquals(1, player.open)
        after(1_000)
        assertEquals(listOf("a@0", "v@1000 карточка"), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `камеры нет — немой мем не держит сообщение`() = queueTest(AirState.NO_PICTURE) {
        order("немой", 10_000, meme = meme("немой", 10_000, sound = null, frames = MemeFile("b".repeat(64), 1)), message = message("v"))
        order("a", message = message("va"))
        after(10_000)
        assertEquals(listOf("v@0 перезвон", "a@2300", "va@3300"), log)
        assertEquals(0, player.open)
    }

    @Test
    fun `камеры нет — эффект на лицах сообщение не держит а с камерой играет до него`() = queueTest(AirState.NO_PICTURE) {
        val onFace = meme("лицо", 1_000).copy(face = FaceMeme("vomit", everyone = true))
        order("лицо", meme = onFace, message = message("v1"))
        after(5_000)
        assertEquals(listOf("v1@0 перезвон"), log)
        queue.air(AirState.LIVE)
        order("лицо", meme = onFace, message = message("v2"))
        after(5_000)
        assertEquals(listOf("лицо@5000", "v2@6000 карточка"), log.drop(1))
    }

    private fun onFace(reward: String) = meme(reward).copy(face = FaceMeme("vomit", everyone = true))

    @Test
    fun `маска не показалась — сообщение читаем а заказ не засчитан`() = queueTest {
        player.behave = { error("лица нет") }
        val message = message("v")
        order("a", id = "a", meme = onFace("a"), message = message)
        after(5_000)
        assertEquals(listOf("a@0", "v@0 перезвон карточка"), log)
        assertTrue(message.isDelivered)
        assertEquals(listOf("a STARTED", "a FAILED"), fates)
        assertEquals(0, player.open)
    }

    @Test
    fun `маска показалась — заказ засчитан чем бы ни кончилось остальное`() = queueTest {
        player.heard = MemeTimings(pictureMs = 40)
        order("a", id = "a", meme = onFace("a"), message = message("va"))
        after(5_000)
        order("b", id = "b", meme = onFace("b"), message = message("vb").also { it.fails = true })
        after(5_000)
        player.behave = { error("сломалась на полпути") }
        order("c", id = "c", meme = onFace("c"), message = message("vc").also { it.fails = true })
        after(5_000)
        assertEquals(listOf("a PLAYED", "b PLAYED", "c PLAYED"), fates.filter { "STARTED" !in it })
    }

    @Test
    fun `маска без сообщения — как прежде`() = queueTest {
        order("a", id = "a", meme = onFace("a"))
        after(5_000)
        player.behave = { error("лица нет") }
        order("b", id = "b", meme = onFace("b"))
        after(5_000)
        assertEquals(listOf("a PLAYED", "b FAILED"), fates.filter { "STARTED" !in it })
    }

    @Test
    fun `камеры нет — маске негде показаться и заказ не засчитан а мем со звуком засчитан`() = queueTest(AirState.NO_PICTURE) {
        order("a", id = "a", meme = onFace("a"), message = message("va"))
        order("b", id = "b", message = message("vb"))
        order("немой", id = "n", meme = meme("немой", sound = null, frames = MemeFile("b".repeat(64), 1)), message = message("vn"))
        after(10_000)
        assertEquals(listOf("va@0 перезвон", "b@2300", "vb@3300", "vn@5600 перезвон"), log)
        assertEquals(listOf("a FAILED", "b PLAYED", "n PLAYED"), fates.filter { "STARTED" !in it })
    }

    @Test
    fun `речь оборвали — без маски заказ не засчитан а после неё решает стоп`() = queueTest {
        player.behave = { if (it.reward == "a") error("лица нет") else delay(it.durationMs) }
        order("a", id = "a", meme = onFace("a"), message = message("va"))
        after(500)
        queue.skip()
        after(1_000)
        order("b", id = "b", meme = onFace("b"), message = message("vb"))
        after(1_500)
        queue.skip()
        after(1_000)
        // лицо ещё искали
        player.behave = { delay(it.durationMs) }
        order("c", id = "c", meme = onFace("c"), message = message("vc"))
        after(500)
        queue.stop()
        after(1_000)
        assertEquals(listOf("a FAILED", "b STOPPED", "c STOPPED"), fates.filter { "STARTED" !in it })
    }

    /** Маска на 1 с, связь пропала на 500-й мс, сообщение ждёт. */
    private fun Rig.cutOff(id: String, isShown: Boolean, message: FakeMessage = message("v$id")) {
        player.behave = {
            delay(it.durationMs)
            if (!isShown) error("лица нет")
        }
        order(id, id = id, meme = onFace(id), message = message)
        after(500)
        queue.air(AirState.WAITING)
        after(1_000)
        assertEquals(1, state.waiting)
    }

    @Test
    fun `связь вернулась к сообщению — помним показалась ли маска`() = queueTest {
        cutOff("a", isShown = false)
        queue.air(AirState.LIVE)
        after(5_000)
        cutOff("b", isShown = true)
        queue.air(AirState.LIVE)
        after(5_000)
        cutOff("c", isShown = true, message("vc").also { it.fails = true })
        queue.air(AirState.LIVE)
        after(5_000)
        assertEquals(listOf("a FAILED", "b PLAYED", "c PLAYED"), fates.filter { "STARTED" !in it })
        assertEquals(listOf("a", "va", "b", "vb", "c", "vc"), log.map { it.substringBefore("@") })
    }

    @Test
    fun `связь к сообщению не вернулась — за показанную маску баллы остаются`() = queueTest {
        cutOff("a", isShown = false)
        after(60_000)
        queue.air(AirState.LIVE)
        cutOff("b", isShown = true)
        after(60_000)
        queue.air(AirState.LIVE)
        cutOff("c", isShown = true)
        queue.air(AirState.OFF)
        after(1_000)
        assertEquals(listOf("a FAILED", "b PLAYED", "c PLAYED"), fates.filter { "STARTED" !in it })
        assertEquals(0, player.open)
    }

    @Test
    fun `проба маски без лица читает сообщение и судьбы не имеет`() = queueTest {
        player.behave = { error("лица нет") }
        queue.probe(onFace("p"), message("v"))
        after(5_000)
        assertEquals(listOf("p@0", "v@0 перезвон карточка"), log)
        assertEquals(emptyList(), fates)
        assertEquals(0, player.open)
    }

    @Test
    fun `проба читает и вне эфира`() = queueTest(AirState.OFF) {
        val first = message("v1")
        queue.probe(onlySpeech("a"), first)
        after(500)
        queue.probe(onlySpeech("a"), message("v2"))
        after(5_000)
        assertEquals(listOf("v1@0 перезвон карточка", "v1!500", "v2@500 перезвон карточка"), log)
        assertTrue(first.isClosed)
        assertEquals(emptyList(), fates)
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
