package n7.bondcast.chat.twitch

import kotlinx.serialization.json.JsonObject

/** Желаемая подписка EventSub — хранится в реестре и переигрывается на реконнекте. */
internal data class EventSubSubscription(
    val type: String,
    val version: String,
    val condition: JsonObject,
    /** Кто подписывается: сессия EventSub принимает подписки только одного пользователя. */
    val userId: String,
) {
    /** Ключ для дедупа реестра. */
    val key: String get() = "$userId:$type:$version:$condition"
}

/**
 * Входящее уведомление: тип подписки + сырое тело события.
 *
 * @param messageId у повторной доставки тот же. @param sentAtMs когда отправил Twitch, по его часам; null — не сказал.
 */
internal data class EventSubNotification(
    val type: String,
    val event: JsonObject,
    val messageId: String = "",
    val sentAtMs: Long? = null,
)
