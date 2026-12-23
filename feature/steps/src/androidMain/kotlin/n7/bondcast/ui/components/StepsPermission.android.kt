package n7.bondcast.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

@Composable
internal actual fun rememberStepsPermission(onResult: (Boolean) -> Unit): StepsPermission {
    val context = LocalContext.current
    // до Android 10 распознавание активности разрешения не требовало
    val permissionNeeded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    var granted by remember {
        mutableStateOf(
            !permissionNeeded ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        granted = allowed
        denied = !allowed
        onResult(allowed)
    }
    return remember(granted, denied, launcher) {
        object : StepsPermission {
            override val granted: Boolean = granted
            override val denied: Boolean = denied
            override fun request() = launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }
}
