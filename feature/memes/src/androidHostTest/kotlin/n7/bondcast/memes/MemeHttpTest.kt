package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receive
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import n7.bondcast.settings.TelemetryAddress
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Настоящие сокеты, OkHttp и диск: подпись сервер проверяет сам, чужим кодом (javax.crypto). */
class MemeHttpTest {

    private val sound = Random(1).nextBytes(2_000_000)
    private val file = sound.asMemeFile()
    private val offsets = CopyOnWriteArrayList<Long>()

    private fun hmac(text: ByteArray): String = Mac.getInstance("HmacSHA256")
        .apply { init(SecretKeySpec("пароль".toByteArray(), "HmacSHA256")) }
        .doFinal(text).joinToString("") { "%02x".format(it) }

    private suspend fun ApplicationCall.signed(): ByteArray? {
        val body = receive<ByteArray>()
        val head = listOf("Session", "Offset", "Time").joinToString("") { request.headers["X-Bondcast-$it"] + "\n" }
        if (hmac("v1\n$head".toByteArray() + body) == request.headers["X-Bondcast-Sign"]) return body
        respondText("", status = HttpStatusCode.Unauthorized)
        return null
    }

    @Test
    fun `эфир рвёт закачку сразу а потом она идёт с того же байта`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            routing {
                post("/v1/memes") {
                    val nonce = (call.signed() ?: return@post).decodeToString().substringAfter("\"nonce\":\"").take(32)
                    val text = """{"state":"ready","version":"v","memes":[{"reward":"r1","title":"Вжух","durationMs":2300,"gainDb":0,""" +
                        """"sound":{"sha256":"${file.sha256}","size":${file.size}},"frames":null}]}"""
                    call.response.headers.append("X-Bondcast-Sign", hmac("v1-memes\n$nonce\n$text".toByteArray()))
                    call.respondText(text)
                }
                post("/v1/memes/file") {
                    call.signed() ?: return@post
                    val offset = call.request.headers["X-Bondcast-Offset"]!!.toLong()
                    offsets += offset
                    call.respondBytesWriter(ContentType.Application.OctetStream, contentLength = sound.size - offset) {
                        var at = offset.toInt()
                        while (at < sound.size) {
                            val end = minOf(at + 50_000, sound.size)
                            writeFully(sound, at, end)
                            flush()
                            at = end
                            // первая отдача медленная: успеть оборвать её посередине
                            if (offsets.size == 1) delay(50)
                        }
                    }
                }
            }
        }.start(wait = false)
        val dir = Files.createTempDirectory("memes").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        try {
            val files = MemeFiles(FileSystem.SYSTEM, dir.toOkioPath()) { dir.usableSpace }
            val api = MemeApiImpl(HttpClient(OkHttp) { memesDefaults() }, unmetered = { true })
            val library = MemeLibrary(
                scope, files, api, Dispatchers.IO, { MemeServer(TelemetryAddress("127.0.0.1", port), "пароль") }, { null },
            )
            scope.launch { library.refresh(false) }
            withTimeout(10_000) { while (files.partSize(file) < 200_000) delay(10) }
            scope.launch { library.hold(true) }
            delay(300)
            val stopped = files.partSize(file)
            delay(300)
            assertEquals(stopped, files.partSize(file))
            assertTrue(stopped < file.size, "$stopped")

            scope.launch { library.hold(false) }
            withTimeout(10_000) { library.content.first { it.state == LibraryState.Ready(1) } }
            assertEquals(listOf(0, stopped), offsets.toList())
            assertContentEquals(sound, files.read(file))
        } finally {
            scope.cancel()
            server.stop(100, 500)
            dir.deleteRecursively()
        }
    }
}
