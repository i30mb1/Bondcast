package n7.bondcast.home

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/** Настоящие сокеты. */
class TcpExchangeTest {

    private suspend fun exchange(port: Int, open: () -> Socket = ::Socket) =
        tcpExchange("127.0.0.1", port, "вопрос".toByteArray(), open, InetAddress::getByName)

    private fun server(answer: (Socket) -> Unit): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) { runCatching { while (true) server.accept().use(answer) } }
        return server
    }

    @Test
    fun `отправляет вопрос и читает ответ до конца`() = runBlocking {
        server { socket ->
            val asked = ByteArray("вопрос".toByteArray().size).also { socket.getInputStream().read(it) }
            socket.getOutputStream().write(asked)
            Thread.sleep(50)
            socket.getOutputStream().write(" ответ".toByteArray())
        }.use { assertEquals("вопрос ответ", exchange(it.localPort)?.decodeToString()) }
    }

    @Test
    fun `порт закрыт и ответа нет`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(null, exchange(port))
    }

    @Test
    fun `чужое устройство шлёт без конца и телефон не захлёбывается`() = runBlocking {
        server { socket -> while (true) socket.getOutputStream().write(ByteArray(4096)) }.use { server ->
            val reply = exchange(server.localPort)
            assertTrue(reply == null || reply.size <= MAX_REPLY_BYTES + 1024, "${reply?.size}")
        }
    }

    @Test
    fun `молчащее соединение бросаем вовремя и закрываем`() = runBlocking {
        val sockets = ArrayList<Socket>()
        server { Thread.sleep(60_000) }.use { server ->
            val (reply, took) = measureTimedValue {
                withTimeoutOrNull(200) { exchange(server.localPort) { Socket().also(sockets::add) } }
            }
            assertEquals(null, reply)
            assertTrue(took.inWholeMilliseconds < 1_000, "$took")
            assertTrue(sockets.single().isClosed)
        }
    }
}
