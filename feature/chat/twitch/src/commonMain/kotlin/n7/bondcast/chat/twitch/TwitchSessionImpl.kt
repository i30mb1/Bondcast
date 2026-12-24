package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

internal class TwitchSessionImpl(
    private val api: TwitchApi,
    private val store: TokenStore,
) : TwitchSession {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val refreshMutex = Mutex()

    @Volatile
    private var tokens: TwitchTokens? = store.load()

    private val _authState = MutableStateFlow<TwitchAuthState>(
        tokens?.loggedIn() ?: TwitchAuthState.LoggedOut,
    )
    override val authState: StateFlow<TwitchAuthState> = _authState.asStateFlow()

    override val userId: String? get() = tokens?.userId
    override val login: String? get() = tokens?.login

    private var loginJob: Job? = null

    override fun startDeviceLogin() {
        if (loginJob?.isActive == true) {
            _authState.update { state ->
                when (state) {
                    is TwitchAuthState.AwaitingCode -> state.nextAttempt()
                    is TwitchAuthState.LoggedIn -> state.copy(again = state.again?.nextAttempt())
                    else -> state
                }
            }
            return
        }
        loginJob = scope.launch { runDeviceLogin() }
    }

    override fun logout() {
        loginJob?.cancel()
        loginJob = null
        val old = tokens
        store.clear()
        tokens = null
        _authState.value = TwitchAuthState.LoggedOut
        // на телефоне вышли сразу; без сети доступ у Twitch останется, пока не истечёт
        if (old != null) scope.launch { runCatching { api.revokeAccess(old, nowMs()) } }
    }

    override suspend fun accessToken(): String? = freshAccessToken()

    override suspend fun accessTokenInsteadOf(rejected: String): String? = freshAccessToken(rejected)

    override suspend fun resolveUserId(login: String?): String? {
        if (login.isNullOrBlank()) return userId
        val token = freshAccessToken() ?: return null
        return api.getUser(token, login)?.first
    }

    override suspend fun streamKey(): String? {
        val token = freshAccessToken() ?: return null
        val id = userId ?: return null
        return runCatching { api.getStreamKey(token, id) }.getOrNull()
    }

    override suspend fun chatBadges(broadcasterId: String): Map<String, String> {
        val token = freshAccessToken() ?: return emptyMap()
        val map = HashMap<String, String>()
        runCatching { map.putAll(api.getGlobalBadges(token)) }
        // значки канала перекрывают глобальные (тот же ключ) — саб-значки специфичны для канала
        runCatching { map.putAll(api.getChannelBadges(token, broadcasterId)) }
        return map
    }

    override suspend fun chatters(broadcasterId: String, moderatorId: String): TwitchChatters? {
        val token = freshAccessToken() ?: return null
        val names = ArrayList<String>()
        var cursor: String? = null
        var total = 0
        var pages = 0
        do {
            val page = runCatching { api.getChatters(token, broadcasterId, moderatorId, cursor) }.getOrNull()
                ?: return if (names.isEmpty()) null else TwitchChatters(total, names)
            total = page.total
            names.addAll(page.logins)
            cursor = page.cursor
            pages++
        } while (cursor != null && pages < MAX_CHATTERS_PAGES)
        return TwitchChatters(total, names)
    }

    private suspend fun runDeviceLogin() {
        val scopes = listOf(TwitchConfig.SCOPE_CHAT_READ, TwitchConfig.SCOPE_CHATTERS, TwitchConfig.SCOPE_STREAM_KEY, TwitchConfig.SCOPE_REDEMPTIONS)
        val device = runCatching { api.requestDeviceCode(scopes) }.getOrElse {
            loginFailed(it.message ?: "couldn't get a code")
            return
        }
        val code = TwitchAuthState.AwaitingCode(device.userCode, device.verificationUri)
        _authState.value = tokens?.loggedIn()?.copy(again = code) ?: code
        val deadline = nowMs() + device.expiresInSec * 1000L
        while (nowMs() < deadline) {
            delay(device.intervalSec * 1000L)
            when (val result = runCatching { api.pollToken(device.deviceCode, scopes) }.getOrNull()) {
                is TokenResult.Success -> {
                    finishLogin(result)
                    return
                }

                is TokenResult.Failed -> {
                    loginFailed(result.message)
                    return
                }

                else -> Unit // Pending или сетевой сбой — ждём дальше
            }
        }
        loginFailed("code expired")
    }

    /** Прежний вход, если он был, остаётся: ошибка вместо него выглядела бы как выход из аккаунта. */
    private suspend fun loginFailed(message: String) {
        // вышли из аккаунта, пока ждали ответа, — это не ошибка входа
        currentCoroutineContext().ensureActive()
        _authState.value = tokens?.loggedIn()?.copy(againFailed = true) ?: TwitchAuthState.Failed(message)
    }

    private suspend fun finishLogin(success: TokenResult.Success) {
        // сеть пропала ровно в этот момент — это не повод ронять приложение, просто вход не удался
        val validate = runCatching { api.validate(success.access) }.getOrNull() ?: run {
            loginFailed("token validation failed")
            return
        }
        val fresh = TwitchTokens(
            accessToken = success.access,
            refreshToken = success.refresh,
            userId = validate.userId,
            login = validate.login,
            scopes = success.scopes.ifEmpty { validate.scopes },
            expiresAtMs = nowMs() + success.expiresInSec * 1000L,
        )
        // обновление прежнего токена могло быть в пути: оно не должно затереть новый вход
        val old = refreshMutex.withLock {
            currentCoroutineContext().ensureActive()
            tokens.also {
                store.save(fresh)
                tokens = fresh
                _authState.value = fresh.loggedIn()
            }
        }
        // вошли другим — прежнему аккаунту приложение больше ни к чему. У того же отзывать нельзя: на старом токене его подписки
        if (old != null && old.userId != fresh.userId) scope.launch { runCatching { api.revokeAccess(old, nowMs()) } }
    }

    /**
     * В своей области, а не в области того, кто спросил: награды и подписки часто начинают заново и отменяют прежний запрос.
     * Обновление на полпути отменять нельзя — прежний refresh-токен Twitch уже погасил, а новый пропал бы, и с ним весь вход.
     */
    private suspend fun freshAccessToken(rejected: String? = null): String? = scope.async { refreshIfOld(rejected) }.await()

    /** @param rejected токен, который Twitch не принял. Пока ждали очереди, его могли уже сменить: второй раз не обновляем. */
    private suspend fun refreshIfOld(rejected: String?): String? = refreshMutex.withLock {
        val current = tokens ?: return null
        if (current.accessToken != rejected && nowMs() < current.expiresAtMs - SKEW_MS) return current.accessToken
        // null — сеть недоступна: токены оставляем и пробуем в следующий раз. Разлогиниваем только
        // когда Twitch сам отверг refresh-токен (Failed) — иначе любой обрыв в метро выкидывал из аккаунта
        val result = runCatching { api.refresh(current.refreshToken) }.getOrNull() ?: return null
        if (tokens !== current) {
            // пока ждали ответа, из аккаунта вышли: свежий токен никто, кроме нас, не отзовёт
            if (result is TokenResult.Success) scope.launch { runCatching { api.revoke(result.access) } }
            return null
        }
        when (result) {
            is TokenResult.Success -> {
                val rotated = current.copy(
                    accessToken = result.access,
                    refreshToken = result.refresh, // одноразовый — обязательно перезаписываем
                    scopes = result.scopes.ifEmpty { current.scopes },
                    expiresAtMs = nowMs() + result.expiresInSec * 1000L,
                )
                // сразу: прежний refresh-токен уже погашен, и закрой систему приложение сейчас — вход бы пропал
                store.save(rotated)
                tokens = rotated
                val login = runCatching { api.validate(result.access) }.getOrNull()?.login
                // имя канала могли сменить; а пока спрашивали — и выйти из аккаунта
                if (login != null && login != rotated.login && tokens === rotated) {
                    val renamed = rotated.copy(login = login)
                    store.save(renamed)
                    tokens = renamed
                }
                rotated.accessToken
            }

            else -> {
                store.clear()
                tokens = null
                _authState.update { (it as? TwitchAuthState.LoggedIn)?.again ?: TwitchAuthState.LoggedOut }
                null
            }
        }
    }

    private companion object {
        const val SKEW_MS = 60_000L
        const val MAX_CHATTERS_PAGES = 10
    }
}

private fun TwitchTokens.loggedIn() = TwitchAuthState.LoggedIn(login, scopes)

private fun TwitchAuthState.AwaitingCode.nextAttempt() = copy(attempt = attempt + 1)

/** Абсолютное время в мс — как System.currentTimeMillis() до KMP: expiresAtMs хранится в нём. */
private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
