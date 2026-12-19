package n7.bondcast.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import n7.bondcast.home.HomeProbe
import n7.bondcast.home.HomeSearch
import n7.bondcast.logging.Log
import n7.bondcast.settings.StreamSettings
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds

/** Что мешает подключиться — словами, по которым понятно, что сделать. */
public enum class ServerTrouble {
    /** Приложение не пустили в домашнюю сеть, а домашний адрес известен. */
    NO_LOCAL_ACCESS,

    /** Сервер есть, но пароль у него уже другой. */
    PASSWORD_CHANGED,

    /** Сервер отвечает, а эфир не принимает. */
    REFUSES,

    /** Ни один адрес не отвечает. */
    NO_ANSWER,

    /** То же, но система не говорит, пускает ли она в домашнюю сеть: причина может быть и в этом. */
    NO_ANSWER_OR_ACCESS,
}

/** Пустили ли приложение в домашнюю сеть. [UNKNOWN] — iOS: спросить систему об этом нельзя. */
public enum class LocalAccess { GRANTED, DENIED, UNKNOWN }

/**
 * Объясняет, почему эфир не выходит, вместо вечного «Подключение…». Вслепую на домашний адрес телефон не идёт, поэтому
 * когда приёмник данных на сервере не запустился, не подключится и живой бондинг — и догадаться об этом самому нельзя.
 *
 * Только при двух адресах и только дома: с одним адресом спрашивать нечем, а с сотовой ответит лишь внешний, и порт
 * приёмника там бывает закрыт.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class ServerTroubles(
    phase: StateFlow<StreamPhase>,
    settings: Flow<StreamSettings>,
    private val probe: HomeProbe,
    private val access: () -> LocalAccess,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    // эфир до конца идёт с настройками, с которыми начался, — про них и спрашиваем
    private val server = phase
        .map { it != StreamPhase.Idle }
        .distinctUntilChanged()
        .map { running -> if (running) settings.first().homeServer else null }
        .stateIn(scope, SharingStarted.Eagerly, null)

    // Пока пароль у эфира прежний, подойти он не может, а на частые вопросы с неверным паролем сервер перестаёт отвечать.
    // Без памяти объяснение прыгало бы на «сервер не отвечает», и человек чинил бы исправный сервер
    private var passwordChanged = false

    /** null — эфир идёт, не запущен или причина ещё не ясна. */
    public val trouble: StateFlow<ServerTrouble?> = phase
        .runningFold(0) { failed, now ->
            when (now) {
                is StreamPhase.Retrying -> min(now.attempt, PERSISTENT)
                // следующая попытка ещё ничего не изменила: объяснение не должно мигать
                StreamPhase.Connecting -> failed
                is StreamPhase.Live, StreamPhase.Idle -> 0
            }
        }
        .distinctUntilChanged()
        .transformLatest { failed ->
            if (failed == 0) {
                passwordChanged = false
                emit(null)
            } else {
                watch(persistent = failed == PERSISTENT)
            }
        }
        .distinctUntilChanged()
        .onEach { if (it != null) Log.w(TAG, "эфир не выходит: $it") }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private suspend fun FlowCollector<ServerTrouble?>.watch(persistent: Boolean) {
        while (true) {
            val server = server.value ?: return
            val result = probe.ask(server)
            // Сервер отвечает — значит, до него дойти можно, и одна попытка могла сорваться просто так: связь моргнула или
            // сервер ещё не отпустил прежний эфир. Винить запрет домашней сети тоже рано: эфир мог идти через внешний адрес
            if (result?.answered != true || persistent) emit(result?.let(::explain))
            delay(AGAIN)
        }
    }

    private fun explain(result: HomeSearch.Result): ServerTrouble {
        val access = access()
        if (result.answered) passwordChanged = false else if (result.wrongPassword) passwordChanged = true
        return when {
            passwordChanged -> ServerTrouble.PASSWORD_CHANGED
            access == LocalAccess.DENIED -> ServerTrouble.NO_LOCAL_ACCESS
            result.answered -> ServerTrouble.REFUSES
            access == LocalAccess.UNKNOWN -> ServerTrouble.NO_ANSWER_OR_ACCESS
            else -> ServerTrouble.NO_ANSWER
        }
    }

    private companion object {
        const val TAG = "ServerTroubles"
        const val PERSISTENT = 2
        val AGAIN = 5.seconds
    }
}
