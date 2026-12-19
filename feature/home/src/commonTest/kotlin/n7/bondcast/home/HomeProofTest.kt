package n7.bondcast.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeProofTest {

    private val nonce = "0123456789abcdef0123456789abcdef"
    private val body = """{"home":["192.168.31.133"]}"""
    private val proof = HomeProof("пароль", nonce, timeMs = 1_700_000_000_000)

    private fun signed(sign: String, body: String = this.body) =
        "HTTP/1.1 200 OK\r\nX-Bondcast-Sign: $sign\r\nContent-Length: ${body.length}\r\n\r\n$body".encodeToByteArray()

    @Test
    fun `вопрос и ответ подписаны так же как на сервере`() {
        // числа посчитаны Node, то же ответное — в server-stream-telemetry home.test.js
        val request = proof.request("192.168.31.133", 5000).decodeToString()
        assertTrue(request.startsWith("POST /v1/home HTTP/1.1\r\nHost: 192.168.31.133:5000\r\n"))
        assertTrue("X-Bondcast-Sign: 014be0c2f503b9725cc4e96b689746c1c1110ed6f698ea8884d6c1c2e3282eef\r\n" in request)
        assertTrue(request.endsWith("\r\n\r\n$nonce"))
        assertEquals(
            HomeAnswer.Ours(listOf("192.168.31.133")),
            proof.read(signed("9de4462baf7c1e76dd1804b6808b7ed0d220bb121139a9e1722d60e0102990f8")),
        )
    }

    @Test
    fun `сам пароль по сети не ходит`() {
        assertFalse("пароль" in proof.request("192.168.31.133", 5000).decodeToString())
        assertFalse("пароль" in HomeServer(listOf(HOME), OUTSIDE, 5000, "пароль").toString())
    }

    @Test
    fun `чужому устройству не верим что бы оно ни ответило`() {
        val ownSign = proof.request(HOME, 5000).decodeToString().substringAfter("X-Bondcast-Sign: ").substringBefore("\r\n")
        val strangers = listOf(
            "HTTP/1.1 200 OK\r\n\r\n<html>роутер</html>".encodeToByteArray(),
            "HTTP/1.1 200 OK\r\n\r\n$body".encodeToByteArray(),
            signed(""),
            signed("0".repeat(64)),
            // вернули телефону его же подпись
            signed(ownSign),
            // ответ знающего другой пароль
            reply(body, nonce, "чужой"),
            // настоящий ответ, подсмотренный раньше: число в нём другое
            reply(body, "f".repeat(32), "пароль"),
            // настоящая подпись, а адреса подменили
            signed("9de4462baf7c1e76dd1804b6808b7ed0d220bb121139a9e1722d60e0102990f8", """{"home":["192.168.31.66"]}"""),
            byteArrayOf(0, -1, 22, 3, 1),
            // камера или роутер просят войти
            "HTTP/1.1 401 Unauthorized\r\nwww-authenticate: Basic realm=\"cam\"\r\n\r\n".encodeToByteArray(),
        )
        for (answer in strangers) assertEquals(HomeAnswer.Stranger, proof.read(answer), answer.decodeToString())
        assertEquals(HomeAnswer.Silent, proof.read(null))
        assertEquals(HomeAnswer.Silent, proof.read(ByteArray(0)))
    }

    @Test
    fun `пароль на сервере сменили и это не молчание`() {
        // так отвечает server-stream-telemetry ingest.js на чужую подпись
        val refusal = "HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nCache-Control: no-store\r\n\r\n"
        assertEquals(HomeAnswer.WrongPassword, proof.read(refusal.encodeToByteArray()))
    }

    @Test
    fun `домашними бывают только частные адреса`() {
        assertEquals(listOf("192.168.1.5", "10.0.0.2", "172.31.0.1"), homeAddresses(" 192.168.1.5, 10.0.0.2;192.168.1.5 172.31.0.1"))
        assertEquals(emptyList(), homeAddresses("8.8.8.8,172.32.0.1,my-pc,fe80::1,127.0.0.1,192.168.1,192.168.1.999,+10.0.0.1,"))
        assertEquals(4, homeAddresses(List(9) { "10.0.0.$it" }).size)
    }
}
