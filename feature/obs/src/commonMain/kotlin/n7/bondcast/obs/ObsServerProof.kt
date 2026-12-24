package n7.bondcast.obs

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8

/** Подпись просьбы и проверка ответа. Пароль из QR-кода по сети не ходит, а чужой ответ «эфир идёт» не примем. */
internal class ObsServerProof(private val password: String, private val nonce: String, private val timeMs: Long) {

    fun body(command: ObsCommand, ticket: String): ByteArray = buildJsonObject {
        put("nonce", nonce)
        when (command) {
            ObsCommand.Look -> put("do", "look")
            is ObsCommand.Scene -> {
                put("do", "scene")
                put("to", command.name)
            }
            is ObsCommand.Stream -> {
                put("do", "stream")
                put("to", command.on)
            }
            is ObsCommand.Record -> {
                put("do", "record")
                put("to", command.on)
            }
        }
        if (command != ObsCommand.Look) put("ticket", ticket)
    }.toString().encodeToByteArray()

    fun headers(body: ByteArray): Map<String, String> = mapOf(
        "X-Bondcast-Session" to SESSION,
        "X-Bondcast-Offset" to "0",
        "X-Bondcast-Time" to timeMs.toString(),
        SIGN to hmac(Buffer().writeUtf8("v1\n$SESSION\n0\n$timeMs\n").write(body)),
    )

    fun trusts(sign: String?, text: String): Boolean =
        sign != null && sign.equals(hmac(Buffer().writeUtf8("v1-obs\n$nonce\n$text")), ignoreCase = true)

    private fun hmac(data: Buffer): String = data.hmacSha256(password.encodeUtf8()).hex()

    companion object {
        const val SIGN = "X-Bondcast-Sign"
        private const val SESSION = "obs-remote"
    }
}
