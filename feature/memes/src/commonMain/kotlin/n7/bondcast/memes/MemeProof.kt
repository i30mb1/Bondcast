package n7.bondcast.memes

import okio.Buffer
import okio.ByteString.Companion.encodeUtf8

/** Подпись запроса и проверка ответа: docs/telemetry.md. Сам пароль по сети не ходит. */
internal class MemeProof(private val password: String, private val nonce: String, private val timeMs: Long) {

    fun headers(session: String, offset: Long, body: ByteArray): Map<String, String> = mapOf(
        "X-Bondcast-Session" to session,
        "X-Bondcast-Offset" to offset.toString(),
        "X-Bondcast-Time" to timeMs.toString(),
        SIGN to hmac(Buffer().writeUtf8("v1\n$session\n$offset\n$timeMs\n").write(body)),
    )

    /** Ответил свой сервер, и это ответ именно на наш вопрос: у каждого вида вопросов подпись начинается со своего [stamp]. */
    fun trusts(stamp: String, sign: String?, answer: ByteArray): Boolean =
        sign != null && sign.equals(hmac(Buffer().writeUtf8("$stamp\n$nonce\n").write(answer)), ignoreCase = true)

    private fun hmac(data: Buffer): String = data.hmacSha256(password.encodeUtf8()).hex()

    companion object {
        const val SIGN = "X-Bondcast-Sign"
    }
}
