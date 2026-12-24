package n7.bondcast.rewards

import kotlinx.coroutines.CompletableDeferred
import n7.bondcast.chat.twitch.RedemptionStatus
import n7.bondcast.chat.twitch.TwitchChannel
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.TwitchRewardOrder
import n7.bondcast.memes.AirState
import n7.bondcast.memes.MemeFate
import n7.bondcast.memes.MemeFate.FAILED
import n7.bondcast.memes.MemeFate.NO_AIR
import n7.bondcast.memes.MemeFate.NO_MEME
import n7.bondcast.memes.MemeFate.PLAYED
import n7.bondcast.memes.MemeFate.QUEUE_FULL
import n7.bondcast.memes.MemeFate.STARTED
import n7.bondcast.memes.MemeFate.STOPPED
import n7.bondcast.memes.MemeFate.TOO_OLD
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Деньги зрителя: когда баллы возвращаются сами, а когда их трогать нельзя. */
class RefundTest {

    private fun World.onAir(name: String = "a", answer: List<MemeFate> = emptyList()): Phone =
        phone(name).launch(AirState.LIVE) { answer }.also { after(30 * SECOND) }

    @Test
    fun `в эфире не сыграл — баллы вернулись сразу`() = world {
        for (fate in listOf(QUEUE_FULL, TOO_OLD, NO_AIR, NO_MEME)) {
            val phone = onAir(fate.name, listOf(fate))
            twitch.order("o$fate")
            after(SECOND)
            assertEquals(OrderState.REFUNDED, phone.stateOf("o$fate"), "$fate")
            phone.kill()
        }
        assertEquals(4, twitch.refunded.size)
    }

    @Test
    fun `мем начался и сломался ничего не показав — баллы вернулись`() = world {
        val phone = onAir(answer = listOf(STARTED, FAILED))
        twitch.order("o")
        after(SECOND)
        assertEquals(listOf("o"), twitch.refunded)
        assertEquals(OrderState.REFUNDED, phone.stateOf("o"))
    }

    @Test
    fun `мем сыграл а связь к сообщению зрителя не вернулась — баллы вернулись`() = world {
        onAir(answer = listOf(STARTED, NO_AIR))
        twitch.order("o")
        after(SECOND)
        assertEquals(listOf("o"), twitch.refunded)
    }

    @Test
    fun `сыгранный остановленный и чужой сами не возвращаются`() = world {
        val phone = onAir()
        twitch.order("сыграл")
        twitch.order("стоп")
        twitch.order("оборван")
        twitch.order("чужой", "alien")
        after(SECOND)
        phone.memes.tell("сыграл", STARTED)
        phone.memes.tell("сыграл", PLAYED)
        phone.memes.tell("стоп", STOPPED)
        phone.memes.tell("оборван", STARTED)
        phone.memes.tell("оборван", STOPPED)
        phone.memes.tell("чужой", QUEUE_FULL, "alien")
        after(30 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        val state = phone.desk.state.value.recent.associate { it.orderId to Triple(it.state, it.isOurs, it.canRefund) }
        assertEquals(Triple(OrderState.PLAYED, true, true), state["сыграл"])
        assertEquals(Triple(OrderState.FAILED, true, true), state["стоп"])
        assertEquals(Triple(OrderState.PLAYED, true, true), state["оборван"])
        assertEquals(Triple(OrderState.FAILED, false, false), state["чужой"])
        assertEquals("https://www.twitch.tv/popout/moderator/kanal/reward-queue", phone.desk.state.value.queueUrl)
    }

    @Test
    fun `награду без мема не трогаем никогда`() = world {
        twitch.keep("старая роспись", "sign", agoMs = 60 * MINUTE)
        val phone = onAir(answer = listOf(NO_MEME))
        twitch.order("роспись", "sign")
        twitch.connections.value++
        after(10 * MINUTE)
        phone.desk.air(AirState.OFF)
        after(3 * 60 * MINUTE)
        phone.kill()
        phone.launch()
        after(3 * 60 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(emptyList(), phone.desk.state.value.recent)
    }

    @Test
    fun `мем добавили к награде потом — прежние заказы ждут стримера`() = world {
        panel.bound = setOf("alien")
        val phone = onAir(answer = listOf(NO_MEME))
        twitch.order("o")
        after(MINUTE)
        panel.bound = setOf("ours", "alien")
        after(MINUTE)
        phone.kill()
        phone.launch(AirState.LIVE) { listOf(NO_MEME) }
        after(30 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(emptyList(), phone.memes.asked)
    }

    @Test
    fun `слова зрителя доходят до мемов но не на диск и не в панель`() = world {
        twitch.keep("пропущенный", agoMs = MINUTE)
        val phone = onAir()
        twitch.order("o")
        after(MINUTE)
        assertEquals(setOf("слова пропущенный", "слова o"), phone.memes.texts.toSet())
        val saved = phone.saved()
        assertTrue("пропущенный" in saved && "слова" !in saved, saved)
        assertFalse("слова" in panel.told.toString())
    }

    @Test
    fun `мемы выключены — ни играть ни возвращать`() = world {
        twitch.keep("пропущенный", agoMs = 5 * MINUTE)
        val phone = phone()
        phone.settings.value = phone.settings.value.copy(memesEnabled = false)
        phone.launch(AirState.LIVE) { listOf(STOPPED) }
        after(30 * SECOND)
        twitch.order("o")
        after(10 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        phone.settings.value = phone.settings.value.copy(memesEnabled = true)
        after(10 * MINUTE)
        // пропущенный без нас нашли, а выключенный самим стримером остался ему
        assertEquals(listOf("пропущенный"), twitch.refunded)
        phone.desk.refund("o")
        after(SECOND)
        assertEquals(listOf("пропущенный", "o"), twitch.refunded)
    }

    @Test
    fun `мем отвязали или мемы выключили пока возврат ждал`() = world {
        val phone = onAir()
        panel.bound = emptySet()
        after(MINUTE)
        twitch.order("отвязан")
        after(SECOND)
        phone.memes.tell("отвязан", QUEUE_FULL)
        after(10 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(OrderState.FAILED, phone.stateOf("отвязан"))

        panel.bound = setOf("ours")
        phone.settings.value = phone.settings.value.copy(memesEnabled = false)
        after(10 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        phone.settings.value = phone.settings.value.copy(memesEnabled = true)
        after(SECOND)
        assertEquals(listOf("refund отвязан"), twitch.log)
    }

    @Test
    fun `вне эфира ждём ответа панели`() = world {
        val phone = phone().launch { listOf(NO_AIR) }
        after(30 * SECOND)
        panel.isDown = true
        twitch.order("o")
        after(60 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(OrderState.WAITING, phone.stateOf("o"))
        panel.isDown = false
        after(2 * MINUTE)
        assertEquals(listOf("o"), twitch.refunded)
    }

    @Test
    fun `вне эфира не раньше двух минут`() = world {
        phone().launch { listOf(NO_AIR) }
        after(30 * SECOND)
        twitch.order("o")
        after(2 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        after(3 * MINUTE)
        assertEquals(listOf("o"), twitch.refunded)
    }

    @Test
    fun `сыграл другой телефон — здесь не возвращаем и не закрываем`() = world {
        val street = onAir("улица", listOf(STARTED, PLAYED))
        val home = phone("дом").launch { listOf(NO_AIR) }
        after(30 * SECOND)
        twitch.order("o")
        after(10 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(OrderState.PLAYED, street.stateOf("o"))
        assertEquals(OrderState.PLAYED, home.stateOf("o"))
        after(3 * 60 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        street.desk.air(AirState.OFF)
        after(61 * MINUTE)
        assertEquals(listOf("close o"), twitch.log)
    }

    @Test
    fun `потерял журнал — сыгранное до того не возвращаем`() = world {
        onAir("a", listOf(STARTED, PLAYED)).also {
            twitch.order("o")
            after(10 * SECOND)
            it.kill()
        }
        after(10 * MINUTE)
        // та же установка, но папка пропала: номер телефона новый
        val phone = phone("чистая папка").launch()
        after(20 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(OrderState.PLAYED, phone.stateOf("o"))
    }

    @Test
    fun `после обрыва свежие играют а старым возвращаем`() = world {
        val phone = onAir()
        twitch.keep("старый", agoMs = 3 * MINUTE)
        twitch.keep("свежий", agoMs = MINUTE)
        twitch.keep("чужой", "alien", agoMs = MINUTE)
        twitch.connections.value++
        after(SECOND)
        assertEquals(listOf("свежий"), phone.memes.asked)
        phone.memes.tell("свежий", STARTED)
        phone.memes.tell("свежий", PLAYED)
        twitch.connections.value++
        after(10 * MINUTE)
        assertEquals(listOf("свежий"), phone.memes.asked)
        assertEquals(listOf("старый"), twitch.refunded)
        assertEquals(emptyList(), twitch.closed)
    }

    @Test
    fun `сыгранный после перезапуска не играет и не возвращается`() = world {
        val phone = onAir()
        twitch.order("o")
        after(SECOND)
        phone.memes.tell("o", STARTED)
        after(100)
        phone.kill()
        phone.launch(AirState.LIVE)
        after(10 * MINUTE)
        twitch.orders.tryEmit(TwitchRewardOrder("o", "ours", "Вжух", "Вася", START, START, START))
        after(MINUTE)
        assertEquals(emptyList(), phone.memes.asked)
        assertEquals(emptyList(), twitch.log)
        assertEquals(OrderState.PLAYED, phone.stateOf("o"))
    }

    @Test
    fun `ждал очереди когда приложение закрыли`() = world {
        val phone = onAir()
        twitch.order("скоро")
        after(SECOND)
        phone.kill()
        phone.launch(AirState.LIVE)
        after(SECOND)
        assertEquals(listOf("скоро"), phone.memes.asked)
        after(100)
        phone.kill()
        after(5 * MINUTE)
        phone.launch(AirState.LIVE)
        after(10 * MINUTE)
        assertEquals(emptyList(), phone.memes.asked)
        assertEquals(listOf("скоро"), twitch.refunded)
    }

    @Test
    fun `закрыли между записью и ответом Twitch`() = world {
        val phone = onAir(answer = listOf(QUEUE_FULL))
        twitch.hold = CompletableDeferred()
        twitch.order("дошло")
        after(SECOND)
        assertEquals(OrderState.REFUNDING, phone.stateOf("дошло"))
        phone.kill()
        twitch.hold = null
        phone.launch(AirState.LIVE)
        after(MINUTE)
        assertEquals(OrderState.REFUNDED, phone.stateOf("дошло"))
        assertEquals(emptyList(), phone.memes.asked)

        twitch.isDown = true
        phone.memes.answer = { listOf(QUEUE_FULL) }
        twitch.order("не дошло")
        after(SECOND)
        phone.kill()
        twitch.isDown = false
        phone.launch(AirState.LIVE)
        after(MINUTE)
        assertEquals(emptyList(), phone.memes.asked)
        assertEquals(listOf("дошло", "не дошло"), twitch.refunded)
    }

    @Test
    fun `не записали на диск — не возвращаем`() = world {
        val phone = onAir(answer = listOf(QUEUE_FULL))
        phone.disk.isFull = true
        twitch.order("o")
        after(5 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        phone.disk.isFull = false
        after(2 * MINUTE)
        assertEquals(listOf("refund o"), twitch.log)
    }

    @Test
    fun `сбой Twitch — повторяем с паузой пока не выйдет`() = world {
        val phone = onAir(answer = listOf(QUEUE_FULL))
        twitch.isDown = true
        twitch.order("o")
        after(5 * MINUTE)
        assertEquals(OrderState.REFUNDING, phone.stateOf("o"))
        twitch.isDown = false
        after(MINUTE + SECOND)
        assertEquals(listOf("refund o"), twitch.log)
        assertEquals(OrderState.REFUNDED, phone.stateOf("o"))
    }

    @Test
    fun `часть пачки уже закрыта на сайте`() = world {
        val phone = onAir()
        listOf("a", "b", "c").forEach { twitch.order(it) }
        after(SECOND)
        twitch.kept.getValue("b").status = RedemptionStatus.CLOSED
        twitch.stubborn = setOf("c")
        listOf("a", "b", "c").forEach { phone.memes.tell(it, QUEUE_FULL) }
        after(SECOND)
        assertEquals(OrderState.REFUNDED, phone.stateOf("a"))
        assertEquals(OrderState.CLOSED, phone.stateOf("b"))
        assertEquals(OrderState.REFUNDING, phone.stateOf("c"))
        twitch.stubborn = emptySet()
        after(MINUTE)
        assertEquals(listOf("a", "c"), twitch.refunded)
        assertEquals(OrderState.REFUNDED, phone.stateOf("c"))
    }

    @Test
    fun `закрывает через час после эфира и пачками`() = world {
        val phone = onAir(answer = listOf(STARTED, PLAYED))
        repeat(23) { twitch.order("o$it") }
        after(5 * 60 * MINUTE)
        phone.desk.air(AirState.OFF)
        after(59 * MINUTE)
        phone.desk.refund("o0")
        after(30 * SECOND)
        assertEquals(listOf("refund o0"), twitch.log)
        after(2 * MINUTE)
        assertEquals(listOf(10, 10, 2), twitch.log.drop(1).map { it.split(" ").size - 1 })
        assertEquals(22, twitch.closed.size)
        assertEquals(listOf("o0"), twitch.refunded)
        assertTrue(phone.desk.state.value.recent.none { it.canRefund })
    }

    @Test
    fun `не успел закрыть — закроет в следующий запуск`() = world {
        val phone = onAir(answer = listOf(STARTED, PLAYED))
        twitch.order("o")
        after(MINUTE)
        phone.desk.air(AirState.OFF)
        after(10 * MINUTE)
        phone.kill()
        after(24 * 60 * MINUTE)
        phone.launch()
        after(MINUTE)
        assertEquals(listOf("close o"), twitch.log)
        assertEquals(OrderState.CLOSED, phone.stateOf("o"))
    }

    @Test
    fun `новый эфир раньше часа — закрытие ждёт его конца`() = world {
        val phone = onAir(answer = listOf(STARTED, PLAYED))
        twitch.order("o")
        after(MINUTE)
        phone.desk.air(AirState.OFF)
        after(30 * MINUTE)
        phone.desk.air(AirState.LIVE)
        after(120 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        phone.desk.air(AirState.OFF)
        after(61 * MINUTE)
        assertEquals(listOf("close o"), twitch.log)
    }

    @Test
    fun `вошли в другой канал — чужие заказы не трогаем`() = world {
        val phone = onAir()
        twitch.order("o")
        after(SECOND)
        twitch.channel.value = TwitchChannel("2", "drugoy")
        phone.memes.tell("o", QUEUE_FULL)
        after(10 * MINUTE)
        assertEquals(emptyList(), twitch.log)
        assertEquals(emptyList(), phone.desk.state.value.recent)
        twitch.channel.value = TwitchChannel("1", "kanal")
        after(MINUTE)
        assertEquals(listOf("o"), twitch.refunded)
    }

    @Test
    fun `список наград опоздал — решаем когда он придёт`() = world {
        val rewards: List<TwitchReward>? = twitch.rewards.value
        twitch.rewards.value = null
        val phone = onAir(answer = listOf(QUEUE_FULL))
        twitch.order("наш")
        twitch.order("чужой", "alien")
        after(10 * MINUTE)
        assertEquals(listOf("наш", "чужой"), phone.memes.asked)
        assertEquals(emptyList(), twitch.log)
        twitch.rewards.value = rewards
        after(MINUTE)
        assertEquals(listOf("refund наш"), twitch.log)
    }

    @Test
    fun `мем не ждёт ни диска ни сети`() = world {
        val phone = onAir()
        phone.disk.isFull = true
        twitch.isDown = true
        panel.isDown = true
        twitch.order("o")
        after(0)
        assertEquals(listOf("o"), phone.memes.asked)
    }

    @Test
    fun `кнопка на ждущем снимает мем с очереди`() = world {
        val phone = onAir()
        twitch.order("o")
        after(SECOND)
        phone.desk.refund("o")
        phone.desk.refund("o")
        after(SECOND)
        assertEquals(listOf("o"), phone.memes.withdrawn.distinct())
        assertEquals(listOf("refund o"), twitch.log)
        assertEquals(OrderState.REFUNDED, phone.stateOf("o"))
    }

    @Test
    fun `кто в эфире известно раньше судьбы заказов`() = world {
        val phone = onAir()
        phone.desk.air(AirState.WAITING)
        phone.desk.air(AirState.LIVE)
        after(SECOND)
        assertEquals(listOf(AirState.LIVE, AirState.WAITING, AirState.LIVE), phone.memes.airs)
    }
}
