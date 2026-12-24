package n7.bondcast.ui

import android.content.pm.ActivityInfo
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import n7.bondcast.qr.BarcodeAnalyzer
import java.util.concurrent.Executors

@Composable
internal actual fun QrCamera(
    torchOn: Boolean,
    onReady: (hasTorch: Boolean) -> Unit,
    onFailed: (busy: Boolean) -> Unit,
    onCode: (String) -> Unit,
    modifier: Modifier,
    visible: Boolean,
) {
    LockScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnFailed by rememberUpdatedState(onFailed)

    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var boundUseCases by remember { mutableStateOf<Array<UseCase>>(emptyArray()) }

    LaunchedEffect(lifecycleOwner) {
        val cameraProvider = runCatching { ProcessCameraProvider.awaitInstance(context) }.getOrNull()
        if (cameraProvider == null) {
            currentOnFailed(false)
            return@LaunchedEffect
        }
        provider = cameraProvider
        val preview = Preview.Builder().build().apply {
            setSurfaceProvider { request -> surfaceRequest = request }
        }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            // слушатель ML Kit зовётся на главном потоке — состояние экрана можно трогать сразу
            .apply { setAnalyzer(analysisExecutor, BarcodeAnalyzer { raw -> currentOnCode(raw) }) }
        boundUseCases = arrayOf(preview, analysis)
        // без unbindAll(): чтобы не сорвать живой эфир, снимаем только свои use-case на выходе
        runCatching {
            cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }
            .onSuccess {
                camera = it
                currentOnReady(it.cameraInfo.hasFlashUnit())
            }
            .onFailure { currentOnFailed(true) }
    }

    SideEffect(camera, torchOn) {
        runCatching { camera?.cameraControl?.enableTorch(torchOn) }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { camera?.cameraControl?.enableTorch(false) }
            if (boundUseCases.isNotEmpty()) runCatching { provider?.unbind(*boundUseCases) }
            analysisExecutor.shutdown()
        }
    }

    if (visible) {
        surfaceRequest?.let { request -> CameraXViewfinder(surfaceRequest = request, modifier = modifier) }
    }
}
