package n7.bondcast.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * Обмен по TCP, который можно отменить: сокет блокирующий, и остановить его можно, только закрыв.
 *
 * @param open несоединённый сокет нужной сети. @param resolve имя сервера глазами той же сети.
 */
internal suspend fun tcpExchange(
    host: String,
    port: Int,
    request: ByteArray,
    open: () -> Socket,
    resolve: (String) -> InetAddress,
): ByteArray? = suspendCancellableCoroutine { continuation ->
    val opened = AtomicReference<Socket?>()
    continuation.invokeOnCancellation { opened.get()?.let { runCatching { it.close() } } }
    Dispatchers.IO.asExecutor().execute {
        val reply = runCatching {
            open().use { socket ->
                opened.set(socket)
                // отменить могли раньше, чем сокет появился
                if (!continuation.isActive) return@use null
                socket.soTimeout = CONNECT_TIMEOUT_MS
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(resolve(host), port), CONNECT_TIMEOUT_MS)
                socket.getOutputStream().write(request)
                val reply = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                val input = socket.getInputStream()
                while (reply.size() < MAX_REPLY_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    reply.write(buffer, 0, read)
                }
                reply.toByteArray()
            }
        }.getOrNull()
        continuation.resume(reply)
    }
}
