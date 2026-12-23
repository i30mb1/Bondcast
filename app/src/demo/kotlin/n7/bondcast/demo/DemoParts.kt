package n7.bondcast.demo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import n7.bondcast.chat.ChatAuthor
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatPlatform
import n7.bondcast.chat.MessageFragment
import n7.bondcast.chat.impl.ChatController
import n7.bondcast.chat.impl.ChatPhase
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.settings.TelemetryStatus
import n7.bondcast.steps.StepsCounter
import n7.bondcast.steps.StepsStatus
import n7.bondcast.thermal.ThermalMonitor
import n7.bondcast.thermal.ThermalState
import kotlin.time.Duration.Companion.seconds

/** Настройки в памяти: запуск демо не трогает настоящие. */
internal class DemoStore : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}

internal class DemoThermal(private val scene: DemoScene) : ThermalMonitor {
    override fun states(): Flow<ThermalState> = flow {
        var second = 0
        while (true) {
            val cooled = scene.coolAfter in 1..second
            // запас и батарея чуть гуляют, как у настоящего телефона
            emit(ThermalState(if (cooled) 0 else scene.heat, 0.80f + second / 5 % 5 * 0.01f, 36f + second / 10 % 4 * 0.1f))
            delay(1.seconds)
            second++
        }
    }
}

internal class DemoSteps(steps: Int, override val available: Boolean) : StepsCounter {
    override val rawSteps: StateFlow<Int> = MutableStateFlow(steps.coerceAtLeast(0))
    override val status: StateFlow<StepsStatus> = MutableStateFlow(if (available) StepsStatus.READY else StepsStatus.NO_SENSOR)
    override fun start(): Unit = Unit
    override fun stop(): Unit = Unit
}

internal class DemoTelemetry(private val scene: DemoScene) : TelemetryControl {
    override val status: StateFlow<TelemetryStatus> = MutableStateFlow(TelemetryStatus(delivered = true))
    override suspend fun check(settings: StreamSettings): TelemetryCheck {
        delay(1.seconds)
        return TelemetryCheck.valueOf(scene.check)
    }
}

internal class DemoChat(private val scene: DemoScene, private val scope: CoroutineScope) : ChatController {
    private val _messages = MutableStateFlow<List<ChatEvent.Message>>(emptyList())
    override val messages: StateFlow<List<ChatEvent.Message>> = _messages
    override val phase: StateFlow<ChatPhase> = MutableStateFlow(ChatPhase.LIVE)
    private var job: Job? = null

    override fun setActive(active: Boolean) {
        if (!active) {
            job?.cancel()
            job = null
            return
        }
        if (job != null) return
        _messages.value = List(START) { message(it) }
        if (scene.chatPerSecond <= 0) return
        job = scope.launch {
            var next = START
            while (true) {
                delay(1.seconds / scene.chatPerSecond)
                _messages.value = (_messages.value + message(next++)).takeLast(LIMIT)
            }
        }
    }

    override fun close(): Unit = Unit

    private fun message(index: Int): ChatEvent.Message {
        val (name, color, text) = LINES[index % LINES.size]
        return ChatEvent.Message(
            platform = ChatPlatform.entries.first(),
            id = "m$index",
            author = ChatAuthor(id = name, displayName = name, color = color.toInt()),
            fragments = listOf(MessageFragment.Text(text)),
            timestampMs = 0,
        )
    }

    private companion object {
        const val START = 18
        const val LIMIT = 30
        val LINES = listOf(
            Triple("kvadrat", 0xFFFFB35C, "о, эфир! всем привет"),
            Triple("lena_k", 0xFFB79BFF, "звук отличный сегодня"),
            Triple("toxa99", 0xFF6FB7FF, "ты пешком через весь центр?"),
            Triple("nightowl", 0xFFFF7AB6, "а где это ты гуляешь?"),
            Triple("Marsel_tv", 0xFF5CD6A0, "картинка сегодня огонь, вообще не сыпется"),
            Triple("kvadrat", 0xFFFFB35C, "зайди в кофейню на углу, там вкусно"),
            Triple("lena_k", 0xFFB79BFF, "привет из Гродно!"),
            Triple("nightowl", 0xFFFF7AB6, "уже 4 тысячи шагов, красавчик"),
            Triple("toxa99", 0xFF6FB7FF, "@bondcast покажи улицу с другой стороны"),
        )
    }
}
