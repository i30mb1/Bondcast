package n7.bondcast.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.ui.street.StreetPanelScaffold

/** Окно всего, что запекается в кадр. Новый оверлей — ещё одна карточка в [content]. */
@Composable
internal fun OverlaysPanel(
    expert: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    StreetPanelScaffold(
        title = stringResource(Res.string.overlays_panel_title),
        onClose = onClose,
        modifier = modifier,
        info = if (expert) stringResource(Res.string.overlays_info_main) else null,
        content = content,
    )
}
