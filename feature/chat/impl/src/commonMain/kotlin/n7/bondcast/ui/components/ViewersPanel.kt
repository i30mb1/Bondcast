package n7.bondcast.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.chat.impl.generated.resources.*
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody

/** Глазок — глиф «зрители», используется и в плашке статуса эфира, и как часть панели. */
@Composable
public fun ViewersIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.14f)
        val eye = Path().apply {
            moveTo(w * 0.04f, h * 0.5f)
            quadraticBezierTo(w * 0.5f, h * 0.02f, w * 0.96f, h * 0.5f)
            quadraticBezierTo(w * 0.5f, h * 0.98f, w * 0.04f, h * 0.5f)
            close()
        }
        drawPath(eye, color, style = stroke)
        drawCircle(color = color, radius = w * 0.16f, center = Offset(w / 2f, h / 2f))
    }
}

/** Прокручиваемый список ников из чата (тап по плашке статуса эфира). Twitch не отдаёт зрителей видео — только чата. */
@Composable
public fun ViewersPanel(
    total: Int,
    names: List<String>,
    onClose: () -> Unit,
) {
    // список приходит страницами, и пока его листают, люди переходят: одно имя бывает дважды, а ключи обязаны различаться
    val unique = remember(names) { names.distinct() }
    StreetPanelScaffold(title = stringResource(Res.string.viewers_panel_title), onClose = onClose, scrollable = unique.isEmpty()) {
        Text(
            text = pluralizeViewers(total),
            color = DiscordColors.textPrimary,
            style = streetBody,
        )
        if (unique.isEmpty()) {
            Text(
                text = stringResource(Res.string.viewers_panel_empty_label),
                color = DiscordColors.textSecondary,
                style = streetBody,
            )
        } else {
            // имён бывает тысяча: создаём только те, что видно
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(unique, key = { it }, contentType = { "name" }) { name ->
                    Text(
                        text = name,
                        color = DiscordColors.textSecondary,
                        style = streetBody,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
public fun pluralizeViewers(count: Int): String = pluralStringResource(Res.plurals.viewers_panel_count, count, count)
