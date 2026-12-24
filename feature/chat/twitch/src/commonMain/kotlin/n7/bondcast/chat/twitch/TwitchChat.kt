package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import n7.bondcast.chat.ChatSource

/**
 * Сборка Twitch-стороны чата на одном общем HTTP-клиенте: сессия (DCF), мультиплекс-EventSub
 * и агностичный [source]. Наружу отдаёт только площадко-нейтральные типы, чтобы HTTP-стек
 * не протекал в app-модуль. Создаётся платформенной фабрикой `twitchChat(...)`.
 */
public class TwitchChat internal constructor(
    public val session: TwitchSession,
    public val eventSub: EventSubConnection,
    public val source: ChatSource,
    public val viewers: TwitchViewersMonitor,
    public val rewards: TwitchRewards,
)

/** Общая сборка: [http] — с плагином WebSockets, [store] — платформенное хранилище токенов. */
internal fun twitchChat(http: HttpClient, store: SecretStore, clientId: String): TwitchChat {
    val session = twitchSession(http, store, clientId)
    val eventSub = EventSubConnection(session, http, clientId)
    val source = twitchChatSource(session, eventSub)
    val viewers = twitchViewersMonitor(session)
    val rewards = twitchRewards(session, eventSub, TwitchApi(http, clientId))
    return TwitchChat(session, eventSub, source, viewers, rewards)
}
