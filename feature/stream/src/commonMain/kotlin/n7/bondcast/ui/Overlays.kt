package n7.bondcast.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import n7.bondcast.ui.street.panelEnter
import n7.bondcast.ui.street.panelExit

internal enum class Panel { CAMERA, LINK, HEAT, OBS, CHAT, OVERLAYS, VIEWERS }

/**
 * Окна экрана эфира: открыто одно за раз. Тап по своей кнопке закрывает, тап мимо и «назад» — тоже.
 *
 * Читать [isOpen] внутри того, что от него меняется, а не в корне экрана: иначе открытие окна перерисует всё.
 */
internal class PanelManager(initial: Panel? = null) {
    var current by mutableStateOf(initial)
        private set

    val anyOpen: Boolean get() = current != null

    fun isOpen(panel: Panel): Boolean = current == panel

    fun toggle(panel: Panel) {
        current = if (current == panel) null else panel
    }

    fun open(panel: Panel) {
        current = panel
    }

    fun close() {
        current = null
    }
}

/** Открытое окно переживает поворот и складывание. */
@Composable
internal fun rememberPanels(): PanelManager = rememberSaveable(
    saver = Saver(save = { it.current?.name.orEmpty() }, restore = { name -> PanelManager(Panel.entries.find { it.name == name }) }),
) { PanelManager() }

/** Окно поверх кадра. Чат открывается справа: слева идут сами сообщения, и видно, что меняется. */
@Composable
internal fun BoxScope.PanelSlot(
    panels: PanelManager,
    panel: Panel,
    content: @Composable () -> Unit,
) {
    val fromStart = panel != Panel.CHAT
    AnimatedVisibility(
        visible = panels.isOpen(panel),
        enter = panelEnter(fromStart),
        exit = panelExit(fromStart),
        modifier = Modifier
            .align(if (fromStart) Alignment.TopStart else Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            // справа — место под ряд кнопок: на узком экране окно не должно его закрыть
            .padding(start = 16.dp, top = 16.dp, end = if (fromStart) 64.dp else 72.dp, bottom = 16.dp),
    ) {
        content()
    }
}
