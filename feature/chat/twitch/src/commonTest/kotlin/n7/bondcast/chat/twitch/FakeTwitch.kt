package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.encodedPath
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.Volatile
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.server.websocket.WebSockets as ServerWebSockets

/** Поддельный Twitch: Helix и EventSub на своём порту. Что и когда прислать, решает тест. */
internal class FakeTwitch {

    /** Подключения клиента по порядку; welcome уже отправлен. */
    val connections = Channel<Connection>(Channel.UNLIMITED)

    /** Созданные подписки: сессия → тип. */
    val subscriptions = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    /** Сети нет: запросы к Helix падают, как без связи. */
    @Volatile
    var offline = false

    /** Держит приветствие: соединение уже открыто, а сервер ещё не готов. */
    val welcomeAllowed = MutableStateFlow(true)

    /** Сколько раз приложение подключалось. */
    val opened = MutableStateFlow(0)

    /** Кто войдёт по коду. */
    @Volatile
    var account = SELF

    /** Какие права даёт вход. */
    @Volatile
    var scopes = listOf("user:read:chat")

    /** Человек ещё не подтвердил код; null — подтверждает сразу, иначе — ответ Twitch вместо токена. */
    @Volatile
    var tokenRefusal: String? = null

    /** Twitch сломан: ответ с этим кодом вместо токена. */
    @Volatile
    var tokenOutage: HttpStatusCode? = null

    /** Держит ответ с токеном: просьба дошла, прежний refresh-токен погашен, а новый ещё в пути. */
    val tokenAllowed = MutableStateFlow(true)

    /** Сколько раз просили токен. */
    val tokenAsked = MutableStateFlow(0)

    /** Держит проверку токена. */
    val validateAllowed = MutableStateFlow(true)

    val validateAsked = MutableStateFlow(0)

    /** Отозванные токены. */
    val revoked = MutableStateFlow<List<String>>(emptyList())

    val points = FakePoints()
    val votes = FakeVotes()

    /** Разные токены при каждом обновлении: видно, каким пришли. */
    @Volatile
    var tokenSuffix = ""

    /** Код отказа на подписку этого типа; null — принять. */
    @Volatile
    var refusal: (type: String) -> HttpStatusCode? = { null }

    /** Все дошедшие просьбы о подписке, и отклонённые тоже: сессия → тип. */
    val asked = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    /** Чья сессия: по первой подписке. Чужих подписок в ней Twitch не принимает. */
    private val owners = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Сеть моргнёт на первой же попытке подписаться. */
    @Volatile
    var dropNextSubscription = false

    private var port = 0
    private val server: EmbeddedServer<*, *> = embeddedServer(CIO, port = 0) {
        install(ServerWebSockets)
        routing {
            webSocket("/ws") {
                val connection = Connection("s-${opened.value + 1}", this)
                opened.update { it + 1 }
                welcomeAllowed.first { it }
                send(Frame.Text(welcome(connection.id)))
                connections.send(connection)
                try {
                    for (frame in incoming) Unit
                } finally {
                    connection.gone.value = true
                }
            }
            // вход по коду: человек «подтверждает» его сразу
            post("/oauth2/device") {
                call.respondText(
                    """{"device_code":"dev","user_code":"ABCD","verification_uri":"https://www.twitch.tv/activate","expires_in":60,"interval":0}""",
                    ContentType.Application.Json,
                )
            }
            post("/oauth2/revoke") {
                revoked.update { it + call.receiveParameters()["token"].orEmpty() }
                call.respondText("")
            }
            post("/oauth2/token") {
                tokenAsked.update { it + 1 }
                tokenAllowed.first { it }
                tokenOutage?.let { return@post call.respondText("<html>502</html>", ContentType.Text.Html, it) }
                tokenRefusal?.let { return@post call.respondText("""{"status":400,"message":"$it"}""", ContentType.Application.Json, HttpStatusCode.BadRequest) }
                call.respondText("""{"access_token":"$TOKEN$account$tokenSuffix","refresh_token":"r","expires_in":3600,"scope":[${scopes.joinToString { "\"$it\"" }}]}""", ContentType.Application.Json)
            }
            get("/oauth2/validate") {
                validateAsked.update { it + 1 }
                validateAllowed.first { it }
                call.respondText("""{"login":"${if (account == SELF) "streamer" else "user$account"}","user_id":"$account","scopes":["user:read:chat"],"expires_in":3600}""", ContentType.Application.Json)
            }
            get("/helix/users") {
                val login = call.request.queryParameters["login"]
                call.respondText("""{"data":[{"id":"${if (login == null) SELF else GUEST}","login":"$login"}]}""", ContentType.Application.Json)
            }
            get("/helix/chat/badges/global") {
                call.respondText(
                    """{"data":[{"set_id":"moderator","versions":[{"id":"1","image_url_2x":"https://badges/mod"}]}]}""",
                    ContentType.Application.Json,
                )
            }
            points.install(this)
            votes.install(this)
            get("/helix/chat/badges") { call.respondText("""{"data":[]}""", ContentType.Application.Json) }
            post("/helix/eventsub/subscriptions") {
                val body = parseObject(call.receiveText())
                val request = body.obj("transport").string("session_id") to body.string("type")
                val condition = body.obj("condition")
                // у заказов за баллы в условии только канал, и он должен быть своим
                val subscriber = condition.optString("user_id").ifEmpty { condition.string("broadcaster_user_id") }
                val user = call.request.headers["Authorization"].orEmpty().removePrefix("Bearer $TOKEN")
                asked.update { it + request }
                owners.update { if (request.first in it) it else it + (request.first to user) }
                val status = when {
                    // websocket transport cannot have subscriptions created by different users
                    owners.value[request.first] != user || subscriber != user -> HttpStatusCode.BadRequest
                    else -> refusal(request.second) ?: HttpStatusCode.Accepted
                }
                if (status == HttpStatusCode.Accepted) subscriptions.update { it + request }
                call.respondText("{}", ContentType.Application.Json, status)
            }
        }
    }.start(wait = false)

    init {
        port = runBlocking { server.engine.resolvedConnectors().first().port }
    }

    val url: String get() = "ws://127.0.0.1:$port/ws"

    /** Клиент с движком платформы: запросы к Twitch уходят сюда, остальное — как в приложении. */
    val http: HttpClient = HttpClient { install(ClientWebSockets) }.also { client ->
        client.plugin(HttpSend).intercept { request ->
            if (request.url.host.endsWith("twitch.tv")) {
                if (offline) throw IOException("нет сети")
                if (dropNextSubscription && request.url.encodedPath.endsWith("/subscriptions")) {
                    dropNextSubscription = false
                    throw IOException("сеть моргнула")
                }
                request.url.protocol = URLProtocol.HTTP
                request.url.host = "127.0.0.1"
                request.url.port = port
            }
            execute(request)
        }
    }

    /** Ждёт, пока приложение подпишется на все события чата в сессии; [count] — по 4 на канал. */
    suspend fun awaitSubscribed(connection: Connection, count: Int = 4) {
        subscriptions.first { all -> all.count { it.first == connection.id } == count }
    }

    fun close() {
        http.close()
        server.stop(0, 0)
    }

    internal class Connection(val id: String, private val session: DefaultWebSocketServerSession) {
        /** Клиент ушёл с этого соединения. */
        val gone = MutableStateFlow(false)

        suspend fun send(json: String) = session.send(Frame.Text(json))

        /** Обрыв без прощания. */
        fun drop() = session.cancel()
    }

    internal companion object {
        /** Стример, вошедший в приложение. */
        const val SELF = "1"

        /** Чужой канал из настроек. */
        const val GUEST = "2"

        /** Токен доступа — это приставка и id пользователя: так сервер знает, кто просит. */
        const val TOKEN = "access-"

        fun welcome(id: String) =
            """{"metadata":{"message_id":"w","message_type":"session_welcome"},"payload":{"session":{"id":"$id","status":"connected","keepalive_timeout_seconds":10,"reconnect_url":null}}}"""

        const val KEEPALIVE = """{"metadata":{"message_id":"k","message_type":"session_keepalive"},"payload":{}}"""

        fun reconnect(url: String) =
            """{"metadata":{"message_id":"r","message_type":"session_reconnect"},"payload":{"session":{"id":"s","status":"reconnecting","reconnect_url":"$url"}}}"""

        /** Поля события как у Twitch: состав сверен с настоящим уведомлением channel.chat.message. */
        fun chat(
            id: String,
            text: String,
            fragments: String = text(text),
            author: String = "42",
            badges: String = "",
            channel: String = SELF,
        ) = event(
            "channel.chat.message",
            """"chatter_user_id":"$author","chatter_user_login":"user$author","chatter_user_name":"User$author","message_id":"$id",""" +
                """"message":{"text":${quoted(text)},"fragments":[$fragments]},"color":"#00FF7F","badges":[$badges],""" +
                """"message_type":"text","cheer":null,"reply":null,"channel_points_custom_reward_id":null""",
            channel,
        )

        fun text(text: String) = """{"type":"text","text":${quoted(text)},"cheermote":null,"emote":null,"mention":null}"""

        fun emote(id: String, name: String) =
            """{"type":"emote","text":"$name","cheermote":null,"emote":{"id":"$id","emote_set_id":"0","owner_id":"0","format":["static"]},"mention":null}"""

        fun mention(login: String, name: String) =
            """{"type":"mention","text":"@$name","cheermote":null,"emote":null,"mention":{"user_id":"7","user_name":"$name","user_login":"$login"}}"""

        fun delete(messageId: String) = event("channel.chat.message_delete", """"target_user_id":"42","message_id":"$messageId"""")

        fun ban(userId: String) = event("channel.chat.clear_user_messages", """"target_user_id":"$userId"""")

        fun clear() = event("channel.chat.clear", """"broadcaster_user_login":"streamer"""")

        /** У события те же пределы названы не так, как в Helix. */
        fun rewardChanged(kind: String, id: String, title: String, cost: Int = 100) = event(
            "channel.channel_points_custom_reward.$kind",
            """"id":"$id","is_enabled":true,"is_paused":false,"is_in_stock":true,"title":"$title","cost":$cost,"prompt":"",""" +
                """"is_user_input_required":false,"should_redemptions_skip_request_queue":false,"max_per_stream":{"is_enabled":true,"value":7},""" +
                """"max_per_user_per_stream":{"is_enabled":false,"value":3},"background_color":"#FA1ED2","image":null,""" +
                """"global_cooldown":{"is_enabled":true,"seconds":30},"cooldown_expires_at":null,"redemptions_redeemed_current_stream":null""",
        )

        /** Поля — из примера уведомления в документации Twitch. */
        fun redemption(id: String, reward: String = "r1", redeemedAt: String = "2026-12-24T10:15:28.5Z", sentAt: String = "2026-12-24T10:15:30.123456789Z") =
            """{"metadata":{"message_id":"m-$id","message_type":"notification","message_timestamp":"$sentAt",""" +
                """"subscription_type":"$REDEMPTION","subscription_version":"1"},"payload":{"subscription":{"id":"sub","type":"$REDEMPTION","version":"1"},""" +
                """"event":{"id":"$id","broadcaster_user_id":"$SELF","broadcaster_user_login":"streamer","broadcaster_user_name":"Streamer",""" +
                """"user_id":"42","user_login":"lena","user_name":"Лена","user_input":"Привет, \"друзья\"!","status":"unfulfilled",""" +
                """"reward":{"id":"$reward","title":"Вжух","cost":100,"prompt":""},"redeemed_at":"$redeemedAt"}}}"""

        const val REDEMPTION = "channel.channel_points_custom_reward_redemption.add"

        fun event(type: String, fields: String, channel: String = SELF) =
            """{"metadata":{"message_id":"n","message_type":"notification","subscription_type":"$type"},""" +
                """"payload":{"subscription":{"id":"sub","type":"$type","version":"1"},"event":{"broadcaster_user_id":"$channel",$fields}}}"""

        private fun quoted(text: String) = JsonPrimitive(text).toString()
    }
}
