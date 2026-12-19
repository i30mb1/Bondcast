package n7.bondcast.telemetry

import n7.bondcast.settings.StreamSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class TextCleanerTest {

    private val cleaner = TextCleaner(
        StreamSettings(
            host = "Home.duckdns.org",
            srtlaHost = "pc",
            streamName = "улица",
            passphrase = "тайна1234",
            obsPassword = "obspass99",
            telemetryPassword = "k7m2pqrs",
        ),
    )

    private fun check(from: String, to: String) = assertEquals(to, cleaner.clean(from))

    @Test
    fun `адреса в любом виде вырезаны`() {
        check("failed to connect to /93.184.216.34:10080", "failed to connect to /***")
        check("no route to 2a02:6b8::2:242 now", "no route to *** now")
        check("srt://1.2.3.4:10080?streamid=x refused", "*** refused")
        check("Unable to resolve host \"home.duckdns.org\".", "Unable to resolve host \"***\".")
        check("lookup srv7.example.com: timeout", "lookup ***: timeout")
        check("host pc is down", "host *** is down")
    }

    @Test
    fun `имя потока и пароли вырезаны`() {
        check("live/улица занято", "live/*** занято")
        check("key тайна1234 obspass99 k7m2pqrs", "key *** *** ***")
    }

    @Test
    fun `сам смысл ошибки остаётся`() {
        check("java.net.ConnectException: Connection timed out", "java.net.ConnectException: Connection timed out")
        check("SRT error 1002, latency 1000 ms", "SRT error 1002, latency 1000 ms")
    }

    @Test
    fun `длинный текст обрезан`() = assertEquals(200, cleaner.clean("а".repeat(5_000)).length)
}
