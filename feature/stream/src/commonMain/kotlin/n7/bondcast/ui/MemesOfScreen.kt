package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect
import n7.bondcast.chat.twitch.RewardsAccess
import n7.bondcast.chat.twitch.TwitchAuthState
import n7.bondcast.chat.twitch.pendingCode
import n7.bondcast.stream.MemesOfStream

/**
 * Мемы для экрана эфира. Звать, пока приложение открыто, на любом экране: панель меняет награды через открытое приложение.
 *
 * @param refreshOn сменилось — тоже пора узнать, нет ли новых мемов: например, телефон только что пустили в домашнюю сеть.
 */
@Composable
public fun rememberMemesPart(memes: MemesOfStream, auth: TwitchAuthState, refreshOn: Any? = null): MemesPart {
    LifecycleStartEffect(memes, refreshOn) {
        memes.refresh()
        onStopOrDispose { }
    }
    LifecycleStartEffect(memes) {
        memes.desk.onScreen(true)
        onStopOrDispose { memes.desk.onScreen(false) }
    }
    val access by memes.twitch.access.collectAsState()
    val code = auth.pendingCode?.userCode
    val failed = auth is TwitchAuthState.Failed || auth is TwitchAuthState.LoggedIn && auth.againFailed
    return remember(memes, access, code, failed) {
        MemesPart(
            controller = memes.controller,
            rewards = memes.desk,
            login = when (access) {
                RewardsAccess.LOGGED_OUT -> MemesLogin.LOGGED_OUT
                RewardsAccess.NEEDS_LOGIN -> MemesLogin.NEEDS_LOGIN
                RewardsAccess.READY -> MemesLogin.READY
            },
            code = code,
            loginFailed = failed,
            onRefresh = memes::refresh,
        )
    }
}
