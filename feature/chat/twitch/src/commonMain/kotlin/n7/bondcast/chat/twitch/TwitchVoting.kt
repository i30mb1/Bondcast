package n7.bondcast.chat.twitch

import kotlinx.coroutines.flow.StateFlow

/** Порядок важен: назад голосование не возвращается. */
public enum class VoteStatus {
    /** Зрители ставят баллы. */
    OPEN,

    /** Приём окончен, ждёт победителя. */
    LOCKED,
    RESOLVED,

    /** Баллы вернулись всем. */
    CANCELED,
}

/** @param points сколько баллов поставили. */
public data class VoteOption(val id: String, val title: String, val points: Long = 0)

/** Голосование за баллы, у Twitch оно зовётся прогнозом. [startedAtMs] и [endsAtMs] — по часам Twitch. */
public data class TwitchVote(
    val id: String,
    val title: String,
    val options: List<VoteOption>,
    val status: VoteStatus,
    val startedAtMs: Long,
    val endsAtMs: Long,
    val winnerId: String? = null,
) {
    /** Ещё не закончено: другого начать нельзя. */
    val isLive: Boolean get() = status == VoteStatus.OPEN || status == VoteStatus.LOCKED

    val winner: VoteOption? get() = options.firstOrNull { it.id == winnerId }
}

/** Почему не вышло. */
public enum class VoteTrouble {
    /** Нужен новый вход. */
    LOGIN,

    /** Баллов у канала нет или они выключены. */
    NO_POINTS,

    /** Уже идёт другое. */
    BUSY,

    /** Текст не пропустил AutoMod. */
    REJECTED,

    /** Этого голосования больше нет. */
    GONE,

    /** Нет сети или сбой Twitch. */
    OFFLINE,
    BAD,
}

/**
 * @param vote идущее голосование; законченное остаётся здесь ещё несколько секунд, чтобы показать итог.
 * @param isBusy ждём ответа Twitch: другие команды пока не слушаем.
 */
public data class VotingState(
    val access: TwitchAccess = TwitchAccess.LOGGED_OUT,
    val vote: TwitchVote? = null,
    val isBusy: Boolean = false,
    val trouble: VoteTrouble? = null,
)

/**
 * Голосование за баллы на своём канале. Всё помнит Twitch, на телефоне ничего не хранится: начатое на сайте, в панели или до
 * перезапуска приложения видно и здесь. Команды не ждут — ответ виден в [state].
 */
public interface TwitchVoting {

    public val state: StateFlow<VotingState>

    /** Дальше само, как только есть вход с нужным правом. Повторный вызов ничего не меняет. */
    public fun start()

    /** Спросить Twitch заново: пока приложение было свёрнуто, события могли потеряться. */
    public fun refresh()

    public fun open(title: String, options: List<String>, seconds: Int)

    /** Закончить приём раньше срока. */
    public fun lock()

    /** Отдать баллы тем, кто выбрал этот ответ. Отменить потом нельзя. */
    public fun finish(winnerId: String)

    /** Вернуть баллы всем. */
    public fun cancel()

    /** Про отказ прочитали. */
    public fun forgetTrouble()

    public companion object {
        public const val MAX_TITLE: Int = 45
        public const val MAX_OPTION: Int = 25
        public const val MIN_OPTIONS: Int = 2
        public const val MAX_OPTIONS: Int = 10

        /** Дольше Twitch баллы не принимает. Победителя после этого ждёт сутки, потом сам возвращает баллы всем. */
        public const val MAX_SECONDS: Int = 1800
    }
}

internal fun twitchVoting(session: TwitchSession, connection: EventSubConnection, api: TwitchApi): TwitchVoting =
    TwitchVotingWithLogging(TwitchVotingImpl(session, connection, VotingApi(HelixAsk(session, api, TwitchConfig.SCOPE_PREDICTIONS))))
