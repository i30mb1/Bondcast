package n7.bondcast.home

import okio.Buffer
import okio.ByteString.Companion.encodeUtf8

/**
 * Вопрос «ты мой сервер?» и проверка ответа.
 *
 * Адрес вида 192.168.x.x ничего не доказывает: в кафе по нему стоит чужой принтер или чужой компьютер. Верим только
 * подписи: пароль из QR-кода знают телефон и сервер, по сети он не ходит, а число в вопросе каждый раз новое, поэтому
 * подсмотренный вчера ответ сегодня не подойдёт.
 */
internal class HomeProof(private val password: String, private val nonce: String, private val timeMs: Long) {

    fun request(host: String, port: Int): ByteArray {
        val sign = hmac("v1\n$SESSION\n0\n$timeMs\n$nonce")
        return buildString {
            append("POST /v1/home HTTP/1.1\r\n")
            append("Host: $host:$port\r\n")
            append("Connection: close\r\n")
            append("Content-Type: text/plain\r\n")
            append("Content-Length: ${nonce.length}\r\n")
            append("X-Bondcast-Session: $SESSION\r\n")
            append("X-Bondcast-Offset: 0\r\n")
            append("X-Bondcast-Time: $timeMs\r\n")
            append("X-Bondcast-Sign: $sign\r\n\r\n")
            append(nonce)
        }.encodeToByteArray()
    }

    fun read(reply: ByteArray?): HomeAnswer {
        if (reply == null || reply.isEmpty()) return HomeAnswer.Silent
        val text = reply.decodeToString()
        val head = text.substringBefore("\r\n\r\n")
        val body = text.substringAfter("\r\n\r\n", "")
        val sign = head.lineSequence()
            .firstOrNull { it.startsWith("$SIGN_HEADER:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()
        // с другого начала, чем вопрос: иначе его же подпись можно было бы вернуть телефону как ответ
        if (sign == null || !sign.equals(hmac("v1-home\n$nonce\n$body"), ignoreCase = true)) {
            return if (refusesPassword(head)) HomeAnswer.WrongPassword else HomeAnswer.Stranger
        }
        return HomeAnswer.Ours(homeAddresses(ADDRESS.findAll(body).map { it.groupValues[1] }.toList()))
    }

    /**
     * Так наш сервер отвечает на вопрос, подписанный другим паролем. Роутер или камера на 401 обязаны сказать, как войти
     * (WWW-Authenticate), а наш молчит. Доверия этот ответ не прибавляет: эфир туда всё равно не пойдёт, меняется только
     * подсказка человеку.
     */
    private fun refusesPassword(head: String): Boolean {
        val lines = head.lines()
        return lines.first().split(' ').getOrNull(1) == "401" && lines.none { it.startsWith("WWW-Authenticate:", ignoreCase = true) }
    }

    private fun hmac(text: String): String = Buffer().writeUtf8(text).hmacSha256(password.encodeUtf8()).hex()

    private companion object {
        const val SESSION = "home-check"
        const val SIGN_HEADER = "X-Bondcast-Sign"
        val ADDRESS = Regex("\"(\\d{1,3}(?:\\.\\d{1,3}){3})\"")
    }
}
