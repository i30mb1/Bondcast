package n7.bondcast.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import platform.CoreMotion.CMAuthorizationStatusAuthorized
import platform.CoreMotion.CMAuthorizationStatusNotDetermined
import platform.CoreMotion.CMPedometer
import platform.Foundation.NSDate
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * На iOS отдельного запроса нет: системный диалог Motion & Fitness появляется при первом
 * обращении к шагомеру. Запрос — пустой опрос за последнюю секунду.
 */
@Composable
internal actual fun rememberStepsPermission(onResult: (Boolean) -> Unit): StepsPermission {
    var status by remember { mutableStateOf(CMPedometer.authorizationStatus()) }
    return remember(status) {
        object : StepsPermission {
            override val granted: Boolean = status == CMAuthorizationStatusAuthorized
            override val denied: Boolean = !granted && status != CMAuthorizationStatusNotDetermined

            override fun request() {
                if (status != CMAuthorizationStatusNotDetermined) {
                    onResult(granted)
                    return
                }
                val now = NSDate()
                CMPedometer().queryPedometerDataFromDate(NSDate(now.timeIntervalSinceReferenceDate - 1.0), now) { _, _ ->
                    dispatch_async(dispatch_get_main_queue()) {
                        status = CMPedometer.authorizationStatus()
                        // вопроса так и не было — значит, спрашивать не о чем: датчика нет, и об этом скажет сам шагомер
                        onResult(status == CMAuthorizationStatusAuthorized || status == CMAuthorizationStatusNotDetermined)
                    }
                }
            }
        }
    }
}
