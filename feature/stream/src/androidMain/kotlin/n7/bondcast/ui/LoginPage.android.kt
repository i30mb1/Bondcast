package n7.bondcast.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import n7.bondcast.stream.LoginBrowser

@Composable
internal actual fun rememberLoginBrowser(): LoginBrowser {
    val activity = checkNotNull(LocalActivity.current)
    return remember(activity) { BrowserTab(activity) }
}

/** Вкладка браузера поверх приложения (Custom Tabs): её можно закрыть самим. Браузер, который так не умеет, откроет страницу у себя. */
private class BrowserTab(private val activity: Activity) : LoginBrowser {

    override fun open(url: String, onClosed: () -> Unit) {
        activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).putExtras(Bundle().apply { putBinder(TAB, null) }))
        // не пустили — войти всё равно можно, только быстрее минуты
        runCatching { LoginService.start(activity) }
    }

    override fun close(isBack: Boolean) {
        LoginService.stop(activity)
        if (!isBack) return
        // страница у браузера, а не поверх нас — система может и не пустить: тогда человек вернётся сам, страница об этом просит
        runCatching {
            activity.startActivity(
                Intent(activity, activity.javaClass).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }

    private companion object {
        /** По этому ключу браузер понимает, что просят вкладку. Пустое значение — без связи с ней. */
        const val TAB = "android.support.customtabs.extra.SESSION"
    }
}
