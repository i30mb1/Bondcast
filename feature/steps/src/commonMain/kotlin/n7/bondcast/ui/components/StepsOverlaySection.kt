package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.steps.generated.resources.*
import n7.bondcast.steps.StepsStatus
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.stringResource

/**
 * Карточка шагомера в окне оверлеев. Самого числа тут нет: оно и так висит в кадре.
 *
 * Разрешение на шагомер (Android — ACTIVITY_RECOGNITION, iOS — Motion & Fitness) просим здесь же, при включении — до этого
 * момента шаги никому не нужны, и лишний системный диалог на старте приложения незачем.
 */
@Composable
public fun StepsOverlaySection(
    wanted: Boolean,
    status: StepsStatus,
    onEnabled: (Boolean) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sensorAvailable = status != StepsStatus.NO_SENSOR
    val enabled = status.switchedOn(wanted)
    // раз считает, доступ есть: выдать его могли в настройках, мимо нашего запроса
    val counting = status == StepsStatus.READY
    // включаем, только если человек согласился — иначе рамка висела бы с нулём
    val permission = rememberStepsPermission { allowed -> if (allowed) onEnabled(true) }

    // обнуление не отменить, а окно открывают прямо в эфире: случайный тап стёр бы всё, что находили за день
    var confirming by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        if (!confirming) return@LaunchedEffect
        delay(CONFIRM_TIMEOUT_MS)
        confirming = false
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DiscordColors.plate, ChipShape)
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        StreetSwitchRow(
            label = stringResource(Res.string.steps_section_title),
            checked = enabled,
            enabled = sensorAvailable,
            onCheckedChange = { on -> if (on && !permission.granted) permission.request() else onEnabled(on) },
            leading = { StepsIcon(color = Color.White) },
        )
        val trouble = when {
            !sensorAvailable -> Res.string.steps_no_sensor
            status == StepsStatus.NO_ACCESS || (permission.denied && !counting) -> Res.string.steps_denied
            confirming -> Res.string.steps_reset_confirm
            else -> null
        }
        if (trouble != null) Text(stringResource(trouble), Modifier.padding(vertical = 4.dp), color = DiscordColors.textSecondary, style = streetBody)
        if (sensorAvailable && enabled) {
            StreetOutlineButton(
                text = stringResource(if (confirming) Res.string.steps_reset_again else Res.string.steps_reset),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
                strong = confirming,
            ) {
                if (confirming) onReset()
                confirming = !confirming
            }
        }
    }
}

private const val CONFIRM_TIMEOUT_MS = 4000L
