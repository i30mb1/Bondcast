package n7.bondcast.faces

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Сверка жвачки с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, смена размера. Лицо — нарисованная Синтел. */
class GumSceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_moves_like_the_prototype() = compare(scene(), GumGolden.ONE, floatArrayOf(0f))

    @Test
    fun two_faces_of_the_light_look_move_like_the_prototype() = compare(scene(isLight = true), GumGolden.TWO_LIGHT, floatArrayOf(0f, 900f))

    private fun compare(scene: GumScene, golden: String, shifts: FloatArray) {
        val expected = golden.split("frame ").drop(1).associate { frame ->
            val lines = frame.trim().lines()
            lines[0].toInt() to lines.drop(1).associate { line -> line.substringBefore(' ') to line.split(' ').drop(1).filter { it.isNotEmpty() }.map { it.toDouble() } }
        }
        var worst = 0.0
        for (i in 0 until FRAMES) {
            val t = i / 24.0
            scene.advance(shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) }, t, 1 / 24.0)
            for ((name, numbers) in expected[i].orEmpty()) {
                val actual = scene.numbers(name, t)
                assertEquals(numbers.size, actual.size, "кадр $i, $name")
                for (k in numbers.indices) {
                    val difference = abs(numbers[k] - actual[k]) / (1 + abs(numbers[k]))
                    worst = maxOf(worst, difference)
                    assertTrue(difference < TOLERANCE, "кадр $i, $name, число $k: было ${numbers[k]}, стало ${actual[k]}")
                }
            }
        }
        println("наибольшее расхождение с JS: $worst")
    }

    /** То же, что пишет golden-gum.mjs. */
    private fun GumScene.numbers(name: String, t: Double): List<Double> {
        val f = faces.last { it.isUsed }
        val b = f.ball
        return when (name) {
            "skin" -> onFaces(skin.stream, t) { skin.fill(it) }
            "web" -> onFaces(web.stream, t) { web.fill(it) }
            "ropes" -> onFaces(ropes.stream, t) { ropes.fill(it, t, show) }
            "shreds" -> digest(shreds.stream.taken(), shreds.stream.stride)
            "cheeks" -> uniforms.cheeks.numbers()
            "fO" -> uniforms.origin.numbers()
            "fA" -> uniforms.axis.numbers()
            "fJ" -> uniforms.jaw.numbers()
            "fK" -> uniforms.bend.numbers()
            "ball" -> uniforms.ball.numbers()
            "oval" -> uniforms.oval.numbers()
            "M" -> listOf(b.x, b.y, 0.0)
            "axisX" -> b.axisX.toList()
            "axisY" -> b.axisY.toList()
            "axisZ" -> b.axisZ.toList()
            "shape" -> listOf(b.radius, b.ring, b.sag, b.neck)
            "lag" -> listOf(b.lagX, b.lagY, 0.0, 0.0)
            "jelly" -> listOf(f.jelly[0], f.jelly[1], f.jelly[0] * .7, f.jelly[1] * .5)
            "mouth" -> listOf(f.lipDown(13), f.lipDown(14), -f.lipAcross(78), f.lipAcross(308))
            "light" -> listOf(lightShare)
            "box" -> uniforms.cut.map { it.toDouble() }
            else -> error(name)
        }
    }

    private fun FloatArray.numbers() = map { it.toDouble() }

    private fun GumScene.onFaces(stream: VertexStream, t: Double, fill: (GumFace) -> Unit): List<Double> {
        if (!GumTimeline.isPlastered(t)) return listOf(0.0)
        return digest(faces.filter { it.isSeen }.flatMap { fill(it); stream.taken().toList() }.toFloatArray(), stream.stride)
    }

    private fun VertexStream.taken() = data.raw.copyOf(count * stride)

    private fun digest(data: FloatArray, stride: Int): List<Double> {
        val n = data.size / stride
        if (n == 0) return listOf(0.0)
        val mean = DoubleArray(stride)
        for (i in data.indices) mean[i % stride] += data[i].toDouble() / n
        val row = (n * .37).toInt()
        return listOf(n.toDouble()) + mean.toList() + data.slice(row * stride until (row + 1) * stride).map { it.toDouble() }
    }

    // ---------- чего в эталоне нет

    @Test
    fun repeated_show_starts_clean() {
        val scene = scene()
        val first = show(scene)
        scene.restart()
        assertEquals(GumScene.NONE, scene.show)
        assertContentEquals(first, show(scene))
    }

    @Test
    fun face_in_another_place_gets_another_gum() {
        val scene = scene()
        scene.advance(listOf(points.face(1, 0, 0f)), 0.0, 1 / 24.0)
        val first = scene.show
        scene.restart()
        scene.advance(listOf(points.face(1, 0, 3f)), 0.0, 1 / 24.0)
        assertNotEquals(first, scene.show)
        assertTrue(first in 0 until 65536)
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: GumScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.step(i, listOf(points.face(7, i, 0f)))
            for (text in listOf(scene.uniforms.origin, scene.uniforms.jaw, scene.uniforms.bend, scene.uniforms.ball, scene.shreds.stream.taken())) all += text.toList()
        }
        return all.toFloatArray()
    }

    @Test
    fun four_faces_fit() {
        for (isLight in listOf(false, true)) {
            val scene = scene(isLight)
            var most = 0
            for (i in 0 until FRAMES) {
                scene.step(i, List(4) { points.face(it + 1, i, it * 420f) })
                assertEquals(4, scene.uniforms.count)
                assertContentEquals(intArrayOf(0, 1, 2, 3), scene.uniforms.slots)
                scene.checkFinite(i / 24.0)
                most = maxOf(most, scene.shreds.stream.count)
            }
            assertTrue(most > 60, "клочьев всего $most")
        }
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, emptyList())
            assertEquals(0, scene.uniforms.count + scene.shreds.stream.count)
            assertEquals(0, scene.uniforms.cut[2] * scene.uniforms.cut[3])
        }
        assertEquals(GumScene.NONE, scene.show)
    }

    @Test
    fun lost_face_lets_the_gum_go() {
        val scene = scene()
        for (i in 0 until 48) scene.step(i, listOf(points.face(1, i, 0f)))
        assertTrue(scene.uniforms.ball[3] == 1f && scene.uniforms.bend[0] > .5f)
        for (i in 48 until 52) scene.step(i, emptyList())
        assertTrue(scene.uniforms.ball[3] in .3f.. .6f, "пузырь сходит плавно, а сейчас ${scene.uniforms.ball[3]}")
        for (i in 52 until FRAMES) {
            scene.step(i, emptyList())
            scene.checkFinite(i / 24.0)
            if (i > 56) assertEquals(0, scene.uniforms.count)
            assertEquals(0, scene.shreds.stream.count, "клочья из ниоткуда, кадр $i")
        }
    }

    @Test
    fun returned_face_gets_its_bubble_back_without_a_jerk() {
        val scene = scene()
        for (i in 0 until 40) scene.step(i, listOf(points.face(1, i, 0f)))
        for (i in 40 until 50) scene.step(i, emptyList())
        assertEquals(0, scene.uniforms.count)
        // под новым номером и в стороне
        scene.step(50, listOf(points.face(2, 50, 60f)))
        assertEquals(listOf(true, false, false, false), scene.faces.map { it.isUsed })
        assertTrue(scene.faces[0].shown < 1)
        assertTrue(abs(scene.faces[0].lag[0]) < .15)
        for (i in 51 until 64) scene.step(i, listOf(points.face(2, i, 60f)))
        assertEquals(1.0, scene.faces[0].shown)
        assertTrue(scene.shreds.stream.count > 0)
    }

    @Test
    fun face_that_left_for_a_moment_still_bursts() {
        val scene = scene()
        for (i in 0 until 58) scene.step(i, listOf(points.face(1, i, 0f)))
        for (i in 58 until 62) scene.step(i, emptyList())
        assertTrue(scene.shreds.stream.count > 0)
    }

    @Test
    fun new_size_of_the_frame_keeps_the_show() {
        val scene = scene()
        for (i in 0 until 70) scene.step(i, listOf(points.face(1, i, 0f)))
        val show = scene.show
        scene.resize(1080, 1920)
        for (i in 70 until FRAMES) {
            scene.step(i, listOf(points.face(1, i, 0f)))
            scene.checkFinite(i / 24.0)
            val cut = scene.uniforms.cut
            assertTrue(cut[0] >= 0 && cut[1] >= 0 && cut[0] + cut[2] <= 1080 && cut[1] + cut[3] <= 1920, "вырез за кадром: ${cut.toList()}")
        }
        assertEquals(show, scene.show)
        assertEquals(1.0, scene.faces[0].shown)
    }

    @Test
    fun pause_of_the_camera_does_not_tear_the_bubble_off() {
        val scene = scene()
        for (i in 0 until 30) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 40, 200f)), 2.3, 1.0)
        assertTrue(abs(scene.faces[0].lag[0]) <= .16 && abs(scene.faces[0].jelly[0]) <= .09)
        scene.checkFinite(2.3)
    }

    @Test
    fun meshes_point_inside_themselves() {
        assertEquals(6, GumMesh.grid(1, 1).size)
        assertContentEquals(shortArrayOf(0, 1, 2, 1, 3, 2), GumMesh.grid(1, 1))
        assertContentEquals(shortArrayOf(0, 1, 2, 1, 3, 2, 4, 5, 6, 5, 7, 6), GumMesh.ribbons(2, 1))
        val ropes = GumRopes()
        assertEquals(ropes.stream.capacity - 1, GumMesh.ribbons(GumRopes.COUNT, GumRopes.STEPS).max().toInt())
        assertEquals(41 * 15 - 1, GumMesh.grid(GumWeb.COLUMNS, GumWeb.ROWS).max().toInt())
    }

    private fun GumScene.step(i: Int, seen: List<ArtFace>) = advance(seen, i / 24.0, 1 / 24.0)

    private fun GumScene.checkFinite(t: Double) {
        val streams = arrayListOf(shreds.stream.taken(), uniforms.origin, uniforms.jaw, uniforms.bend, uniforms.ball, uniforms.oval)
        if (GumTimeline.isPlastered(t)) for (f in faces) if (f.isSeen) {
            web.fill(f)
            skin.fill(f)
            ropes.fill(f, t, show)
            streams += listOf(web.stream.taken(), skin.stream.taken(), ropes.stream.taken())
        }
        for (stream in streams) assertTrue(stream.all { it.isFinite() })
    }

    private fun scene(isLight: Boolean = false) = GumScene(isLight).apply { resize(1920, 1080) }

    private companion object {
        /** Пять секунд по 24 кадра. */
        const val FRAMES = 120
        const val TOLERANCE = 1e-5
    }
}
