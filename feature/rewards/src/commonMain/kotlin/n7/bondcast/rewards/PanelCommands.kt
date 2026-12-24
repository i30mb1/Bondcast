package n7.bondcast.rewards

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import n7.bondcast.chat.twitch.RewardFields
import n7.bondcast.chat.twitch.TwitchReply
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.TwitchRewards
import n7.bondcast.logging.Log

/**
 * Команды панели: docs/memes.md, «Команды». Панель повторяет команду, пока не получит результат, поэтому номера с
 * результатами живут на диске: выполненная второй раз не выполняется и после перезапуска. Зовут из одного потока — того же,
 * на котором работает [scope].
 */
internal class PanelCommands(
    private val scope: CoroutineScope,
    private val files: DeskFiles,
    private val twitch: TwitchRewards,
    private val payback: Payback,
) {
    /** Все взятые команды, новые в конце; null — взята, но не закончена. */
    private val taken = LinkedHashMap<String, JsonObject?>()
    private val running = HashSet<String>()
    private val queue = Channel<JsonObject>(Channel.UNLIMITED)

    private val unsent = MutableStateFlow<List<JsonObject>>(emptyList())

    /** Результаты, о которых панель ещё не знает. */
    val results: StateFlow<List<JsonObject>> = unsent.asStateFlow()

    val isBusy: Boolean get() = running.isNotEmpty()

    suspend fun start() {
        files.loadCommands().forEach { taken[it.id] = it.result }
        scope.launch { for (command in queue) run(command) }
    }

    fun accept(commands: List<JsonObject>) = commands.forEach { command ->
        val id = command.text("id")?.takeIf(ID::matches) ?: return@forEach
        val result = taken[id]
        when {
            id in running -> Unit
            // ответ до панели не дошёл
            result != null -> unsent.update { if (result in it) it else it + result }
            else -> {
                running += id
                queue.trySend(command)
            }
        }
    }

    /** Панель эти результаты получила. */
    fun delivered(results: List<JsonObject>) = unsent.update { it - results.toSet() }

    private suspend fun run(command: JsonObject) {
        val id = command.text("id").orEmpty()
        val kind = command.text("do").orEmpty()
        // в прошлый раз приложение закрыли посередине
        val isAgain = id in taken
        remember(id, null)
        val answer = try {
            perform(kind, command, isAgain)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "команда $kind не выполнена", e)
            Answer("twitch")
        }
        Log.i(TAG, "команда $kind: ${answer.code ?: "готово"}")
        val result = answer.toJson(id)
        remember(id, result)
        running -= id
        unsent.update { it + result }
    }

    private suspend fun remember(id: String, result: JsonObject?) {
        taken[id] = result
        if (taken.size > KEEP) taken.remove(taken.keys.first())
        files.save(taken.map { (id, result) -> SavedCommand(id, result) })
    }

    /** @param code код отказа; null — всё вышло. */
    private class Answer(val code: String? = null, val reward: TwitchReward? = null) {
        fun toJson(id: String): JsonObject = buildJsonObject {
            put("id", id)
            put("ok", code == null)
            if (code == null) put("reward", reward?.let(PanelJson::reward) ?: JsonNull) else put("code", code)
        }
    }

    private suspend fun perform(kind: String, command: JsonObject, isAgain: Boolean): Answer {
        val reward = command.text("reward")
        return when {
            kind == "reload" -> twitch.reload().answer { null }
            kind == "create" -> create(command.fields())
            kind == "update" && reward != null -> twitch.change(reward, command.fields()).answer { it }
            kind == "delete" && reward != null -> delete(reward, isAgain)
            kind == "refund" -> {
                val ids = (command["orders"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content }
                if (ids.isEmpty()) Answer("bad") else Answer(payback.refund(ids.distinct()).firstOrNull { it != null })
            }
            else -> Answer("bad")
        }
    }

    private suspend fun create(fields: RewardFields): Answer {
        val title = fields.title?.trim()
        if (title.isNullOrEmpty() || fields.cost == null) return Answer("bad")
        val all = when (val reply = twitch.reload()) {
            is TwitchReply.Done -> reply.value
            else -> return reply.answer { null }
        }
        // такая у нас уже есть — значит, прошлый ответ потерялся
        val made = all.firstOrNull { it.managed && it.title.trim().equals(title, ignoreCase = true) }
        val reply = if (made == null) twitch.create(fields) else twitch.change(made.id, fields)
        return reply.answer { it }
    }

    private suspend fun delete(rewardId: String, isAgain: Boolean): Answer {
        val all = when (val reply = twitch.reload()) {
            is TwitchReply.Done -> reply.value
            else -> return reply.answer { null }
        }
        // при повторе её нет, потому что удалили мы сами
        val reward = all.firstOrNull { it.id == rewardId } ?: return Answer(if (isAgain) null else "gone")
        if (!reward.managed) return Answer("not_ours")
        // пока разбираем заказы, новых быть не должно: их баллы Twitch при удалении не вернёт
        if (reward.enabled) twitch.change(rewardId, RewardFields(enabled = false)).answer { it }.let { if (it.code != null) return it }
        val answer = payback.empty(reward)?.let { Answer(it) } ?: twitch.delete(rewardId).answer { null }
        if (answer.code != null && reward.enabled) twitch.change(rewardId, RewardFields(enabled = true))
        return answer
    }

    private fun <T> TwitchReply<T>.answer(reward: (T) -> TwitchReward?): Answer = when (this) {
        is TwitchReply.Done -> Answer(reward = reward(value))
        is TwitchReply.Refused -> Answer(why.code)
        is TwitchReply.Failed -> Answer("twitch")
    }

    private fun JsonObject.fields() = RewardFields(
        title = text("title"),
        cost = number("cost"),
        enabled = flag("enabled"),
        prompt = text("prompt"),
        color = text("color"),
        input = flag("input"),
        cooldownSec = number("cooldownSec"),
        maxPerStream = number("maxPerStream"),
        maxPerUser = number("maxPerUser"),
    )

    private fun JsonObject.number(key: String): Int? = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun JsonObject.flag(key: String): Boolean? = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private companion object {
        const val TAG = "Rewards"
        const val KEEP = 200
        val ID = Regex("[0-9a-f]{32}")
    }
}
