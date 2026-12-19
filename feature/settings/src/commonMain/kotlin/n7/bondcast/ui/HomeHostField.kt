package n7.bondcast.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import n7.bondcast.home.homeAddresses
import n7.bondcast.feature.settings.generated.resources.Res
import n7.bondcast.feature.settings.generated.resources.settings_home_host_info
import n7.bondcast.feature.settings.generated.resources.settings_home_host_label
import n7.bondcast.ui.components.DiscordField
import org.jetbrains.compose.resources.stringResource

/** Второй адрес того же сервера. Приходит с QR-кодом, поэтому новичку его не показываем. */
@Composable
internal fun HomeHostField(value: String, onValueChange: (String) -> Unit) {
    DiscordField(
        label = stringResource(Res.string.settings_home_host_label),
        value = value,
        onValueChange = onValueChange,
        keyboardType = KeyboardType.Decimal,
        // адрес из интернета домашним не бывает, и телефон его молча пропустит
        isError = value.isNotBlank() && homeAddresses(value).isEmpty(),
        modifier = Modifier.fillMaxWidth(),
        info = stringResource(Res.string.settings_home_host_info),
    )
}
