package n7.bondcast.rewards

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import n7.bondcast.chat.twitch.RedemptionStatus
import n7.bondcast.chat.twitch.RewardFields
import n7.bondcast.chat.twitch.RewardRefusal
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchChannel
import n7.bondcast.chat.twitch.TwitchRedemption
import n7.bondcast.chat.twitch.TwitchReply
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.TwitchRewardOrder
import n7.bondcast.chat.twitch.TwitchRewards
import n7.bondcast.memes.AirState
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.MemeFate
import n7.bondcast.memes.MemeOutcome
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.MemesState
import n7.bondcast.memes.RewardInfo
import n7.bondcast.memes.RewardOrder
import n7.bondcast.settings.StreamSettings
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.SYSTEM
import okio.Sink
import kotlin.random.Random

internal const val START = 1_800_000_000_000L
internal const val SECOND = 1_000L
internal const val MINUTE = 60_000L

/** Баллы канала в памяти. Правила — как у Twitch: чужую награду не тронуть, закрытый заказ не вернуть. */
internal class FakeTwitch(private val now: () -> Long) : TwitchRewards {

    override val access = MutableStateFlow(TwitchAccess.READY)
    override val channel = MutableStateFlow<TwitchChannel?>(TwitchChannel("1", "kanal"))
    override val rewards = MutableStateFlow<List<TwitchReward>?>(
        listOf(
            TwitchReward("ours", "Вжух", 100, enabled = true, managed = true),
            TwitchReward("sign", "Роспись", 5_000, enabled = true, managed = true),
            TwitchReward("alien", "Старый мем", 100, enabled = true),
        ),
    )
    override val orders = MutableSharedFlow<TwitchRewardOrder>(extraBufferCapacity = 100)
    override val connections = MutableStateFlow(1)

    class Kept(val rewardId: String, val at: Long, val user: String) {
        var status = RedemptionStatus.OPEN
    }

    val kept = LinkedHashMap<String, Kept>()

    /** Просьбы, меняющие что-то на Twitch. */
    val log = ArrayList<String>()
    var isDown = false

    /** Этим заказам Twitch отказывает, хотя они открыты. */
    var stubborn = emptySet<String>()

    /** Новый заказ виден в списке незакрытых не сразу. */
    var lagMs = 0L

    /** Просьба дошла, а ответ — нет, пока не отпустят. */
    var hold: CompletableDeferred<Unit>? = null

    val refunded get() = kept.filterValues { it.status == RedemptionStatus.REFUNDED }.keys.toList()
    val closed get() = kept.filterValues { it.status == RedemptionStatus.CLOSED }.keys.toList()

    /** Зритель потратил баллы, а событие потерялось. */
    fun keep(id: String, rewardId: String = "ours", agoMs: Long = 0) {
        kept[id] = Kept(rewardId, now() - agoMs, "Вася")
    }

    fun order(id: String, rewardId: String = "ours") {
        keep(id, rewardId)
        val title = rewards.value.orEmpty().firstOrNull { it.id == rewardId }?.title ?: "Вжух"
        orders.tryEmit(TwitchRewardOrder(id, rewardId, title, "Вася", now(), now(), now(), cost = 100, text = "слова $id"))
    }

    override fun start() = Unit
    override fun refresh() = Unit

    private suspend fun <T> reply(block: () -> TwitchReply<T>): TwitchReply<T> {
        delay(50)
        return if (isDown) TwitchReply.Failed("503") else block()
    }

    override suspend fun reload(): TwitchReply<List<TwitchReward>> = reply { TwitchReply.Done(rewards.value.orEmpty()) }

    override suspend fun create(fields: RewardFields): TwitchReply<TwitchReward> = reply {
        log += "create ${fields.title}"
        if (rewards.value.orEmpty().any { it.title.equals(fields.title, ignoreCase = true) }) return@reply TwitchReply.Refused(RewardRefusal.TITLE_TAKEN)
        val made = TwitchReward("new${log.size}", fields.title.orEmpty(), fields.cost ?: 0, fields.enabled ?: true, managed = true)
        rewards.value = rewards.value.orEmpty() + made
        TwitchReply.Done(made)
    }

    private fun <T> own(rewardId: String, block: (TwitchReward) -> T): TwitchReply<T> {
        val reward = rewards.value.orEmpty().firstOrNull { it.id == rewardId } ?: return TwitchReply.Refused(RewardRefusal.GONE)
        return if (reward.managed) TwitchReply.Done(block(reward)) else TwitchReply.Refused(RewardRefusal.NOT_OURS)
    }

    override suspend fun change(rewardId: String, fields: RewardFields): TwitchReply<TwitchReward> = reply {
        own(rewardId) { old ->
            log += "change $rewardId ${fields.enabled}"
            val fresh = old.copy(title = fields.title ?: old.title, cost = fields.cost ?: old.cost, enabled = fields.enabled ?: old.enabled)
            rewards.value = rewards.value.orEmpty().map { if (it.id == rewardId) fresh else it }
            fresh
        }
    }

    override suspend fun delete(rewardId: String): TwitchReply<Unit> = reply {
        own(rewardId) {
            log += "delete $rewardId"
            rewards.value = rewards.value.orEmpty().filter { it.id != rewardId }
            kept.values.filter { it.rewardId == rewardId && it.status == RedemptionStatus.OPEN }.forEach { it.status = RedemptionStatus.CLOSED }
        }
    }

    private fun Map.Entry<String, Kept>.toRedemption() = TwitchRedemption(key, value.user, 100, value.at, value.status, text = "слова $key")

    override suspend fun openOrders(rewardId: String): TwitchReply<List<TwitchRedemption>> = reply {
        own(rewardId) { kept.entries.filter { it.value.rewardId == rewardId && it.value.status == RedemptionStatus.OPEN && now() - it.value.at >= lagMs }.map { it.toRedemption() } }
    }

    override suspend fun redemptions(rewardId: String, orderIds: List<String>): TwitchReply<List<TwitchRedemption>> = reply {
        own(rewardId) { kept.entries.filter { it.key in orderIds }.map { it.toRedemption() } }
    }

    override suspend fun finish(rewardId: String, orderIds: List<String>, refund: Boolean): TwitchReply<Set<String>> {
        val result = reply {
            own(rewardId) {
                log += "${if (refund) "refund" else "close"} ${orderIds.joinToString(" ")}"
                val done = orderIds.filter { it !in stubborn && kept[it]?.status == RedemptionStatus.OPEN }
                done.forEach { kept.getValue(it).status = if (refund) RedemptionStatus.REFUNDED else RedemptionStatus.CLOSED }
                done.toSet()
            }
        }
        hold?.await()
        return result
    }
}

/** Мемы без звука: судьбу заказа назначает тест. */
internal class FakeMemes : MemeController {
    override val state = MutableStateFlow(MemesState())
    override val outcomes = MutableSharedFlow<MemeOutcome>(extraBufferCapacity = 1_000)
    val asked = ArrayList<String>()
    val texts = ArrayList<String>()
    val airs = ArrayList<AirState>()
    val withdrawn = ArrayList<String>()
    var started = emptySet<String>()

    /** Чем сразу отвечать на заказ. */
    var answer: (RewardOrder) -> List<MemeFate> = { emptyList() }

    override fun order(order: RewardOrder) {
        asked += order.id
        texts += order.text
        answer(order).forEach { tell(order.id, it, order.rewardId) }
    }

    fun tell(id: String, fate: MemeFate, rewardId: String = "ours") {
        outcomes.tryEmit(MemeOutcome(id, rewardId, fate))
    }

    override suspend fun withdraw(orderId: String): Boolean = (orderId !in started).also { if (it) withdrawn += orderId }
    override fun air(state: AirState, unseenMs: Long) {
        airs += state
    }
    override fun rewards(all: List<RewardInfo>?) = Unit
    var spoken: Set<String>? = null
    override fun speak(rewardIds: Set<String>) {
        spoken = rewardIds
    }
    var refreshes = 0
    override fun refresh(allowMetered: Boolean) {
        refreshes++
    }
    override suspend fun sample(): ByteArray? = null
    override fun tryOut(rewardId: String) = Unit
    override fun skip() = Unit
    override fun stop() = Unit
}

/** Панель на все телефоны: держит ответ 25 с и помнит, кто что сыграл. */
internal class FakePanel : PanelTalk {
    var isDown = false
    var bound = setOf("ours", "alien")
    var library: String? = "1"
    var speak: Set<String>? = null
    val told = ArrayList<Told>()
    val results = ArrayList<JsonObject>()
    val played = LinkedHashMap<String, String>()

    /** Команды и телефон, которому они достанутся; null — любому. */
    val commands = MutableStateFlow<List<JsonObject>>(emptyList())

    override suspend fun tell(server: MemeServer, told: Told, results: List<JsonObject>): PanelReply {
        delay(50)
        if (isDown) return PanelReply.Trouble("нет сети")
        this.told += told
        this.results += results
        val done = results.map { it.text("id") }
        commands.value = commands.value.filter { it.text("id") !in done }
        told.orders.filter { it.state == OrderState.PLAYED || it.state == OrderState.CLOSED }.forEach { played.getOrPut(it.id) { told.device } }
        if (commands.value.isEmpty()) {
            repeat(250) { if (commands.value.isEmpty()) delay(100) }
        }
        return PanelReply.Ready(commands.value, bound, played.filterValues { it != told.device }.keys.toSet(), library, speak)
    }
}

/** Диск, на котором может кончиться место. */
internal class FakeDisk : ForwardingFileSystem(FileSystem.SYSTEM) {
    var isFull = false

    override fun sink(file: Path, mustCreate: Boolean): Sink = if (isFull) throw IOException("нет места") else super.sink(file, mustCreate)
}

/** Один телефон. Перезапуск — новый стол над той же папкой. */
internal class Phone(private val test: TestScope, private val twitch: FakeTwitch, private val panel: PanelTalk, private val dir: Path) {
    val settings = MutableStateFlow(StreamSettings(host = "203.0.113.7", telemetryPassword = "k7m2pqrs"))
    val disk = FakeDisk()
    lateinit var memes: FakeMemes
    lateinit var desk: RewardDesk
    private var scope: CoroutineScope? = null

    fun launch(air: AirState = AirState.OFF, answer: (RewardOrder) -> List<MemeFate> = { emptyList() }): Phone {
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher).also { scope = it }
        memes = FakeMemes().also { it.answer = answer }
        desk = RewardDeskImpl(
            scope, twitch, memes, settings, DeskFiles(disk, dir, dispatcher), panel, dispatcher,
            now = { START + test.testScheduler.currentTime },
            time = test.testScheduler.timeSource,
        )
        desk.start()
        desk.onScreen(true)
        desk.air(air)
        return this
    }

    /** Систему попросили освободить память: ни прощания, ни записи. */
    fun kill() = scope?.cancel()

    /** Всё, что лежит на диске. */
    fun saved(): String = disk.list(dir).joinToString { file -> disk.read(file) { readUtf8() } }

    fun stateOf(id: String) = desk.state.value.recent.firstOrNull { it.orderId == id }?.state
}

internal class World(val test: TestScope, private val dir: Path) {
    val twitch = FakeTwitch { START + test.testScheduler.currentTime }
    val panel = FakePanel()
    val phones = ArrayList<Phone>()

    fun phone(name: String = "a", panel: PanelTalk = this.panel) = Phone(test, twitch, panel, dir / name).also { phones += it }

    fun after(ms: Long) {
        test.advanceTimeBy(ms)
        test.runCurrent()
    }
}

internal fun world(block: suspend World.() -> Unit) = runTest {
    val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "bondcast-rewards-${Random.nextLong().toULong()}"
    val world = World(this, dir)
    try {
        world.block()
    } finally {
        world.phones.forEach { it.kill() }
        FileSystem.SYSTEM.deleteRecursively(dir)
    }
}
