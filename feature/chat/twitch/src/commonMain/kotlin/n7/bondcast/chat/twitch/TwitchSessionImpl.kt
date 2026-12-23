package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
        tokens?.let { TwitchAuthState.LoggedIn(it.login) } ?: TwitchAuthState.LoggedOut,
    )
    override val authState: StateFlow<TwitchAuthState> = _authState.asStateFlow()

    override val userId: String? get() = tokens?.userId
    override val login: String? get() = tokens?.login

    private var loginJob: Job? = null

    override fun startDeviceLogin() {
        if (loginJob?.isActive == true) {
            _authState.update { if (it is TwitchAuthState.AwaitingCode) it.copy(attempt = it.attempt + 1) else it }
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
        val scopes = listOf(TwitchConfig.SCOPE_CHAT_READ, TwitchConfig.SCOPE_CHATTERS, TwitchConfig.SCOPE_STREAM_KEY)
        val device = runCatching { api.requestDeviceCode(scopes) }.getOrElse {
            _authState.value = TwitchAuthState.Failed(it.message ?: "couldn't get a code")
            return
        }
        _authState.value = TwitchAuthState.AwaitingCode(device.userCode, device.verificationUri)
        val deadline = nowMs() + device.expiresInSec * 1000L
        while (nowMs() < deadline) {
            delay(device.intervalSec * 1000L)
            when (val result = runCatching { api.pollToken(device.deviceCode, scopes) }.getOrNull()) {
                is TokenResult.Success -> {
                    finishLogin(result)
                    return
                }

                is TokenResult.Failed -> {
                    _authState.value = TwitchAuthState.Failed(result.message)
                    return
                }

                else -> Unit // Pending или сетевой сбой — ждём дальше
            }
        }
        _authState.value = TwitchAuthState.Failed("code expired")
    }

    private suspend fun finishLogin(success: TokenResult.Success) {
        // сеть пропала ровно в этот момент — это не повод ронять приложение, просто вход не удался
        val validate = runCatching { api.validate(success.access) }.getOrNull() ?: run {
            _authState.value = TwitchAuthState.Failed("token validation failed")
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
        store.save(fresh)
        tokens = fresh
        _authState.value = TwitchAuthState.LoggedIn(fresh.login)
    }

    private suspend fun freshAccessToken(): String? = refreshMutex.withLock {
        val current = tokens ?: return null
        if (nowMs() < current.expiresAtMs - SKEW_MS) return current.accessToken
        // null — сеть недоступна: токены оставляем и пробуем в следующий раз. Разлогиниваем только
        // когда Twitch сам отверг refresh-токен (Failed) — иначе любой обрыв в метро выкидывал из аккаунта
        val result = runCatching { api.refresh(current.refreshToken) }.getOrNull() ?: return null
        when (result) {
            is TokenResult.Success -> {
                val validate = runCatching { api.validate(result.access) }.getOrNull()
                val rotated = TwitchTokens(
                    accessToken = result.access,
                    refreshToken = result.refresh, // одноразовый — обязательно перезаписываем
                    userId = validate?.userId ?: current.userId,
                    login = validate?.login ?: current.login,
                    scopes = result.scopes.ifEmpty { current.scopes },
                    expiresAtMs = nowMs() + result.expiresInSec * 1000L,
                )
                store.save(rotated)
                tokens = rotated
                rotated.accessToken
            }

            else -> {
                store.clear()
                tokens = null
                _authState.value = TwitchAuthState.LoggedOut
                null
            }
        }
    }

    private companion object {
        const val SKEW_MS = 60_000L
        const val MAX_CHATTERS_PAGES = 10
    }
}

/** Абсолютное время в мс — как System.currentTimeMillis() до KMP: expiresAtMs хранится в нём. */
private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
