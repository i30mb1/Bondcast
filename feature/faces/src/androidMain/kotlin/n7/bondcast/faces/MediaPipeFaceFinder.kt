package n7.bondcast.faces

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.nio.ByteBuffer

/**
 * Точки лица от MediaPipe: своя модель внутри приложения, без сервисов Google. Между кадрами следит сама и поиск повторяет,
 * только если лиц меньше [maxFaces].
 *
 * `faces.task` — штатная модель, в которой поиск лица заменён на дальний BlazeFace той же Google: штатный рассчитан на селфи и
 * лицо мельче четверти кадра не видит. Как собрать — README модуля.
 */
public class MediaPipeFaceFinder(
    context: Context,
    maxFaces: Int,
    isGpu: Boolean = false,
    model: String = "faces.task",
) : FaceFinder {

    private val landmarker = faceLandmarker(context, model, RunningMode.VIDEO, maxFaces, isGpu)
    private var lastMs = 0L

    override fun find(frame: Bitmap, timeNs: Long): List<Face> {
        // время обязано расти, иначе MediaPipe бросает
        lastMs = maxOf(lastMs + 1, timeNs / 1_000_000)
        return landmarker.detectForVideo(BitmapImageBuilder(frame).build(), lastMs).faceLandmarks()
            .map { it.toFace(frame.width.toFloat(), frame.height.toFloat()) }
    }

    override fun close(): Unit = landmarker.close()
}

/** Открыт для приложения проб. */
public fun faceLandmarker(context: Context, model: String, mode: RunningMode, maxFaces: Int, isGpu: Boolean = false): FaceLandmarker =
    FaceLandmarker.createFromOptions(
        context,
        FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetBuffer(context.asset(model))
                    .setDelegate(if (isGpu) Delegate.GPU else Delegate.CPU)
                    .build(),
            )
            .setRunningMode(mode)
            .setNumFaces(maxFaces)
            .build(),
    )

/** По имени MediaPipe открывает только несжатые файлы, а вторую модель из того же файла роняет (google-ai-edge/mediapipe#6369). */
private fun Context.asset(name: String): ByteBuffer {
    val bytes = assets.open(name).use { it.readBytes() }
    return ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { rewind() }
}

/** Номера — в сетке лица MediaPipe из 478 точек. */
private val MESH = mapOf(
    FacePart.EYE_LEFT to 468,
    FacePart.EYE_RIGHT to 473,
    FacePart.MOUTH_LEFT to 61,
    FacePart.MOUTH_RIGHT to 291,
    FacePart.SIDE_LEFT to 234,
    FacePart.SIDE_RIGHT to 454,
    FacePart.LIP_TOP to 13,
    FacePart.LIP_BOTTOM to 14,
    FacePart.NOSE to 4,
    FacePart.CHIN to 152,
    FacePart.FOREHEAD to 10,
)

/** Открыт для приложения проб. */
public fun List<NormalizedLandmark>.toFace(width: Float, height: Float, left: Float = 0f, top: Float = 0f): Face {
    val mesh = FloatArray(Face.MESH_POINTS * 3)
    for (i in 0 until Face.MESH_POINTS) {
        val point = get(i)
        mesh[i * 3] = left + point.x() * width
        mesh[i * 3 + 1] = top + point.y() * height
        // глубина у MediaPipe — в долях ширины
        mesh[i * 3 + 2] = point.z() * width
    }
    return Face.of(mesh = mesh) { part -> MESH.getValue(part).let { mesh[it * 3] to mesh[it * 3 + 1] } }
}
