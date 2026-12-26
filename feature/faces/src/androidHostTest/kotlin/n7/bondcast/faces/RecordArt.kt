package n7.bondcast.faces

import java.io.File
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.test.Test

/**
 * Пишет показ на нарисованном ролике для lab/faces/shader/replay.mjs; как запускать — в README. Без -Pfaces.record ничего не делает.
 *
 * Запись: эффект:ролик:land или port, можно ещё :light и части, например :steam:fire:horns (их нет — обычный вид); несколько — через запятую.
 */
class RecordArt {

    @Test
    fun `записать показ`() {
        val jobs = System.getProperty("faces.record") ?: return
        val clips = File(checkNotNull(System.getProperty("faces.clips")) { "нет -Pfaces.clips" })
        for (job in jobs.split(',')) record(job.split(':'), clips)
    }

    private fun record(job: List<String>, clips: File) {
        val (look, name, mode) = job
        val isLight = "light" in job
        val known = FaceLook.valueOf(look.uppercase())
        val parts = LookPart.entries.filter { it.look == known && it.id in job }.toSet().ifEmpty { known.usualParts }
        val clip = Clip(clips.resolve("gl/data/$name.json"))
        val isUpright = mode == "port"
        val width = if (isUpright) 1080 else 1920
        val height = if (isUpright) 1920 else 1080
        val cropWidth = if (isUpright) clip.height * 9 / 16 else clip.width
        val left = if (isUpright) (clip.mouth() - cropWidth / 2f).roundToInt().coerceIn(0, clip.width - cropWidth) else 0
        val folder = File("build/record/${job.joinToString("-")}")
        RecordGpu(folder).use { gpu ->
            val art = faceArt(ArtVariant(known, isLight, parts), gpu)
            val count = (art.lengthNs * FPS / 1_000_000_000L).toInt() + 1
            gpu.write("clip", look, name, isLight, width, height, left, cropWidth, clip.height, FPS, count, parts.map { it.id })
            while (!art.prepare(width, height)) check(!art.isBroken) { "$look не собрался" }
            art.restart()
            val track = Track()
            val output = RecordGpu.Output(width, height)
            for (i in 0 until count) {
                val from = clip.order(i)
                val scale = width / cropWidth.toFloat()
                val faces = track.of(clip.faces[from].map { p -> FloatArray(p.size) { (p[it] - if (it % 3 == 0) left else 0) * scale } })
                // образцу — ровно те же точки
                gpu.write("frame", i, from, faces.map { gpu.store(it.mesh, it.mesh.size) })
                val at = i * 1_000_000_000L / FPS
                art.draw(ArtFrame(RecordGpu.Camera, output, at), faces, at)
            }
        }
        println("записано: ${folder.absolutePath}")
    }

    /** Точки лиц по кадрам, в пикселях ролика. */
    private class Clip(file: File) {
        private val text = file.readText()
        val width = number("w")
        val height = number("h")
        val faces = faces(text.substring(text.indexOf("\"faces\"")))

        /** Последний кадр, до которого играем. */
        private val last = min(LAST, faces.size - 1)

        private fun number(name: String) = checkNotNull(Regex("\"$name\": *(\\d+)").find(text)).groupValues[1].toInt()

        /** Кадры → лица → числа. */
        private fun faces(text: String): List<List<FloatArray>> {
            val all = ArrayList<List<FloatArray>>()
            var frame = ArrayList<FloatArray>()
            val face = ArrayList<Float>()
            var depth = 0
            var i = text.indexOf('[')
            while (i < text.length) {
                when (val c = text[i]) {
                    '[' -> if (++depth == 2) frame = ArrayList()
                    ']' -> {
                        if (depth == 3) frame += face.toFloatArray().also { face.clear() }
                        if (depth == 2) all += frame
                        if (--depth == 0) return all
                    }
                    else -> if (c == '-' || c.isDigit()) {
                        val from = i
                        while (text[i + 1].let { it.isDigit() || it in ".eE+-" }) i++
                        face += text.substring(from, i + 1).toFloat()
                    }
                }
                i++
            }
            error("файл оборван")
        }

        /** Туда и обратно: ролик короче показа. */
        fun order(i: Int): Int {
            val s = i % (last * 2)
            return if (s <= last) s else last * 2 - s
        }

        /** Где в среднем рот первого лица. */
        fun mouth(): Float = (0..last).map { faces[it][0][FaceMesh.LIP_TOP * 3] }.average().toFloat()
    }

    /** Вместо [FaceTracker]: в ролике порядок лиц скачет, а сами они на пару кадров пропадают. */
    private class Track {
        private class Known(val id: Int, var mesh: FloatArray, var lost: Int = 0)

        private val known = ArrayList<Known>()

        fun of(faces: List<FloatArray>): List<ArtFace> {
            known.forEach { it.lost++ }
            for (mesh in faces) {
                val size = distance(mesh, FaceMesh.CHIN_TIP, mesh, FaceMesh.FOREHEAD)
                val same = known.filter { it.lost > 0 }.minByOrNull { distance(it.mesh, FaceMesh.NOSE, mesh, FaceMesh.NOSE) }
                    ?.takeIf { distance(it.mesh, FaceMesh.NOSE, mesh, FaceMesh.NOSE) < size }
                    ?: Known(known.size + 1, mesh).also { known += it }
                same.mesh = mesh
                same.lost = 0
            }
            return known.filter { it.lost <= HELD }.map { ArtFace(it.id, it.mesh) }
        }

        private fun distance(a: FloatArray, i: Int, b: FloatArray, j: Int) = hypot(a[i * 3] - b[j * 3], a[i * 3 + 1] - b[j * 3 + 1])
    }

    private companion object {
        const val FPS = 24
        const val LAST = 28

        /** Кадров держим пропавшее лицо — 0,3 с. */
        const val HELD = 7
    }
}
