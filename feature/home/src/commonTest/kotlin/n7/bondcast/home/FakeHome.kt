package n7.bondcast.home

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** Сеть, где по каждому адресу кто-то отвечает — или нет. */
internal class FakeNetwork(override val key: Any, private val devices: Map<String, Device>) : HomeNetwork {

    class Device(val delayMs: Long = 5, val answer: (request: String) -> ByteArray?)

    val asked = ArrayList<String>()

    override suspend fun exchange(host: String, port: Int, request: ByteArray): ByteArray? {
        asked += host
        val device = devices[host] ?: awaitCancellation()
        delay(device.delayMs)
        return device.answer(request.decodeToString())
    }
}

/** Наш сервер: та же формула, что у приёмника данных, server/stream/telemetry. */
internal fun ours(password: String = PASSWORD, home: List<String> = listOf(HOME), delayMs: Long = 5) = FakeNetwork.Device(delayMs) { request ->
    val nonce = request.substringAfter("\r\n\r\n")
    reply("""{"home":[${home.joinToString(",") { "\"$it\"" }}]}""", nonce, password)
}

internal fun reply(body: String, nonce: String, password: String): ByteArray {
    val sign = okio.Buffer().writeUtf8("v1-home\n$nonce\n$body").hmacSha256(okio.ByteString.of(*password.encodeToByteArray())).hex()
    return "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nx-bondcast-sign: $sign\r\n\r\n$body".encodeToByteArray()
}

internal const val PASSWORD = "k7m2pqrsk7m2pqrs"
internal const val HOME = "192.168.31.133"
internal const val OUTSIDE = "203.0.113.7"
internal val SERVER = HomeServer(listOf(HOME), OUTSIDE, 5000, PASSWORD)
