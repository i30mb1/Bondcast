package n7.bondcast.obs

import kotlin.io.encoding.Base64

/**
 * Токен аутентификации obs-websocket v5:
 * base64(sha256(base64(sha256(password + salt)) + challenge)).
 */
internal fun obsAuthToken(password: String, salt: String, challenge: String): String {
    val secret = sha256Base64(password + salt)
    return sha256Base64(secret + challenge)
}

private fun sha256Base64(input: String): String = Base64.encode(sha256(input.encodeToByteArray()))

/** SHA-256 платформы: MessageDigest на Android, CommonCrypto на iOS. */
internal expect fun sha256(data: ByteArray): ByteArray
