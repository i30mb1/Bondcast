package n7.bondcast.telemetry

import okio.Buffer
import okio.ByteString.Companion.encodeUtf8

/** Подпись запроса: сам пароль по сети не ходит. */
internal fun telemetrySign(password: String, session: String, offset: Long, time: Long, body: ByteArray): String = Buffer()
    .writeUtf8("v1\n$session\n$offset\n$time\n")
    .write(body)
    .hmacSha256(password.encodeUtf8())
    .hex()
