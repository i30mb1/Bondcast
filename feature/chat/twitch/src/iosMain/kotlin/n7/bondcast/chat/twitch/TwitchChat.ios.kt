package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import n7.bondcast.secrets.secretStore

/*
 * Фабрика iOS: без Context, токены — в Keychain, транспорт — NSURLSession (движок Darwin).
 * Логин тот же Device Code Flow, что на Android: браузер не нужен, приложение показывает
 * код из TwitchAuthState.AwaitingCode и ссылку twitch.tv/activate.
 */

public fun twitchChat(clientId: String = TwitchConfig.CLIENT_ID): TwitchChat =
    twitchChat(darwinHttp(), secretStore(KEYCHAIN_SERVICE), clientId)

public fun twitchSession(clientId: String = TwitchConfig.CLIENT_ID): TwitchSession =
    twitchSession(darwinHttp(), secretStore(KEYCHAIN_SERVICE), clientId)

private fun darwinHttp(): HttpClient = HttpClient(Darwin) {
    install(WebSockets) { pingIntervalMillis = EventSubConnection.PING_MILLIS }
}

private const val KEYCHAIN_SERVICE = "n7.bondcast.twitch"
