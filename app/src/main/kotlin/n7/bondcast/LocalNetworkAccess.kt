package n7.bondcast

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred

/** Разрешение ходить в домашнюю сеть. До Android 17 оно не нужно: хватало доступа в интернет. */
internal class LocalNetworkAccess(private val context: Context) {

    private var answer: CompletableDeferred<Boolean>? = null
    internal var ask: () -> Unit = {}

    /**
     * Что ответили системному окну. Отдельно от [request]: если экран пересоздали, пока окно открыто
     * (раскрыли складной, сменилась тема), новый вопрос система сразу отклоняет, а настоящий ответ
     * приходит позже и ждать его уже некому.
     */
    internal var allowed: Boolean by mutableStateOf(granted)
        private set

    val granted: Boolean
        get() = context.mayUseLocalNetwork()

    /** Спрашивает, если ещё не разрешено. После двух отказов система отвечает «нет» сама, без окна. */
    suspend fun request(): Boolean {
        if (granted) return true
        // двое спросили разом — окно одно, ответ общий
        val waiting = answer ?: CompletableDeferred<Boolean>().also {
            answer = it
            ask()
        }
        return waiting.await()
    }

    internal fun onAnswer(allowed: Boolean) {
        this.allowed = granted
        answer?.complete(allowed)
        answer = null
    }
}

internal fun Context.mayUseLocalNetwork(): Boolean = Build.VERSION.SDK_INT < ANDROID_17 ||
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

private const val ANDROID_17 = 37

@Composable
internal fun rememberLocalNetworkAccess(): LocalNetworkAccess {
    val context = LocalContext.current
    val access = remember(context) { LocalNetworkAccess(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), access::onAnswer)
    access.ask = { launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }
    return access
}

/**
 * Сервер или OBS в домашней сети — просим доступ до эфира, а не посреди него. Отказали — говорим,
 * чем это кончится: сама система о причине молчит, эфир просто не подключится.
 *
 * @param wanted доступ пригодится. @param needed без него эфира не будет; когда есть и внешний адрес, об отказе молчим.
 * @param blocked эфир уже не вышел, и дело в этом: с домашним Wi-Fi внешний адрес часто не открывается. Вышел — окно
 * закрывается само, иначе оно заслонит кнопки живого эфира. «Позже» действует до конца эфира ([onAir]): причина и так
 * остаётся на экране карточкой. Системное окно не спрашиваем — на него уже ответили.
 */
@Composable
internal fun LocalNetworkGate(access: LocalNetworkAccess, wanted: Boolean, needed: Boolean, blocked: Boolean, onAir: Boolean) {
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(wanted, needed) { denied = wanted && !access.request() && needed }
    var later by rememberSaveable { mutableStateOf(false) }
    SideEffect(onAir) { if (!onAir) later = false }
    val close = {
        denied = false
        if (onAir) later = true
    }
    // allowed — состояние, по нему окно закроется само; granted — разрешили тем временем в настройках телефона
    if (!denied && (!blocked || later) || access.allowed || access.granted) return
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.app_local_network_title)) },
        text = { Text(stringResource(R.string.app_local_network_text)) },
        confirmButton = {
            TextButton(
                onClick = {
                    close()
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                },
            ) { Text(stringResource(R.string.app_local_network_settings)) }
        },
        dismissButton = {
            TextButton(onClick = close) { Text(stringResource(R.string.app_local_network_later)) }
        },
    )
}
