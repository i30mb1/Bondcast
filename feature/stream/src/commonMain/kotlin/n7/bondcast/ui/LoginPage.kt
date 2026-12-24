package n7.bondcast.ui

import androidx.compose.runtime.Composable
import n7.bondcast.stream.LoginBrowser

/** Android — вкладка браузера, iPhone — страница внутри приложения. */
@Composable
internal expect fun rememberLoginBrowser(): LoginBrowser
