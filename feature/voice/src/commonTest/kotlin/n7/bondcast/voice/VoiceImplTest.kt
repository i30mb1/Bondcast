package n7.bondcast.voice

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.ServerQuestion
import n7.bondcast.memes.ServerReply
import n7.bondcast.memes.ServerTalk
import n7.bondcast.settings.TelemetryAddress
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class VoiceImplTest {

    private var server: MemeServer? = MemeServer(TelemetryAddress("203.0.113.7", 5001), "secret")
    private var reply: ServerReply = ServerReply.Silent("нет связи")
    private val asked = ArrayList<ServerQuestion>()
    private val byPhone = ArrayList<String>()
    private var phone: suspend () -> PhoneSound? = { PhoneSound(ByteArray(4_800) { if (it % 2 == 1) (it / 2 % 40).toByte() else 0 }, 24_000) }

    private val talk = object : ServerTalk {
        override suspend fun ask(server: MemeServer, question: ServerQuestion): ServerReply {
            asked += question
            return reply
        }
    }

    private suspend fun TestScope.say(name: String = "Лена", text: String = "500 рублей: Привет"): ByteArray? = VoiceImpl(
        ComputerVoiceWithLogging(ComputerVoiceImpl({ server }, talk)),
        PhoneVoiceWithLogging(
            PhoneVoiceWithMutex {
                byPhone += it
                phone()
            },
        ),
        StandardTestDispatcher(testScheduler),
    ).say(name, text)

    private fun wav(samples: ByteArray, rate: Int = 48_000) = Buffer().writeUtf8("RIFF").writeIntLe(36 + samples.size).writeUtf8("WAVEfmt ")
        .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(rate).writeIntLe(rate * 2).writeShortLe(2).writeShortLe(16)
        .writeUtf8("data").writeIntLe(samples.size).write(samples).readByteArray()

    @Test
    fun `читает компьютер`() = runTest {
        val samples = ByteArray(960) { it.toByte() }
        reply = ServerReply.Own(wav(samples))
        assertContentEquals(samples, say())
        assertEquals(emptyList(), byPhone)
        val question = asked.single()
        assertEquals(listOf("/v1/voice", "voice", "v1-voice"), question.run { listOf(path, session, stamp) })
        val body = Json.parseToJsonElement(question.body("0a").decodeToString()).jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(mapOf("nonce" to "0a", "name" to "Лена", "text" to "500 рублей: Привет"), body)
    }

    @Test
    fun `компьютер не смог - читает телефон`() = runTest {
        val replies = listOf(400, 401, 404, 409, 429, 503).map { ServerReply.Refused(it) } + ServerReply.Silent("чужая подпись") +
            listOf(ByteArray(0), "не звук".encodeToByteArray(), wav(ByteArray(960), rate = 24_000)).map { ServerReply.Own(it) }
        for (bad in replies) {
            reply = bad
            assertNotNull(say(), "$bad")
        }
        assertEquals(List(replies.size) { "Лена: 500 рублей: Привет" }, byPhone.toList())
        // своего сервера нет — и спрашивать некого
        server = null
        assertNotNull(say("", "Привет 👋"))
        assertEquals("Привет", byPhone.last())
        assertEquals(replies.size, asked.size)
    }

    @Test
    fun `читать нечего - молчим`() = runTest {
        reply = ServerReply.Refused(204)
        assertNull(say())
        assertNull(say("***", " ** "))
        assertEquals(1, asked.size)
        reply = ServerReply.Refused(503)
        assertNull(say("", "👋"))
        assertEquals(emptyList(), byPhone)
    }

    @Test
    fun `голоса нет или он сломался - без чтения`() = runTest {
        phone = { null }
        assertNull(say())
        phone = { error("движок упал") }
        assertNull(say())
        phone = { awaitCancellation() }
        assertNull(say())
        assertEquals(8_000, currentTime)
        // завис один раз — следующему это не мешает
        phone = { PhoneSound(ByteArray(4_800) { 20 }, 24_000) }
        assertNotNull(say())
    }

    @Test
    fun `слишком длинное обрезаем`() = runTest {
        reply = ServerReply.Own(wav(ByteArray(96 * 31_000)))
        assertEquals(96 * MAX_SPEECH_MS, say()?.size?.toLong())
    }
}
