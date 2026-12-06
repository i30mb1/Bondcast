package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.steps.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetIconChip
import n7.bondcast.ui.street.StreetSection
import n7.bondcast.ui.street.streetBody

/**
 * Блок шагомера в окне оверлеев: включить, выключить, обнулить — три кнопки в одном ряду.
 *
 * Самого числа тут нет: оно и так висит в кадре, а окно должно оставаться компактным — это лишь
 * пульт для оверлея, а не второй экран с показаниями.
 *
 * Разрешение на шагомер (Android — ACTIVITY_RECOGNITION, iOS — Motion & Fitness) просим здесь же, при включении — до этого
 * момента шаги никому не нужны, и лишний системный диалог на старте приложения незачем.
 */
@Composable
public fun StepsOverlaySection(
    enabled: Boolean,
    sensorAvailable: Boolean,
    onEnabled: (Boolean) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // включаем только если пользователь согласился — иначе рамка висела бы с нулём
    val permission = rememberStepsPermission { allowed -> if (allowed) onEnabled(true) }

    // подтверждение обнуления: кнопка необратимая, а окно открывают прямо в эфире — случайный тап
    // стёр бы накопленное за стрим число. Первый тап подсвечивает кнопку, второй обнуляет
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        if (!confirming) return@LaunchedEffect
        delay(CONFIRM_TIMEOUT_MS)
        confirming = false
    }

    StreetSection(
        title = stringResource(Res.string.steps_section_title),
        modifier = modifier,
        leading = { StepsIcon(color = DiscordColors.accent) },
        info = stringResource(Res.string.steps_info_main),
    ) {
        if (!sensorAvailable) {
            Text(
                text = stringResource(Res.string.steps_no_sensor),
                color = DiscordColors.textSecondary,
                style = streetBody,
            )
            return@StreetSection
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            StreetChip(stringResource(Res.string.steps_burn_in_on), enabled, Modifier.weight(1f)) {
                if (permission.granted) onEnabled(true) else permission.request()
            }
            StreetChip(stringResource(Res.string.steps_burn_in_off), !enabled, Modifier.weight(1f)) { onEnabled(false) }
            StreetIconChip(
                selected = confirming,
                onClick = {
                    if (confirming) {
                        onReset()
                        confirming = false
                    } else {
                        confirming = true
                    }
                },
            ) { color -> RefreshIcon(color = color) }
        }

        val hint = when {
            confirming -> stringResource(Res.string.steps_reset_confirm)
            !permission.granted -> stringResource(Res.string.steps_permission_hint)
            enabled -> stringResource(Res.string.steps_drag_hint)
            else -> null
        }
        if (hint != null) {
            Text(
                text = hint,
                color = if (confirming) DiscordColors.accent else DiscordColors.textSecondary,
                style = streetBody,
            )
        }
    }
}

private const val CONFIRM_TIMEOUT_MS = 3000L
