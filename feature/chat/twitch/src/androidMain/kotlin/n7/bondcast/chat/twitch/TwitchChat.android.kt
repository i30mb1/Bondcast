package n7.bondcast.chat.twitch

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import n7.bondcast.secrets.SecretStore
import n7.bondcast.secrets.secretStore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/*
 * Фабрики Android — те же сигнатуры, что до KMP: Context для хранилища токенов, OkHttpClient
 * как транспорт. Внутри OkHttp обёрнут в Ktor-клиент, на котором написан общий код.
 */

public fun twitchChat(context: Context, clientId: String = TwitchConfig.CLIENT_ID): TwitchChat {
    val okHttp = OkHttpClient.Builder()
        .pingInterval(EventSubConnection.PING_MILLIS, TimeUnit.MILLISECONDS)
        .build()
    return twitchChat(ktorOver(okHttp), secretStore(context), clientId)
}

public fun twitchSession(
    context: Context,
    okHttp: OkHttpClient,
    clientId: String = TwitchConfig.CLIENT_ID,
): TwitchSession = twitchSession(ktorOver(okHttp), secretStore(context), clientId)

/** Как бывший публичный конструктор EventSubConnection(session, okHttp, clientId). */
public fun EventSubConnection(
    session: TwitchSession,
    okHttp: OkHttpClient,
    clientId: String = TwitchConfig.CLIENT_ID,
): EventSubConnection = EventSubConnection(session, ktorOver(okHttp), clientId)

/** Шифрованные SharedPreferences «twitch_auth» — там же, где токены лежали до KMP. */
private fun secretStore(context: Context): SecretStore = secretStore(context, TokenStoreImpl.PREFS)

private fun ktorOver(okHttp: OkHttpClient): HttpClient = HttpClient(OkHttp) {
    engine {
        // ping сокета EventSub держит сам OkHttp: полумёртвый линк всплывёт обрывом
        preconfigured = okHttp.newBuilder()
            .pingInterval(EventSubConnection.PING_MILLIS, TimeUnit.MILLISECONDS)
            .build()
    }
    install(WebSockets) { pingIntervalMillis = EventSubConnection.PING_MILLIS }
}
