package n7.bondcast.faces.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import n7.bondcast.faces.FaceEffectOverlay
import n7.bondcast.faces.FaceEffects
import n7.bondcast.faces.FaceTarget
import n7.bondcast.faces.FaceTracker
import n7.bondcast.faces.MediaPipeFaceFinder
import n7.bondcast.overlay.AndroidOverlayCanvas
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlaySize
import java.io.File

/**
 * Эффект поверх ролика, кадр за кадром, тем же кодом, что в эфире: программный холст 1080p, как у CameraX, модель разбирает
 * каждый второй кадр. Картинки — в files/out, время рисования — в журнал.
 */
internal class Render(private val context: Context) {

    private val root = checkNotNull(context.getExternalFilesDir(null))

    fun run(clip: String, effects: List<String>, target: FaceTarget, fps: Int, save: Boolean) {
        val files = File(root, "frames/$clip").listFiles().orEmpty().sortedBy { it.name }
        for (id in effects) {
            if (FaceEffects.byId(id) != null) one(files, clip, id, target, fps, save) else Log.w(TAG, "нет эффекта $id")
        }
        Log.i(TAG, "DONE")
    }

    private fun one(files: List<File>, clip: String, id: String, target: FaceTarget, fps: Int, save: Boolean) {
        val out = File(root, "out/$clip-$id").apply { deleteRecursively(); mkdirs() }
        val tracker = FaceTracker()
        var time = 1_000_000_000L
        val overlay = FaceEffectOverlay(tracker) { time }
        val layer = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val layerCanvas = Canvas(layer)
        val picture = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val pictureCanvas = Canvas(picture)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val whole = Rect(0, 0, WIDTH, HEIGHT)
        val canvas = AndroidOverlayCanvas()
        val times = ArrayList<Double>()
        val step = 1_000_000_000L / fps
        MediaPipeFaceFinder(context, if (target == FaceTarget.ALL) 4 else 1).use { finder ->
            var i = 0
            while (i < files.size) {
                val frame = BitmapFactory.decodeFile(files[i].path)
                if (i % 2 == 0) {
                    val scale = WIDTH.toFloat() / frame.width
                    tracker.update(finder.find(frame, time).map { it.scaled(scale) }, time)
                }
                if (i == 2) overlay.play(FaceEffects.byId(id)!!, target)
                val from = System.nanoTime()
                layer.eraseColor(0)
                overlay.draw(OverlayFrame(canvas.wrap(layerCanvas), OverlaySize(WIDTH, HEIGHT), 0, false))
                if (overlay.isPlaying) times += (System.nanoTime() - from) / 1e6
                if (save) {
                    pictureCanvas.drawBitmap(frame, null, whole, paint)
                    pictureCanvas.drawBitmap(layer, 0f, 0f, null)
                    File(out, "%04d.jpg".format(i)).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                }
                frame.recycle()
                time += step
                i++
            }
        }
        val sorted = times.sorted()
        if (sorted.isEmpty()) return
        Log.i(
            TAG, "рисование %-8s %-8s медиана %5.1f p95 %5.1f макс %5.1f мс".format(
                clip, id, sorted[sorted.size / 2], sorted[sorted.size * 95 / 100], sorted.last(),
            ),
        )
    }

    private companion object {
        const val WIDTH = 1920
        const val HEIGHT = 1080
        const val TAG = Bench.TAG
    }
}
