package n7.bondcast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import n7.bondcast.feature.settings.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Политика конфиденциальности на сайте. App Store требует ссылку и внутри приложения, не только в карточке. */
@Composable
internal fun PrivacyLink() {
    val uriHandler = LocalUriHandler.current
    val url = stringResource(Res.string.settings_privacy_url)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // браузера может не быть — это не повод ронять приложение
        Link(stringResource(Res.string.settings_privacy_button)) { runCatching { uriHandler.openUri(url) } }
    }
}
