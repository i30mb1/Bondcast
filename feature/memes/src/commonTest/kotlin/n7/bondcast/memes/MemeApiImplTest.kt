package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import n7.bondcast.settings.MemePlace
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemeApiImplTest {

    private val requests = ArrayList<HttpRequestData>()
    private val server = MemeServer(TelemetryAddress("10.0.0.2", 5000), "secret")
    private val nonce = "0123456789abcdef0123456789abcdef"
    private val file = MemeFile("b".repeat(64), 10)

    private fun api(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = MemeApiImpl(
        HttpClient(
            MockEngine {
                requests += it
                handler(it)
            },
        ) { memesDefaults() },
        unmetered = { true },
        now = { 1797680101123 },
        nonce = { nonce },
    )

    private fun sign(text: String) = text.encodeUtf8().hmacSha256("secret".encodeUtf8()).hex()

    private suspend fun listed(text: String, sign: String = sign("v1-memes\n$nonce\n$text"), status: Int = 200) =
        api { respond(text, HttpStatusCode.fromValue(status), headersOf("X-Bondcast-Sign", sign)) }.list(server, null, 0)

    @Test
    fun `запрос списка ровно такой как в описании`() = runTest {
        api { respond("") }.list(server, listOf(RewardInfo("r1", "Вжух", 100, true)), 3)

        val request = requests.single()
        val body = request.body.toByteArray().decodeToString()
        assertEquals("http://10.0.0.2:5000/v1/memes", request.url.toString())
        assertEquals("POST", request.method.value)
        assertEquals("""{"nonce":"$nonce","rewards":[{"id":"r1","title":"Вжух","cost":100,"enabled":true}],"have":3}""", body)
        assertEquals("memes-list", request.headers["X-Bondcast-Session"])
        assertEquals("0", request.headers["X-Bondcast-Offset"])
        assertEquals("1797680101123", request.headers["X-Bondcast-Time"])
        assertEquals(sign("v1\nmemes-list\n0\n1797680101123\n$body"), request.headers["X-Bondcast-Sign"])
    }

    @Test
    fun `неизвестный список наград — null а слишком длинный не шлём`() = runTest {
        api { respond("") }.list(server, null, 0)
        api { respond("") }.list(server, List(2_000) { RewardInfo("id-$it", "Награда номер $it", 100, true) }, 0)
        assertEquals(List(2) { """{"nonce":"$nonce","rewards":null,"have":0}""" }, requests.map { it.body.toByteArray().decodeToString() })
    }

    @Test
    fun `верим только своей подписи`() = runTest {
        val text = """{"state":"ready","version":"v","memes":[]}"""
        assertEquals(ListReply.Known(MemeList("v", emptyList())), listed(text))
        assertIs<ListReply.Silent>(listed(text, sign = sign("v1-memes\nдругой\n$text")))
        assertIs<ListReply.Silent>(listed(text, sign = sign("v1-obs\n$nonce\n$text")))
        assertIs<ListReply.Silent>(listed(text, sign = ""))
    }

    @Test
    fun `бесконечный ответ чужого сервера память не съест`() = runTest {
        val pipe = ByteChannel()
        // пишет, пока читают: без предела тест не кончился бы
        val endless = launch { runCatching { while (true) pipe.writeFully(ByteArray(64 * 1024)) } }
        assertEquals(ListReply.Silent("ответ слишком длинный"), api { respond(pipe) }.list(server, null, 0))
        endless.cancel()
    }

    @Test
    fun `ответы на список`() = runTest {
        assertEquals(ListReply.PanelOff, listed("""{"state":"panel"}"""))
        assertEquals(ListReply.WrongPassword, listed("", status = 401))
        assertEquals(ListReply.OldServer, listed("", status = 404))
        assertIs<ListReply.Silent>(listed("", status = 409))
        assertIs<ListReply.Silent>(listed("не JSON"))
        assertIs<ListReply.Silent>(listed("""{"state":"ready"}"""))
        assertIs<ListReply.Silent>(api { throw IOException("обрыв") }.list(server, null, 0))
    }

    @Test
    fun `мем непохожий на правду пропускается`() = runTest {
        val hash = "c".repeat(64)
        fun meme(reward: String, duration: Any = 2300, sound: String = "null", frames: String = "null") =
            """{"reward":"$reward","title":"Вжух","durationMs":$duration,"gainDb":-1.5,"sound":$sound,"frames":$frames}"""
        val good = """{"sha256":"$hash","size":5}"""
        val memes = listOf(
            meme("r1", sound = good),
            meme("r2", frames = good),
            meme("r3"),
            meme("r4", sound = """{"sha256":"../../etc/passwd","size":5}"""),
            meme("r5", sound = """{"sha256":"$hash","size":-5}"""),
            meme("r6", frames = """{"sha256":"$hash","size":20971521}"""),
            meme("r7", duration = 0, sound = good),
            meme("r8", duration = "\"долго\"", sound = good),
            meme("", sound = good),
            meme("r1", frames = good),
            meme("r9", frames = good).dropLast(1) + ""","full":true}""",
            meme("r10", duration = 0).dropLast(1) + ""","speak":true}""",
            meme("r11", sound = good).dropLast(1) + ""","speak":true}""",
            meme("r12", duration = 0).dropLast(1) + ""","speak":"да"}""",
            meme("r13").dropLast(1) + ""","face":{"look":"vomit","everyone":true}}""",
            meme("r14").dropLast(1) + ""","face":{"everyone":true}}""",
            meme("r15").dropLast(1) + ""","face":{"look":"rage","everyone":false,"parts":["horns",7,"fire"]}}""",
            meme("r16").dropLast(1) + ""","face":{"look":"rage","everyone":false,"parts":[]}}""",
            "7",
        )
        val list = assertIs<ListReply.Known>(listed("""{"state":"ready","version":"v","memes":[${memes.joinToString(",")}]}""")).list
        val file = MemeFile(hash, 5)
        val expected = listOf(
            Meme("r1", "Вжух", 2300, -1.5f, file, null),
            Meme("r2", "Вжух", 2300, -1.5f, null, file),
            Meme("r9", "Вжух", 2300, -1.5f, null, file, full = true),
            Meme("r10", "Вжух", 0, -1.5f, null, null, speak = true),
            Meme("r11", "Вжух", 2300, -1.5f, file, null, speak = true),
            Meme("r13", "Вжух", 2300, -1.5f, null, null, face = FaceMeme("vomit", true)),
            Meme("r15", "Вжух", 2300, -1.5f, null, null, face = FaceMeme("rage", false, listOf("horns", "fire"))),
            Meme("r16", "Вжух", 2300, -1.5f, null, null, face = FaceMeme("rage", false, emptyList())),
        )
        assertEquals(expected, list.memes)
        assertEquals(listOf(file), list.files)
        // на диск список ложится тем же видом
        assertEquals(list, MemeListJson.read(MemeListJson.write(list)))
    }

    @Test
    fun `место мема непохожее на правду — общее а мем остаётся`() {
        fun read(place: String) = MemeListJson.read(
            """{"version":"v","memes":[{"reward":"r","title":"Вжух","durationMs":2300,"gainDb":0,"sound":null,
                "frames":{"sha256":"${file.sha256}","size":10},"place":$place}]}""",
        )!!
        val good = mapOf(
            """{"x":0.25,"y":1,"size":0.3}""" to MemePlace(0.25f, 1f, 0.3f),
            """{"x":0,"y":0,"size":0.1}""" to MemePlace(0f, 0f, MemePlace.MIN_SIZE),
            """{"x":1,"y":1,"size":1}""" to MemePlace(1f, 1f, 1f),
        )
        good.forEach { (json, place) ->
            val list = read(json)
            assertEquals(place, list.memes.single().place)
            assertEquals(list, MemeListJson.read(MemeListJson.write(list)))
        }
        val bad = listOf(
            "null", "7", "[]", "{}", """{"x":0.5,"y":0.5}""", """{"x":-0.01,"y":0.5,"size":0.3}""", """{"x":0.5,"y":1.01,"size":0.3}""",
            """{"x":0.5,"y":0.5,"size":0.05}""", """{"x":0.5,"y":0.5,"size":1.5}""", """{"x":"0.5","y":0.5,"size":0.3}""",
            """{"x":1e99,"y":0.5,"size":0.3}""", """{"x":null,"y":0.5,"size":0.3}""",
        )
        bad.forEach { assertEquals(Meme("r", "Вжух", 2300, 0f, null, file), read(it).memes.single(), it) }
    }

    @Test
    fun `файл приходит с нужного места`() = runTest {
        val got = ArrayList<Byte>()
        val reply = api { respond("456789") }.file(server, file, 4) { bytes, count -> got += bytes.take(count) }
        assertEquals(FileReply.DONE, reply)
        assertEquals("456789", got.toByteArray().decodeToString())
        val request = requests.single()
        val body = request.body.toByteArray().decodeToString()
        assertEquals("http://10.0.0.2:5000/v1/memes/file", request.url.toString())
        assertEquals("""{"nonce":"$nonce","sha256":"${file.sha256}"}""", body)
        assertEquals(sign("v1\nmemes-file\n4\n1797680101123\n$body"), request.headers["X-Bondcast-Sign"])
    }

    @Test
    fun `ответы на файл`() = runTest {
        suspend fun answer(status: Int, text: String = "") =
            api { respond(text, HttpStatusCode.fromValue(status)) }.file(server, file, 4) { _, _ -> }
        assertEquals(FileReply.TOO_LONG, answer(200, "4567890"))
        assertEquals(FileReply.GONE, answer(410))
        assertEquals(FileReply.PAST_END, answer(416))
        assertEquals(FileReply.BUSY, answer(429))
        assertEquals(FileReply.WRONG_PASSWORD, answer(401))
        for (code in listOf(302, 404, 409, 500)) assertEquals(FileReply.SILENT, answer(code), "$code")
        // ошибка диска — не ошибка сети: повторять запрос из-за неё бесполезно
        assertFailsWith<StorageException> {
            api { respond("456789") }.file(server, file, 4) { _, _ -> throw StorageException(IOException("нет места")) }
        }
    }

    @Test
    fun `сервер известен и при Twitch напрямую`() {
        val direct = StreamSettings(
            bondingEnabled = true,
            srtlaHost = "203.0.113.7",
            homeHost = "192.168.31.133",
            telemetryPassword = "k7m2pqrs",
            twitchDirectEnabled = true,
        )
        val server = direct.memeServer()!!
        assertEquals(TelemetryAddress("203.0.113.7", 5000), server.address)
        assertTrue(server.home!!.hosts == listOf("192.168.31.133"))
        assertNull(direct.copy(telemetryPassword = "").memeServer())
        assertNull(direct.copy(srtlaHost = "").memeServer())
    }
}
