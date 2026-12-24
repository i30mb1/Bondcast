package n7.bondcast.chat.twitch

import io.ktor.http.HttpMethod
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Награды и заказы в Helix: https://dev.twitch.tv/docs/api/reference/channel-points/. Не бросает, кроме отмены. */
internal class RewardsApi(private val session: TwitchSession, private val api: TwitchApi) {

    /** Все награды канала. Какие из них свои, Twitch говорит только отдельным запросом. */
    suspend fun rewards(): TwitchReply<List<TwitchReward>> {
        val own = when (val reply = list("only_manageable_rewards" to "true")) {
            is TwitchReply.Done -> reply.value.mapTo(HashSet()) { it.id }
            is TwitchReply.Refused -> return reply
            is TwitchReply.Failed -> return reply
        }
        return list().map { all -> all.map { it.copy(managed = it.id in own) } }
    }

    private suspend fun list(vararg query: Pair<String, String>): TwitchReply<List<TwitchReward>> =
        ask(HttpMethod.Get, REWARDS, query.toList()) { json -> json.array("data").objects().map(::reward) }

    suspend fun create(fields: RewardFields): TwitchReply<TwitchReward> =
        // иначе заказ закрывался бы сразу, и вернуть баллы было бы нельзя
        ask(HttpMethod.Post, REWARDS, emptyList(), body(fields) { put(SKIP_QUEUE, false) }, ::single)

    suspend fun change(rewardId: String, fields: RewardFields): TwitchReply<TwitchReward> =
        ask(HttpMethod.Patch, REWARDS, listOf("id" to rewardId), body(fields) { put(SKIP_QUEUE, false) }, ::single)

    suspend fun delete(rewardId: String): TwitchReply<Unit> = ask(HttpMethod.Delete, REWARDS, listOf("id" to rewardId)) { }

    suspend fun openOrders(rewardId: String): TwitchReply<List<TwitchRedemption>> {
        val all = LinkedHashMap<String, TwitchRedemption>()
        var after: String? = null
        // место следующей страницы Twitch называет и на последней, поэтому конец — это страница без заказов
        repeat(MAX_PAGES) {
            val query = listOfNotNull("reward_id" to rewardId, "status" to "UNFULFILLED", "first" to "50", after?.let { "after" to it })
            val page = when (val reply = ask(HttpMethod.Get, REDEMPTIONS, query) { redemptions(it) to it.optObj("pagination")?.optString("cursor") }) {
                is TwitchReply.Done -> reply.value
                is TwitchReply.Refused -> return reply
                is TwitchReply.Failed -> return reply
            }
            page.first.forEach { all[it.id] = it }
            after = page.second?.ifBlank { null }
            if (page.first.isEmpty() || after == null) return TwitchReply.Done(all.values.toList())
        }
        return TwitchReply.Done(all.values.toList())
    }

    suspend fun redemptions(rewardId: String, orderIds: List<String>): TwitchReply<List<TwitchRedemption>> =
        ask(HttpMethod.Get, REDEMPTIONS, listOf("reward_id" to rewardId) + orderIds.map { "id" to it }, parse = ::redemptions)
            .orIfGone(emptyList())

    suspend fun finish(rewardId: String, orderIds: List<String>, refund: Boolean): TwitchReply<Set<String>> = ask(
        HttpMethod.Patch,
        REDEMPTIONS,
        listOf("reward_id" to rewardId) + orderIds.map { "id" to it },
        buildJsonObject { put("status", if (refund) "CANCELED" else "FULFILLED") },
    ) { json -> json.array("data").objects().mapTo(LinkedHashSet<String>()) { it.string("id") } as Set<String> }
        // 404 — среди открытых нет ни одного
        .orIfGone(emptySet())

    private suspend fun <T> ask(
        method: HttpMethod,
        path: String,
        query: List<Pair<String, String>>,
        body: JsonObject? = null,
        parse: (JsonObject) -> T,
    ): TwitchReply<T> {
        try {
            val state = session.authState.value
            val userId = session.userId
            if (userId == null || (state as? TwitchAuthState.LoggedIn)?.scopes?.contains(TwitchConfig.SCOPE_REDEMPTIONS) != true) {
                return TwitchReply.Refused(RewardRefusal.LOGIN)
            }
            val token = session.accessToken() ?: return noToken()
            val all = listOf("broadcaster_id" to userId) + query
            var (code, text) = api.helix(method, path, token, all, body)
            if (code == 401) {
                val fresh = session.accessTokenInsteadOf(token) ?: return noToken()
                api.helix(method, path, fresh, all, body).let { (again, reply) ->
                    code = again
                    text = reply
                }
            }
            if (code in 200..299) return TwitchReply.Done(parse(if (text.isBlank()) JsonObject(emptyMap()) else parseObject(text)))
            return refusal(code, text)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return TwitchReply.Failed(e.toString())
        }
    }

    /** Обновить токен не вышло: либо Twitch закрыл вход, либо просто нет сети. */
    private fun noToken(): TwitchReply<Nothing> =
        if (session.userId == null) TwitchReply.Refused(RewardRefusal.LOGIN) else TwitchReply.Failed("токен Twitch не обновился")

    private fun refusal(code: Int, text: String): TwitchReply<Nothing> {
        val message = runCatching { parseObject(text).optString("message") }.getOrDefault("").lowercase()
        return when (code) {
            400 -> TwitchReply.Refused(badRequest(message))
            401 -> TwitchReply.Refused(RewardRefusal.LOGIN)
            403 -> TwitchReply.Refused(if ("partner" in message || "affiliate" in message) RewardRefusal.NO_POINTS else RewardRefusal.NOT_OURS)
            404 -> TwitchReply.Refused(RewardRefusal.GONE)
            else -> TwitchReply.Failed("код $code")
        }
    }

    /** Отдельных кодов у этих отказов нет, а слова Twitch пишет то фразой, то вида CREATE_CUSTOM_REWARD_DUPLICATE_REWARD. */
    private fun badRequest(message: String): RewardRefusal {
        val words = message.replace('_', ' ')
        return when {
            "automod" in words || "moderation" in words -> RewardRefusal.REJECTED
            "duplicate" in words || "unique" in words || "already" in words -> RewardRefusal.TITLE_TAKEN
            "too many" in words || "maximum number" in words || "max rewards" in words -> RewardRefusal.NO_ROOM
            else -> RewardRefusal.BAD
        }
    }

    private fun <T> TwitchReply<T>.orIfGone(value: T): TwitchReply<T> =
        if (this == TwitchReply.Refused(RewardRefusal.GONE)) TwitchReply.Done(value) else this

    private inline fun <T, R> TwitchReply<T>.map(block: (T) -> R): TwitchReply<R> = when (this) {
        is TwitchReply.Done -> TwitchReply.Done(block(value))
        is TwitchReply.Refused -> this
        is TwitchReply.Failed -> this
    }

    private fun body(fields: RewardFields, more: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        fields.title?.let { put("title", it) }
        fields.cost?.let { put("cost", it) }
        fields.enabled?.let { put("is_enabled", it) }
        fields.prompt?.let { put("prompt", it) }
        fields.color?.let { put("background_color", it) }
        fields.input?.let { put("is_user_input_required", it) }
        limit("is_global_cooldown_enabled", "global_cooldown_seconds", fields.cooldownSec)
        limit("is_max_per_stream_enabled", "max_per_stream", fields.maxPerStream)
        limit("is_max_per_user_per_stream_enabled", "max_per_user_per_stream", fields.maxPerUser)
        more()
    }

    /** Twitch меняет их только парой: без второго поля предел молча выключится. А ноль в числе он не берёт. */
    private fun JsonObjectBuilder.limit(flag: String, name: String, value: Int?) {
        if (value == null) return
        put(flag, value > 0)
        if (value > 0) put(name, value)
    }

    private fun single(json: JsonObject): TwitchReward = reward(json.array("data").objects().single()).copy(managed = true)

    private fun redemptions(json: JsonObject): List<TwitchRedemption> = json.array("data").objects().map {
        TwitchRedemption(
            id = it.string("id"),
            userName = it.optString("user_name").ifBlank { it.optString("user_login") },
            cost = it.optObj("reward")?.optInt("cost", 0) ?: 0,
            // без времени нельзя решить, играть заказ или возвращать за него баллы
            redeemedAtMs = requireNotNull(it.optTimeMs("redeemed_at")) { "нет redeemed_at" },
            status = when (it.string("status")) {
                "CANCELED" -> RedemptionStatus.REFUNDED
                "FULFILLED" -> RedemptionStatus.CLOSED
                else -> RedemptionStatus.OPEN
            },
        )
    }

    companion object {
        private const val REWARDS = "channel_points/custom_rewards"
        private const val REDEMPTIONS = "channel_points/custom_rewards/redemptions"
        private const val SKIP_QUEUE = "should_redemptions_skip_request_queue"
        private const val MAX_PAGES = 40

        /** Награда из Helix или из события: в событии те же пределы названы короче. Своя ли она, тут не сказано. */
        fun reward(json: JsonObject): TwitchReward = TwitchReward(
            id = json.string("id"),
            title = json.optString("title"),
            cost = json.optInt("cost", 0),
            enabled = json.flag("is_enabled"),
            prompt = json.optString("prompt"),
            color = json.optString("background_color"),
            input = json.flag("is_user_input_required"),
            paused = json.flag("is_paused"),
            cooldownSec = json.limit("global_cooldown_setting", "global_cooldown_seconds") ?: json.limit("global_cooldown", "seconds") ?: 0,
            maxPerStream = json.limit("max_per_stream_setting", "max_per_stream") ?: json.limit("max_per_stream", "value") ?: 0,
            maxPerUser = json.limit("max_per_user_per_stream_setting", "max_per_user_per_stream") ?: json.limit("max_per_user_per_stream", "value") ?: 0,
            image = json.optObj("image")?.let { image -> image.optString("url_4x").ifBlank { image.optString("url_2x") } }?.ifBlank { null },
        )

        private fun JsonObject.limit(key: String, name: String): Int? =
            optObj(key)?.let { if (it.flag("is_enabled")) it.optInt(name, 0) else 0 }

        private fun JsonObject.flag(key: String): Boolean = (get(key) as? JsonPrimitive)?.content == "true"
    }
}
