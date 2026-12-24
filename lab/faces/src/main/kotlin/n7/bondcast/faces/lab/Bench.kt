package n7.bondcast.faces.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import n7.bondcast.faces.Face
import n7.bondcast.faces.FaceFinder
import n7.bondcast.faces.FacePart

import n7.bondcast.faces.MediaPipeFaceFinder
import java.io.File

/**
 * Одни и те же кадры — всем моделям: сколько миллисекунд и сколько лиц. Точки складываются в файл, чтобы сверить их на
 * компьютере. Кадры — папки с картинками в files/frames, по порядку имён.
 */
internal class Bench(private val context: Context) {

    private val root = checkNotNull(context.getExternalFilesDir(null))

    fun run(only: String?) {
        val clips = File(root, "frames").listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }
        val finders = listOf<Pair<String, () -> FaceFinder>>(
            "mlkit" to { MlKitFaceFinder(.1f) },
            "mlkit-far" to { MlKitFaceFinder(.03f) },
            "mp-stock" to { MediaPipeFaceFinder(context, 4, model = "stock.task") },
            "mp-sparse" to { MediaPipeFaceFinder(context, 4, model = "sparse.task") },
            "mp-1" to { MediaPipeFaceFinder(context, 1) },
            "mp-4" to { MediaPipeFaceFinder(context, 4) },
            "mp-4-gpu" to { MediaPipeFaceFinder(context, 4, isGpu = true) },
        ).filter { only == null || it.first in only.split(',') }
        for (clip in clips) {
            val frames = clip.listFiles().orEmpty().sortedBy { it.name }.map { read(it) }
            for ((name, create) in finders) {
                runCatching { measure(clip.name, name, frames, create) }.onFailure { Log.w(TAG, "$name на ${clip.name} не вышло", it) }
            }
            frames.forEach { it.bitmap.recycle() }
        }
        Log.i(TAG, "DONE")
    }

    private class Frame(val name: String, val bitmap: Bitmap)

    private fun read(file: File) = Frame(file.nameWithoutExtension, BitmapFactory.decodeFile(file.path))

    private fun measure(clip: String, name: String, frames: List<Frame>, create: () -> FaceFinder) {
        val started = System.nanoTime()
        val finder = create()
        val ready = (System.nanoTime() - started) / 1e6
        val times = ArrayList<Double>()
        val out = StringBuilder()
        finder.use {
            // прогрев: первый разбор в разы дольше
            repeat(3) { i -> finder.find(frames.first().bitmap, i * STEP_NS) }
            frames.forEachIndexed { i, frame ->
                val from = System.nanoTime()
                val faces = finder.find(frame.bitmap, (i + 10) * STEP_NS)
                times += (System.nanoTime() - from) / 1e6
                out.append(frame.name).append(faces.joinToString("") { " | " + it.dump() }).append('\n')
            }
        }
        File(root, "points").apply { mkdirs() }.resolve("$clip-$name.txt").writeText(out.toString())
        val sorted = times.sorted()
        val lines = out.lines().filter { it.isNotEmpty() }
        Log.i(
            TAG,
            "%-10s %-10s старт %4.0f мс | медиана %5.1f p95 %5.1f макс %5.1f | с лицом %3d%% | лиц %d".format(
                clip, name, ready, sorted[sorted.size / 2], sorted[sorted.size * 95 / 100], sorted.last(),
                lines.count { '|' in it } * 100 / lines.size, lines.sumOf { line -> line.count { it == '|' } },
            ),
        )
    }

    private fun Face.dump() = FacePart.entries.joinToString(" ") { "%.1f,%.1f".format(java.util.Locale.ROOT, x(it), y(it)) }

    companion object {
        const val TAG = "FacesLab"
        private const val STEP_NS = 33_333_333L
    }
}
