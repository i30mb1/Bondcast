package n7.bondcast.donations

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import n7.bondcast.logging.Log
import n7.bondcast.secrets.SecretStore
import kotlin.random.Random

/** @param open открывает соединение с ключом. @param firstPauseMs пауза после первого обрыва, дальше вдвое длиннее. */
internal class DonationAlertsImpl(
    private val api: DonationsApi,
    private val open: suspend (socketToken: String) -> CentrifugoSocket,
    private val memory: SecretStore,
    private val page: LoginPage,
    private val firstPauseMs: Long = 2_000,
) : DonationAlerts {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = MutableStateFlow(false)
    private val token = MutableStateFlow(memory.read(TOKEN))

    private val _state = MutableStateFlow(if (token.value == null) DonationsState.LOGGED_OUT else DonationsState.CONNECTING)
    override val state: StateFlow<DonationsState> = _state.asStateFlow()

    // без предела: это деньги зрителей, терять их нельзя
    private val _donations = MutableSharedFlow<Donation>(extraBufferCapacity = Int.MAX_VALUE)
    override val donations: SharedFlow<Donation> = _donations.asSharedFlow()

    override fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        scope.launch {
            token.collectLatest { token ->
                _state.value = if (token == null) DonationsState.LOGGED_OUT else DonationsState.CONNECTING
                if (token != null) follow(token)
            }
        }
    }

    override suspend fun login(open: (url: String) -> Unit): DonationsLogin = when (val answer = page.ask(open)) {
        is LoginAnswer.Key -> DonationsLogin.DONE.also { remember(answer.token) }
        LoginAnswer.Refused -> DonationsLogin.REFUSED
        LoginAnswer.Abandoned -> DonationsLogin.ABANDONED
        LoginAnswer.Nothing -> DonationsLogin.FAILED
    }

    fun remember(token: String) {
        memory.write(TOKEN, token)
        this.token.value = token
    }

    override fun logout() {
        listOf(TOKEN, USER, SEEN).forEach(memory::clear)
        token.value = null
    }

    private suspend fun follow(token: String) {
        var failures = 0
        while (true) {
            try {
                live(token) { failures = 0 }
            } catch (e: LoginLost) {
                Log.w(TAG, "${e.message}")
                _state.value = DonationsState.NEEDS_LOGIN
                return
            } catch (e: Exception) {
                // свой тайм-аут — обычный сбой, а отмена снаружи — конец
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "связи нет: ${e.message}")
                _state.value = DonationsState.CONNECTING
                // предел запросов общий: разом вернувшиеся телефоны не должны снова прийти разом
                val pause = if (e is TooOften) MAX_PAUSE_MS else minOf(MAX_PAUSE_MS, firstPauseMs shl minOf(failures, MAX_SHIFT))
                failures += 1
                delay(pause + Random.nextLong(pause + 1))
            }
        }
    }

    private suspend fun live(token: String, onLive: () -> Unit): Nothing {
        val user = api.user(token)
        // вошли в другой аккаунт: чужие номера донатов ни о чём не говорят
        if (memory.read(USER) != user.id) {
            memory.clear(SEEN)
            memory.write(USER, user.id)
        }
        val socket = open(user.socketToken)
        try {
            val channel = "\$alerts:donation_${user.id}"
            socket.subscribe(channel, api.channelToken(token, channel, socket.clientId))
            // сначала подписались, потом читаем историю: между ними ничего не проскочит
            catchUp(token)
            _state.value = DonationsState.LIVE
            onLive()
            socket.listen(channel) { json -> DonationJson.donation(json, isLate = false)?.let(::give) }
        } finally {
            withContext(NonCancellable) { socket.close() }
        }
    }

    private suspend fun catchUp(token: String) {
        val all = api.donations(token, page = 1).toMutableList()
        if (memory.read(SEEN) == null) {
            // вошли впервые: всё прежнее стример уже видел
            return keep(all.map { it.id }.sorted())
        }
        val seen = seen()
        val oldest = seen.minOrNull() ?: 0
        var page = 1
        while (all.isNotEmpty() && all.last().id !in seen && all.last().id > oldest && page < MAX_PAGES) {
            all += api.donations(token, ++page).ifEmpty { break }
        }
        all.distinctBy { it.id }.filter { it.id > oldest }.sortedBy { it.id }.forEach(::give)
    }

    /** Помним не последний номер, а все недавние: два платежа могут прийти не по порядку, и младший не должен пропасть. */
    private fun give(donation: Donation) {
        val seen = seen()
        if (donation.id in seen) return
        keep(seen + donation.id)
        _donations.tryEmit(donation)
    }

    private fun seen(): List<Long> = memory.read(SEEN).orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    private fun keep(ids: List<Long>) = memory.write(SEEN, ids.takeLast(REMEMBERED).joinToString(","))

    private companion object {
        const val TAG = "Donations"
        const val TOKEN = "token"
        const val USER = "user"
        const val SEEN = "seen"
        const val MAX_PAUSE_MS = 60_000L
        const val MAX_SHIFT = 5
        const val MAX_PAGES = 5
        const val REMEMBERED = 200
    }
}
