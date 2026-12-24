package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureTorchModeOff
import platform.AVFoundation.AVCaptureTorchModeOn
import platform.AVFoundation.AVCaptureVideoOrientation
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeLeft
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeRight
import platform.AVFoundation.AVCaptureVideoOrientationPortrait
import platform.AVFoundation.AVCaptureVideoOrientationPortraitUpsideDown
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.hasTorch
import platform.AVFoundation.requestAccessForMediaType
import platform.AVFoundation.torchMode
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.QuartzCore.CATransaction
import platform.UIKit.UIDeviceOrientationDidChangeNotification
import platform.UIKit.UIInterfaceOrientation
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UIView
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun QrCamera(
    torchOn: Boolean,
    onReady: (hasTorch: Boolean) -> Unit,
    onFailed: (busy: Boolean) -> Unit,
    onCode: (String) -> Unit,
    modifier: Modifier,
    visible: Boolean,
) {
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnFailed by rememberUpdatedState(onFailed)
    val scanner = remember { QrScannerSession { raw -> currentOnCode(raw) } }

    LaunchedEffect(scanner) {
        scanner.open(onReady = { currentOnReady(it) }, onFailed = { currentOnFailed(it) })
    }
    SideEffect(scanner, torchOn) { scanner.setTorch(torchOn) }
    DisposableEffect(scanner) { onDispose { scanner.close() } }

    if (visible) {
        UIKitView(factory = { PreviewView(scanner) }, modifier = modifier)
    }
}

/** UIView, у которой слой превью всегда по размеру самой вьюхи и повёрнут вместе с окном. */
@OptIn(ExperimentalForeignApi::class)
private class PreviewView(private val scanner: QrScannerSession) : UIView(frame = CGRectZero.readValue()) {
    init {
        layer.addSublayer(scanner.previewLayer)
    }

    private var rotationObserver: NSObjectProtocol? = null

    // переворот на 180° (бывает на iPad) размера вьюхи не меняет, и сама раскладка не позовётся
    override fun didMoveToWindow() {
        super.didMoveToWindow()
        val center = NSNotificationCenter.defaultCenter
        rotationObserver?.let(center::removeObserver)
        rotationObserver = if (window == null) {
            null
        } else {
            center.addObserverForName(UIDeviceOrientationDidChangeNotification, null, NSOperationQueue.mainQueue) { _ -> setNeedsLayout() }
        }
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        scanner.previewLayer.frame = bounds
        window?.windowScene?.let { scanner.setOrientation(it.interfaceOrientation) }
        CATransaction.commit()
    }
}

/** Сеанс камеры: задняя камера, превью и распознавание QR средствами AVFoundation. */
@OptIn(ExperimentalForeignApi::class)
private class QrScannerSession(private val onCode: (String) -> Unit) {

    private val session = AVCaptureSession()
    val previewLayer = AVCaptureVideoPreviewLayer(session = session).apply {
        videoGravity = AVLayerVideoGravityResizeAspectFill
    }
    private var device: AVCaptureDevice? = null
    private var orientation: AVCaptureVideoOrientation = AVCaptureVideoOrientationPortrait

    // делегат держим сами: AVFoundation хранит на него слабую ссылку
    private val delegate = object : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
        override fun captureOutput(
            output: AVCaptureOutput,
            didOutputMetadataObjects: List<*>,
            fromConnection: AVCaptureConnection,
        ) {
            didOutputMetadataObjects.filterIsInstance<AVMetadataMachineReadableCodeObject>()
                .firstNotNullOfOrNull { it.stringValue }
                ?.let(onCode)
        }
    }

    fun open(onReady: (Boolean) -> Unit, onFailed: (Boolean) -> Unit) {
        when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
            AVAuthorizationStatusAuthorized -> configure(onReady, onFailed)
            AVAuthorizationStatusNotDetermined -> AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted ->
                dispatch_async(dispatch_get_main_queue()) {
                    if (granted) configure(onReady, onFailed) else onFailed(false)
                }
            }
            else -> onFailed(false)
        }
    }

    private fun configure(onReady: (Boolean) -> Unit, onFailed: (Boolean) -> Unit) {
        val camera = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)
        val input = camera?.let { AVCaptureDeviceInput.deviceInputWithDevice(it, null) }
        if (camera == null || input == null || !session.canAddInput(input)) {
            onFailed(true)
            return
        }
        session.beginConfiguration()
        session.addInput(input)
        val output = AVCaptureMetadataOutput()
        if (session.canAddOutput(output)) {
            session.addOutput(output)
            output.setMetadataObjectsDelegate(delegate, dispatch_get_main_queue())
            output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        }
        session.commitConfiguration()
        applyOrientation()
        device = camera
        // startRunning блокирует поток на время открытия камеры — не на главном
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            session.startRunning()
        }
        onReady(camera.hasTorch)
    }

    /** Слой сам за экраном не поворачивается: без этого в ландшафте (iPad) картинка лежит на боку. */
    fun setOrientation(value: UIInterfaceOrientation) {
        orientation = when (value) {
            UIInterfaceOrientationPortraitUpsideDown -> AVCaptureVideoOrientationPortraitUpsideDown
            UIInterfaceOrientationLandscapeLeft -> AVCaptureVideoOrientationLandscapeLeft
            UIInterfaceOrientationLandscapeRight -> AVCaptureVideoOrientationLandscapeRight
            else -> AVCaptureVideoOrientationPortrait
        }
        applyOrientation()
    }

    // соединение у слоя появляется только вместе с камерой, а раскладка бывает и раньше
    private fun applyOrientation() {
        val connection = previewLayer.connection ?: return
        if (connection.supportsVideoOrientation) connection.videoOrientation = orientation
    }

    fun setTorch(on: Boolean) {
        val camera = device ?: return
        if (!camera.hasTorch) return
        if (camera.lockForConfiguration(null)) {
            camera.torchMode = if (on) AVCaptureTorchModeOn else AVCaptureTorchModeOff
            camera.unlockForConfiguration()
        }
    }

    fun close() {
        setTorch(false)
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            session.stopRunning()
        }
    }
}
