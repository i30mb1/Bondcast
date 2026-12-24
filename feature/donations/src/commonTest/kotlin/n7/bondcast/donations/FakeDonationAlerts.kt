package n7.bondcast.donations

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import n7.bondcast.secrets.SecretStore

/** DonationAlerts на этом же компьютере: запросы и Centrifugo с теми же ответами, что в описании сервиса. */
internal class FakeDonationAlerts {

    val goodToken = "good"

    /** История, новые первыми. */
    val history = MutableStateFlow(emptyList<Long>())

    /** Сколько раз спросили стримера: по одному на каждое соединение. */
    val visits = MutableStateFlow(0)
    val listeners = MutableStateFlow(emptyList<DefaultWebSocketServerSession>())

    /** Каким кодом отвечать вместо дела. */
    var refusal: Int? = null

    /** Соединение живо, но ни на что не отвечает. */
    var isMute = false
    var pings = 0

    /** Оборвать соединение, пока телефон просит пропуск в канал: сам пропуск он получит. Один раз. */
    var breaksOnPass = false
    private var newest: DefaultWebSocketServerSession? = null
    private var clients = 0

    private val server = embeddedServer(CIO, port = 0) {
        install(WebSockets)
        routing {
            get("/user/oauth") {
                visits.update { it + 1 }
                call.answer { """{"data":{"id":7,"code":"lena","socket_connection_token":"сокет"}}""" }
            }
            get("/alerts/donations") {
                val page = call.parameters["page"]!!.toInt()
                call.answer { """{"data":[${history.value.drop((page - 1) * PAGE).take(PAGE).joinToString { donation(it) }}],"meta":{"current_page":$page}}""" }
            }
            post("/centrifuge/subscribe") {
                val asked = call.receiveText()
                if (breaksOnPass) {
                    breaksOnPass = false
                    newest?.close()
                    // телефон должен успеть узнать об обрыве
                    delay(200)
                }
                call.answer { """{"channels":[{"channel":"$CHANNEL","token":"${if ("\"c$clients\"" in asked) "пропуск" else "чужой"}"}]}""" }
            }
            webSocket("/ws") {
                newest = this
                for (frame in incoming) {
                    if (frame !is Frame.Text || isMute) continue
                    val text = frame.readText()
                    val id = Regex("\"id\":(\\d+)").find(text)!!.groupValues[1]
                    when {
                        "\"method\":7" in text -> outgoing.send(Frame.Text("""{"id":$id,"result":{}}""")).also { pings++ }
                        "\"method\":1" in text -> if ("пропуск" in text) {
                            // подтверждение и следом сообщение о входе — одним кадром, как умеет Centrifugo
                            outgoing.send(Frame.Text("""{"id":$id,"result":{}}""" + "\n" + """{"result":{"type":1,"channel":"$CHANNEL","data":{"info":{"user":"7"}}}}"""))
                            listeners.update { it + this }
                        } else {
                            outgoing.send(Frame.Text("""{"id":$id,"error":{"code":103,"message":"permission denied"}}"""))
                        }

                        "сокет" in text -> outgoing.send(Frame.Text("""{"id":$id,"result":{"client":"c${++clients}","version":"2.2.1"}}"""))
                    }
                }
            }
        }
    }.start(wait = false)

    suspend fun root(): String = "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}"

    suspend fun socketUrl(): String = root().replace("http", "ws") + "/ws"

    /** Дождаться [count]-го слушателя за всё время. */
    suspend fun listener(count: Int): DefaultWebSocketServerSession = listeners.first { it.size >= count }[count - 1]

    suspend fun push(id: Long, listener: Int = 1) {
        history.update { listOf(id) + it }
        listener(listener).outgoing.send(Frame.Text("""{"result":{"channel":"$CHANNEL","data":{"seq":1,"data":${donation(id)}}}}"""))
    }

    suspend fun drop(listener: Int) = listener(listener).close()

    fun stop() = server.stop(0, 0)

    private suspend fun ApplicationCall.answer(text: () -> String) {
        val code = refusal ?: if (request.header("Authorization") == "Bearer $goodToken") 200 else 401
        respondText(if (code == 200) text() else """{"message":"нет"}""", ContentType.Application.Json, HttpStatusCode.fromValue(code))
    }

    companion object {
        const val CHANNEL = "\$alerts:donation_7"
        const val PAGE = 3

        fun donation(id: Long): String =
            """{"id":$id,"name":"donation","username":"Лена","message_type":"text","message":"Привет №$id","amount":500,"currency":"RUB","is_shown":0,"shown_at":null}"""
    }
}

internal class FakeMemory : SecretStore {
    val saved = MutableStateFlow(emptyMap<String, String>())
    override fun read(key: String): String? = saved.value[key]
    override fun write(key: String, value: String) = saved.update { it + (key to value) }
    override fun clear(key: String) = saved.update { it - key }
}
