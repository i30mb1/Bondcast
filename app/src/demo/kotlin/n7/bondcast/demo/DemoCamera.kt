package n7.bondcast.demo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import n7.bondcast.camerax.CameraCapabilities
import n7.bondcast.camerax.CameraHost
import n7.bondcast.camerax.PipLayout
import n7.bondcast.overlay.AndroidOverlayCanvas
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.steps.StepsMath
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.ui.components.StepsIcon

/**
 * Вместо камеры — нарисованная улица. Она неподвижна, поэтому все кадры экрана в замере — от интерфейса.
 *
 * @param compositor наложения рисуются поверх улицы тем же кодом, что и в кадр эфира; null — их нет.
 */
internal class DemoCamera(private val overlay: StepsOverlay?, private val compositor: OverlayCompositor?) : CameraHost {

    override val capabilities: StateFlow<CameraCapabilities> =
        MutableStateFlow(CameraCapabilities(generation = 1, ready = true, lowLightBoost = true, exposureRange = -12..12, exposureStepEv = 1f / 6))
    override val nightModeRecommended: StateFlow<Boolean> = MutableStateFlow(false)
    override val pipSupported: StateFlow<Boolean> = MutableStateFlow(true)
    override val pipWanted = MutableStateFlow(false)
    override val pipLayout = MutableStateFlow(PipLayout())
    override val stabilizationSupported: StateFlow<Boolean> = MutableStateFlow(true)
    override val stabilizationWanted = MutableStateFlow(true)
    override val stabilizationActive: StateFlow<Boolean> = stabilizationWanted
    override val noiseReductionSupported: StateFlow<Boolean> = MutableStateFlow(true)
    override val noiseReductionWanted = MutableStateFlow(true)

    override fun setPipWanted(value: Boolean) { pipWanted.value = value }
    override fun setPipLayout(layout: PipLayout) { pipLayout.value = layout }
    override fun setPipMainIsBack(value: Boolean) { pipLayout.value = pipLayout.value.copy(mainIsBack = value) }
    override fun setStabilizationWanted(value: Boolean) { stabilizationWanted.value = value }
    override fun setNoiseReductionWanted(value: Boolean) { noiseReductionWanted.value = value }
    override fun setAeAwbLock(locked: Boolean): Unit = Unit
    override fun setLowLightBoost(enabled: Boolean): Unit = Unit
    override fun setExposureIndex(index: Int): Unit = Unit

    @Composable
    override fun Preview(cameraId: String?, aspectRatio: Float, gesturesEnabled: Boolean, modifier: Modifier) {
        Box(modifier, contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.aspectRatio(aspectRatio).street()) {
                val pip by pipWanted.collectAsState()
                if (pip) {
                    // настоящую врезку тоже рисует камера: здесь только место, чтобы было видно, идёт ли она за пальцем
                    val place by pipLayout.collectAsState()
                    Box(
                        Modifier
                            .offset(maxWidth * place.offsetX, maxHeight * place.offsetY)
                            .size(maxWidth * place.scale, maxHeight * place.scale)
                            .background(Color(0xFF2F3A4E))
                            .border(2.dp, Color.White),
                    )
                }
                if (compositor != null) Overlays(compositor)
                if (overlay != null) {
                    // настоящую рамку рисует камера прямо в кадр, здесь — такая же поверх картинки
                    val badge by produceState(overlay.steps to overlay.position, overlay) {
                        while (true) {
                            value = overlay.steps to overlay.position
                            delay(50)
                        }
                    }
                    val frameHeight = maxHeight
                    val scale = frameHeight / 1080f
                    Box(
                        modifier = Modifier
                            .offset(maxWidth * badge.second.x, maxHeight * badge.second.y)
                            .size(scale * 300f, scale * 96f)
                            .background(Color.Black.copy(alpha = 0.59f), RoundedCornerShape(scale * 18f))
                            .border(scale * 3f, Color.White.copy(alpha = 0.86f), RoundedCornerShape(scale * 18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        StepsIcon(Color.White, Modifier.align(Alignment.CenterStart).offset(scale * 18f).size(scale * 46f))
                        Text(StepsMath.format(badge.first), Modifier.offset(scale * 26f), color = Color.White, fontSize = (frameHeight.value * 0.05f).sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    @Composable
    private fun Overlays(compositor: OverlayCompositor) {
        val change by produceState(0, compositor) { compositor.changes.collect { value++ } }
        val overlayCanvas = remember { AndroidOverlayCanvas() }
        Canvas(Modifier.fillMaxSize()) {
            // прочитать здесь и значит перерисовать, когда сменится
            change
            val frame = OverlaySize(size.width.toInt(), size.height.toInt())
            drawIntoCanvas { compositor.drawAll(OverlayFrame(overlayCanvas.wrap(it.nativeCanvas), frame, rotationDegrees = 0, isMirror = false)) }
        }
    }

    private fun Modifier.street(): Modifier = fillMaxSize().drawWithCache {
        val w = size.width
        val h = size.height
        val sky = Brush.verticalGradient(listOf(Color(0xFF56708F), Color(0xFFA08C8C)), endY = h * 0.7f)
        val ground = Brush.verticalGradient(listOf(Color(0xFF6E665F), Color(0xFF3B3A42)), startY = h * 0.7f, endY = h)
        fun shape(vararg points: Float) = Path().apply {
            moveTo(points[0] * w, points[1] * h)
            for (i in 2 until points.size step 2) lineTo(points[i] * w, points[i + 1] * h)
            close()
        }
        val left = shape(0f, 0f, 0.37f, 0f, 0.42f, 0.15f, 0.42f, 0.72f, 0f, 0.82f)
        val right = shape(0.84f, 0f, 1f, 0f, 1f, 0.8f, 0.78f, 0.72f, 0.78f, 0.18f)
        onDrawBehind {
            drawRect(sky)
            drawRect(Color(0xFFA08C8C), Offset(w * 0.42f, h * 0.33f), Size(w * 0.36f, h * 0.4f))
            drawRect(ground, Offset(0f, h * 0.72f), Size(w, h * 0.28f))
            drawPath(left, Color(0xFF6A5757))
            drawPath(right, Color(0xFF7A6664))
            drawRect(Color(0xFFEFC27C), Offset(0f, h * 0.47f), Size(w * 0.355f, h * 0.3f))
            for (i in 0..2) drawRect(Color(0xFFF2D193), Offset(w * (0.015f + 0.115f * i), h * 0.12f), Size(w * 0.06f, h * 0.15f))
            drawRect(Color(0xFF2F3A4E), Offset(w * 0.605f, h * 0.55f), Size(w * 0.055f, h * 0.24f))
            drawCircle(Color(0xFFC79374), h * 0.04f, Offset(w * 0.632f, h * 0.51f))
        }
    }
}
