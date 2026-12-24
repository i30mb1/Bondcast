package n7.bondcast.faces.lab

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import n7.bondcast.faces.Face
import n7.bondcast.faces.FaceFinder
import n7.bondcast.faces.FacePart

/** ML Kit — только для сравнения. Верхней губы и подбородка у него нет, их ставим на глаз. */
internal class MlKitFaceFinder(minFaceSize: Float) : FaceFinder {

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setMinFaceSize(minFaceSize)
            .enableTracking()
            .build(),
    )

    override fun find(frame: Bitmap, timeNs: Long): List<Face> =
        Tasks.await(detector.process(InputImage.fromBitmap(frame, 0))).mapNotNull { found ->
            fun at(type: Int) = found.getLandmark(type)?.position?.let { it.x to it.y }
            val left = at(FaceLandmark.LEFT_EYE) ?: return@mapNotNull null
            val right = at(FaceLandmark.RIGHT_EYE) ?: return@mapNotNull null
            val bottom = at(FaceLandmark.MOUTH_BOTTOM) ?: return@mapNotNull null
            val box = found.boundingBox
            Face.of(found.trackingId ?: 0) { part ->
                when (part) {
                    FacePart.EYE_LEFT -> left
                    FacePart.EYE_RIGHT -> right
                    FacePart.MOUTH_LEFT -> at(FaceLandmark.MOUTH_LEFT) ?: bottom
                    FacePart.MOUTH_RIGHT -> at(FaceLandmark.MOUTH_RIGHT) ?: bottom
                    FacePart.LIP_TOP, FacePart.LIP_BOTTOM -> bottom
                    FacePart.NOSE -> at(FaceLandmark.NOSE_BASE) ?: bottom
                    FacePart.SIDE_LEFT -> box.left.toFloat() to box.exactCenterY()
                    FacePart.SIDE_RIGHT -> box.right.toFloat() to box.exactCenterY()
                    FacePart.CHIN -> box.exactCenterX() to box.bottom.toFloat()
                    FacePart.FOREHEAD -> box.exactCenterX() to box.top.toFloat()
                }
            }
        }

    override fun close() = detector.close()
}
