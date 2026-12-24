package n7.bondcast.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import n7.bondcast.alerts.DonationDesk
import n7.bondcast.donations.DonationsLogin
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Страница, на которой человек входит. Звать можно из любого потока. */
internal interface LoginBrowser {
    /** @param onClosed человек закрыл страницу сам. Android об этом не узнаёт и не зовёт. */
    fun open(url: String, onClosed: () -> Unit)

    /** Вход кончился: убрать страницу. @param isBack человек закончил на сайте и ждёт приложение; иначе он давно занят другим. */
    fun close(isBack: Boolean)
}

/** Вход в DonationAlerts с экрана эфира. Живёт вместе с приложением: поворот и закрытое окно его не обрывают. */
internal class DonationLogin(
    private val desk: DonationDesk,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val failed = MutableStateFlow(false)

    /** Последний вход не удался. Отказ на сайте, закрытая и забытая страница — не поломка: человек сам так решил. */
    val isFailed: StateFlow<Boolean> = failed.asStateFlow()

    /** Адрес возврата один, поэтому новый вход ждёт, пока прошлый его освободит. */
    private val turn = Mutex()
    private var current: Job? = null
    private var since: TimeMark? = null

    /** Зовут из главного потока. Прошлый вход, если его бросили на полпути, забываем. */
    fun start(browser: LoginBrowser) {
        // второе касание подряд, пока страница ещё открывается
        if (current?.isActive == true && since?.let { it.elapsedNow() < OPENING } == true) return
        since = time.markNow()
        current?.cancel()
        current = scope.launch {
            val login = coroutineContext.job
            turn.withLock {
                failed.value = false
                var isBack = false
                try {
                    val end = desk.login { url -> browser.open(url, onClosed = { login.cancel() }) }
                    failed.value = end == DonationsLogin.FAILED
                    isBack = end != DonationsLogin.ABANDONED
                } finally {
                    browser.close(isBack)
                }
            }
        }
    }

    private companion object {
        val OPENING = 2.seconds
    }
}
