package n7.bondcast.donations

import io.ktor.http.URLBuilder
import io.ktor.http.parseQueryString
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readFully
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.logging.Log
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal sealed interface LoginAnswer {
    data class Key(val token: String) : LoginAnswer
    data object Refused : LoginAnswer

    /** Время вышло, а человек так и не вернулся. */
    data object Abandoned : LoginAnswer

    /** Страница не открылась. */
    data object Nothing : LoginAnswer
}

/**
 * Куда DonationAlerts возвращает человека после входа: страница, которую телефон на это время открывает сам себе. Ключ
 * приходит в части адреса после решётки, её видит только сама страница, она его и передаёт.
 *
 * @param port тот же, что у панели: адрес возврата у приложения в DonationAlerts один на всех. @param wait сколько ждём человека.
 */
internal class LoginPage(private val appId: String, private val port: Int = 8081, private val wait: Duration = 10.minutes) {

    suspend fun ask(open: (url: String) -> Unit): LoginAnswer {
        // чужая страница могла бы подсунуть ключ от своего аккаунта, но этого слова она не знает
        val word = List(WORD_LENGTH) { LETTERS.random(Random.Default) }.joinToString("")
        val closing = Job()
        // на iPhone он всё время ожидания занимает поток, а в Default их всего по числу ядер
        val selector = SelectorManager(Dispatchers.IO + closing)
        return try {
            aSocket(selector).tcp().bind("127.0.0.1", port) { reuseAddress = true }.use { server ->
                coroutineScope {
                    val answer = CompletableDeferred<LoginAnswer>()
                    // браузер открывает соединения и про запас, поэтому ни одно не должно задерживать остальные
                    launch {
                        while (true) {
                            val browser = server.accept()
                            // сразу, не дожидаясь очереди: отменённый до первого шага не закрыл бы соединение, и на iPhone его ждали бы ниже вечно
                            launch(start = CoroutineStart.UNDISPATCHED) { serve(browser, word, answer) }
                        }
                    }
                    open(address(word))
                    withTimeoutOrNull(wait) { answer.await() }.also { coroutineContext.cancelChildren() } ?: LoginAnswer.Abandoned
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "страница входа не открылась", e)
            LoginAnswer.Nothing
        } finally {
            selector.close()
            // сокет закрывается позже, чем close() вернётся: не дождись — и следующий вход застанет порт занятым
            closing.complete()
            withContext(NonCancellable) { closing.join() }
        }
    }

    private fun address(word: String): String = URLBuilder("https://www.donationalerts.com/oauth/authorize").apply {
        parameters.append("client_id", appId)
        parameters.append("redirect_uri", "http://127.0.0.1:8081$PATH")
        parameters.append("response_type", "token")
        parameters.append("scope", SCOPES)
        parameters.append("state", word)
    }.buildString()

    private suspend fun serve(browser: Socket, word: String, answer: CompletableDeferred<LoginAnswer>) {
        try {
            withTimeoutOrNull(REQUEST) {
                val input = browser.openReadChannel()
                val output = browser.openWriteChannel()
                val request = input.readUTF8Line(MAX_LINE).orEmpty()
                var length = 0
                while (true) {
                    val header = input.readUTF8Line(MAX_LINE)?.ifEmpty { null } ?: break
                    if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: 0
                }
                var got: LoginAnswer? = null
                val (status, page) = when {
                    request.startsWith("GET $PATH") -> "200 OK" to PAGE
                    request.startsWith("POST $PATH ") && length in 1..MAX_LINE -> {
                        got = read(ByteArray(length).also { input.readFully(it) }.decodeToString(), word)
                        if (got == null) "403 Forbidden" to "" else "200 OK" to ""
                    }
                    else -> "404 Not Found" to ""
                }
                val body = page.encodeToByteArray()
                output.writeStringUtf8(
                    "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
                        "Cache-Control: no-store\r\nConnection: close\r\n\r\n$page",
                )
                output.flushAndClose()
                // только после ответа: с ключом сервер закрывается, а страница должна успеть сказать «готово»
                got?.let(answer::complete)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "браузер ушёл, не договорив: ${e.message}")
        } finally {
            browser.close()
        }
    }

    /** null — это не ответ на наш вход. */
    private fun read(text: String, word: String): LoginAnswer? {
        val given = parseQueryString(text)
        if (given["state"] != word) return null
        return given["access_token"]?.takeIf { it.isNotEmpty() }?.let(LoginAnswer::Key) ?: LoginAnswer.Refused
    }

    private companion object {
        const val TAG = "Donations"
        const val PATH = "/donations"
        const val SCOPES = "oauth-user-show oauth-donation-subscribe oauth-donation-index oauth-goal-subscribe"
        const val WORD_LENGTH = 32
        const val MAX_LINE = 16_384
        val LETTERS = ('a'..'z') + ('0'..'9')
        val REQUEST = 20.seconds

        val PAGE = """
            <!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Bondcast</title>
            <style>body{margin:0;height:100vh;display:grid;place-items:center;background:#0e0e10;color:#fff;font:600 22px system-ui;text-align:center}</style>
            <p id="t">Секунду…</p>
            <script>
            var t=document.getElementById('t'),a=(location.hash||location.search).slice(1);
            history.replaceState(null,'',location.pathname);
            fetch('$PATH',{method:'POST',body:a}).then(function(r){
              t.textContent=!r.ok?'Не получилось. Начните вход заново в Bondcast':
                a.indexOf('access_token=')<0?'Вход отменён. Вернитесь в Bondcast':'Готово. Вернитесь в Bondcast'
            }).catch(function(){t.textContent='Не получилось. Начните вход заново в Bondcast'})
            </script></html>
        """.trimIndent()
    }
}
