package n7.bondcast.rewards

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import n7.bondcast.chat.twitch.RedemptionStatus
import n7.bondcast.chat.twitch.RewardsAccess
import n7.bondcast.memes.AirState
import n7.bondcast.memes.MemeFate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PanelCommandsTest {

    private var number = 0

    private fun World.send(body: String): String {
        val id = (++number).toString(16).padStart(32, '0')
        panel.commands.value += Json.parseToJsonElement("""{"id":"$id",$body}""").jsonObject
        return id
    }

    /** Код отказа, `ok` или null — ответа ещё не было. */
    private fun World.answer(id: String): String? = panel.results.firstOrNull { it.text("id") == id }?.let { it.text("code") ?: "ok" }

    private fun World.ready(): Phone = phone().launch(AirState.LIVE).also { after(30 * SECOND) }

    @Test
    fun `создать изменить и перечитать`() = world {
        ready()
        val made = send(""""do":"create","title":"Новая","cost":50,"enabled":false""")
        after(SECOND)
        val change = send(""""do":"update","reward":"new1","cost":70""")
        val reload = send(""""do":"reload"""")
        after(SECOND)
        assertEquals(listOf("ok", "ok", "ok"), listOf(answer(made), answer(change), answer(reload)))
        val reward = panel.results.first { it.text("id") == change }["reward"] as JsonObject
        assertEquals("70", reward["cost"].toString())
        assertEquals("\"#9147FF\"", reward["color"].toString())
        assertEquals(70, panel.told.last().rewards?.last()?.cost)
    }

    @Test
    fun `своя с тем же названием уже есть — второй не создаём`() = world {
        ready()
        val again = send(""""do":"create","title":"вжух","cost":300""")
        val taken = send(""""do":"create","title":"Старый мем","cost":300""")
        after(2 * SECOND)
        assertEquals("ok", answer(again))
        assertEquals("title_taken", answer(taken))
        assertEquals(300, twitch.rewards.value?.first { it.id == "ours" }?.cost)
    }

    @Test
    fun `отказы`() = world {
        ready()
        twitch.order("чужой", "alien")
        after(SECOND)
        val codes = listOf(
            """"do":"update","reward":"alien","cost":1""" to "not_ours",
            """"do":"update","reward":"нет","cost":1""" to "gone",
            """"do":"delete","reward":"alien"""" to "not_ours",
            """"do":"delete","reward":"нет"""" to "gone",
            """"do":"refund","orders":["чужой"]""" to "not_ours",
            """"do":"refund","orders":["неизвестный"]""" to "gone",
            """"do":"refund","orders":[]""" to "bad",
            """"do":"create","title":" ","cost":1""" to "bad",
            """"do":"взорвать"""" to "bad",
        ).map { (body, code) -> send(body) to code }
        after(5 * SECOND)
        codes.forEach { (id, code) -> assertEquals(code, answer(id), id) }
        twitch.isDown = true
        val down = send(""""do":"reload"""")
        after(SECOND)
        assertEquals("twitch", answer(down))
        assertEquals(emptyList(), twitch.log)
    }

    @Test
    fun `удаление — несыгранным вернуть сыгранные закрыть`() = world {
        val phone = ready()
        listOf("сыграл", "играет", "ждёт", "стоп").forEach { twitch.order(it) }
        twitch.keep("пропустили", agoMs = 60 * MINUTE)
        after(SECOND)
        phone.memes.tell("сыграл", MemeFate.STARTED)
        phone.memes.tell("сыграл", MemeFate.PLAYED)
        phone.memes.tell("играет", MemeFate.STARTED)
        phone.memes.tell("стоп", MemeFate.STOPPED)
        phone.memes.started = setOf("сыграл", "играет")
        after(SECOND)
        val id = send(""""do":"delete","reward":"ours"""")
        after(5 * SECOND)
        assertEquals("ok", answer(id))
        assertEquals(setOf("ждёт", "стоп", "пропустили"), twitch.refunded.toSet())
        assertEquals(setOf("сыграл", "играет"), twitch.closed.toSet())
        assertEquals("change ours false", twitch.log.first())
        assertEquals("delete ours", twitch.log.last())
        assertEquals(listOf("ждёт"), phone.memes.withdrawn)
        assertTrue(twitch.rewards.value.orEmpty().none { it.id == "ours" })
    }

    @Test
    fun `заказ попал в список Twitch с опозданием — награда без возврата не удаляется`() = world {
        ready()
        twitch.lagMs = 500
        twitch.keep("в последний миг")
        val id = send(""""do":"delete","reward":"ours"""")
        after(10 * SECOND)
        assertEquals("ok", answer(id))
        assertEquals(listOf("в последний миг"), twitch.refunded)
        assertEquals(emptyList(), twitch.closed)
    }

    @Test
    fun `возврат не вышел — награда остаётся`() = world {
        ready()
        twitch.order("o")
        after(SECOND)
        twitch.stubborn = setOf("o")
        val id = send(""""do":"delete","reward":"ours"""")
        after(20 * SECOND)
        assertEquals("twitch", answer(id))
        assertTrue(twitch.log.none { it.startsWith("delete") })
        assertEquals(true, twitch.rewards.value?.first { it.id == "ours" }?.enabled)
        assertEquals(RedemptionStatus.OPEN, twitch.kept["o"]?.status)
    }

    @Test
    fun `сыгранное на другом телефоне при удалении закрываем`() = world {
        val street = phone("улица").launch(AirState.LIVE) { listOf(MemeFate.STARTED, MemeFate.PLAYED) }
        after(30 * SECOND)
        twitch.order("o")
        after(10 * SECOND)
        street.kill()
        phone("дом").launch()
        after(30 * SECOND)
        val id = send(""""do":"delete","reward":"ours"""")
        after(10 * SECOND)
        assertEquals("ok", answer(id))
        assertEquals(listOf("o"), twitch.closed)
        assertEquals(emptyList(), twitch.refunded)
    }

    @Test
    fun `возврат из панели и уже закрытый заказ`() = world {
        val phone = ready()
        listOf("a", "b").forEach { twitch.order(it) }
        after(SECOND)
        listOf("a", "b").forEach { phone.memes.tell(it, MemeFate.PLAYED) }
        twitch.kept.getValue("b").status = RedemptionStatus.CLOSED
        val a = send(""""do":"refund","orders":["a"]""")
        val b = send(""""do":"refund","orders":["b"]""")
        after(2 * SECOND)
        assertEquals("ok", answer(a))
        assertEquals("closed", answer(b))
        assertEquals(listOf("a"), twitch.refunded)
        assertEquals(false, panel.told.last().orders.first { it.id == "a" }.auto)
    }

    @Test
    fun `выполненную команду второй раз не выполняем и после перезапуска`() = world {
        val phone = ready()
        val body = """{"id":"${"a".repeat(32)}","do":"update","reward":"ours","enabled":false}"""
        val command = Json.parseToJsonElement(body).jsonObject
        panel.commands.value = listOf(command)
        after(5 * SECOND)
        panel.commands.value = listOf(command)
        after(5 * SECOND)
        phone.kill()
        phone.launch()
        panel.commands.value = listOf(command)
        after(5 * SECOND)
        assertEquals(listOf("change ours false"), twitch.log)
        assertEquals(3, panel.results.count { it.text("id") == "a".repeat(32) })
        assertEquals(1, panel.results.distinct().size)
    }

    @Test
    fun `закрыли посреди удаления — при запуске доводим до конца`() = world {
        val phone = ready()
        twitch.order("o")
        after(SECOND)
        twitch.hold = CompletableDeferred()
        val id = send(""""do":"delete","reward":"ours"""")
        after(3 * SECOND)
        assertEquals(null, answer(id))
        phone.kill()
        twitch.hold = null
        phone.launch()
        after(20 * SECOND)
        assertEquals("ok", answer(id))
        assertEquals(listOf("o"), twitch.refunded)
        assertEquals(1, twitch.log.count { it == "delete ours" })
        assertEquals(emptyList(), phone.memes.asked)
    }

    @Test
    fun `результат дождётся панели`() = world {
        ready()
        twitch.hold = CompletableDeferred()
        twitch.order("o")
        after(SECOND)
        val id = send(""""do":"refund","orders":["o"]""")
        after(SECOND)
        panel.isDown = true
        twitch.hold?.complete(Unit)
        after(5 * MINUTE)
        assertEquals(null, answer(id))
        panel.isDown = false
        after(70 * SECOND)
        assertEquals("ok", answer(id))
    }

    @Test
    fun `нужен вход — так и говорим`() = world {
        ready()
        twitch.order("o")
        after(SECOND)
        twitch.access.value = RewardsAccess.NEEDS_LOGIN
        val id = send(""""do":"refund","orders":["o"]""")
        after(SECOND)
        assertEquals("login", answer(id))
        assertEquals(emptyList(), twitch.log)
    }
}
