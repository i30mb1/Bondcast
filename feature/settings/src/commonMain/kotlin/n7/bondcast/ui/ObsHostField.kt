package n7.bondcast.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import n7.bondcast.feature.settings.generated.resources.Res
import n7.bondcast.feature.settings.generated.resources.settings_obs_host_info
import n7.bondcast.feature.settings.generated.resources.settings_obs_host_label
import n7.bondcast.ui.components.DiscordField
import org.jetbrains.compose.resources.stringResource

/** Адрес OBS, если он не на компьютере с сервером. Пустое поле — обычный случай. */
@Composable
internal fun ObsHostField(value: String, onValueChange: (String) -> Unit) {
    DiscordField(
        label = stringResource(Res.string.settings_obs_host_label),
        value = value,
        onValueChange = onValueChange,
        keyboardType = KeyboardType.Decimal,
        modifier = Modifier.fillMaxWidth(),
        info = stringResource(Res.string.settings_obs_host_info),
    )
}
