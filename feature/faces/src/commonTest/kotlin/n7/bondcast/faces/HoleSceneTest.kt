package n7.bondcast.faces

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Сверка чёрной дыры с эталоном на JS и то, чего в эталоне нет: потеря лица, смена главного, повторы. */
class HoleSceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun hole_flies_like_in_the_prototype() = compare(scene(1920, 1080, isLight = false), HoleGolden.WIDE_COUNTS, HoleGolden.WIDE, floatArrayOf(0f))

    @Test
    fun two_faces_in_an_upright_light_frame_like_in_the_prototype() =
        compare(scene(1080, 1920, isLight = true), HoleGolden.UPRIGHT_COUNTS, HoleGolden.UPRIGHT, floatArrayOf(-500f, 300f))

    @Test
    fun light_bends_like_in_the_prototype() {
        val rays = HoleRays()
        while (!rays.fill(100)) Unit
        for (line in HoleGolden.RAYS.lines()) {
            val (at, value) = line.split(' ')
            assertEquals(value.toFloat(), rays.data[at.toInt() * 4], 1e-5f, "точка $at")
        }
    }

    private fun compare(scene: HoleScene, counts: String, details: String, shifts: FloatArray) {
        val expected = details.split("frame ").drop(1).associate { frame ->
            val lines = frame.trim().lines()
            lines[0].toInt() to lines.drop(1).associate { line -> line.substringBefore(' ') to line.split(' ').drop(1).map { it.toDouble() } }
        }
        var worst = 0.0
        counts.lines().forEachIndexed { i, line ->
            scene.advance(shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) }, i / 24.0, 1 / 24.0)
            assertEquals(1.0, scene.amount)
            assertEquals(line, "${scene.mouth.count} ${scene.sparks.stream.count}", "кадр $i")
            for ((name, numbers) in expected[i].orEmpty()) {
                val actual = scene.numbers(name)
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

    /** То же, что пишет golden-hole.mjs. */
    private fun HoleScene.numbers(name: String): List<Double> = when (name) {
        "head" -> heads()
        "mouth" -> digest(mouth.data.raw.copyOf(mouth.count * mouth.stride), mouth.stride)
        "sparks" -> with(sparks.stream) { digest(data.raw.copyOf(count * stride), stride) }
        "mO" -> uniforms.mouth.doubles()
        "mA" -> uniforms.axis.doubles()
        "mJ" -> uniforms.jaw.doubles()
        "mK" -> uniforms.wide.doubles()
        "bl" -> uniforms.cheeks.doubles()
        "puff" -> uniforms.puff.doubles()
        "eye" -> uniforms.eyes.doubles()
        "hC" -> uniforms.hole.doubles()
        "hS" -> uniforms.pull.doubles()
        "tA" -> uniforms.tube.doubles()
        "tB" -> uniforms.along.doubles()
        "wave" -> uniforms.wave.doubles()
        "lip" -> uniforms.lips.doubles()
        "ball" -> uniforms.ball.doubles()
        "O2" -> uniforms.head.doubles()
        "look" -> uniforms.look.doubles()
        "lamp" -> uniforms.lamp.doubles()
        "dark" -> listOf(shade)
        "pose" -> uniforms.pose.doubles()
        "fire" -> listOf(fire)
        else -> error(name)
    }

    private fun FloatArray.doubles() = map { it.toDouble() }

    private fun HoleScene.heads(): List<Double> {
        val head = HeadShape()
        val all = ArrayList<Float>()
        for (f in faces) if (f.isUsed) {
            head.fill(f, f.jaw.moved, f.normals)
            all += head.vertices.data.raw.toList()
        }
        return digest(all.toFloatArray(), head.vertices.stride)
    }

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
    fun second_show_is_the_same_as_the_first() {
        val scene = scene()
        val first = show(scene)
        scene.restart()
        assertContentEquals(first, show(scene))
    }

    private fun show(scene: HoleScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.advance(listOf(points.face(7, i, 0f)), i / 24.0, 1 / 24.0)
            all += scene.uniforms.hole.toList() + scene.uniforms.pull.toList()
            for (stream in listOf(scene.mouth, scene.sparks.stream)) all += stream.data.raw.take(stream.count * stream.stride)
        }
        return all.toFloatArray()
    }

    @Test
    fun lost_face_takes_the_hole_away_and_brings_it_back() {
        val scene = scene()
        for (i in 0 until 30) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        scene.advance(emptyList(), 30 / 24.0, 1 / 24.0)
        assertTrue(scene.amount in .5..<1.0, "гаснет плавно: ${scene.amount}")
        for (i in 31 until 40) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        assertEquals(0.0, scene.amount)
        assertEquals(0, scene.sparks.stream.count, "искры остались без дыры")
        // вернулось под другим номером
        for (i in 40 until 50) {
            scene.advance(listOf(points.face(2, i, 0f)), i / 24.0, 1 / 24.0)
            if (i == 40) assertTrue(scene.amount in .01..<1.0, "проявляется плавно: ${scene.amount}")
        }
        assertEquals(1.0, scene.amount)
    }

    @Test
    fun hole_leaves_with_a_face_that_never_returns() {
        val scene = scene()
        for (i in 0 until 30) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        for (i in 30 until FRAMES) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        assertNull(scene.main)
        assertEquals(0.0, scene.amount)
        assertEquals(0, scene.mouth.count)
    }

    @Test
    fun another_face_takes_over_smoothly() {
        val scene = scene()
        for (i in 0 until 30) scene.advance(listOf(points.face(1, i, 0f), points.face(2, i, 900f)), i / 24.0, 1 / 24.0)
        assertEquals(1, scene.main?.id)
        var before = scene.amount
        for (i in 30 until 60) {
            scene.advance(listOf(points.face(2, i, 900f)), i / 24.0, 1 / 24.0)
            assertTrue(abs(scene.amount - before) < .35, "скачок с $before до ${scene.amount}")
            before = scene.amount
        }
        assertEquals(2, scene.main?.id)
        assertEquals(1.0, scene.amount)
        // прежнее лицо вернулось — дыра уже у другого
        for (i in 60 until 70) scene.advance(listOf(points.face(1, i, 0f), points.face(2, i, 900f)), i / 24.0, 1 / 24.0)
        assertEquals(2, scene.main?.id)
    }

    @Test
    fun embers_are_not_thrown_all_at_once_when_the_face_comes_after_the_burp() {
        val scene = scene()
        for (i in 0 until 108) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        scene.advance(listOf(points.face(1, 108, 0f)), 108 / 24.0, 1 / 24.0)
        assertNotNull(scene.main)
        assertEquals(0, scene.sparks.stream.count)
    }

    @Test
    fun four_faces_and_a_pause_of_the_camera_give_no_broken_numbers() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            val isAfterPause = i > 40
            scene.advance(List(4) { points.face(it + 1, i, it * 420f) }, (if (isAfterPause) i + 24 else i) / 24.0, if (i == 41) 1.04 else 1 / 24.0)
            for (name in NAMES) assertTrue(scene.numbers(name).all { it.isFinite() }, "кадр $i, $name")
        }
    }

    @Test
    fun triangles_of_the_head_point_to_its_vertices() {
        for (shape in listOf(HeadShape(), HeadShape(hasBody = false))) {
            val count = shape.vertices.capacity
            assertEquals(0, shape.triangles.size % 3)
            assertTrue(shape.triangles.all { it in 0 until count })
            assertEquals(count, shape.triangles.toSet().size, "есть точки, которых не касается ни один треугольник")
        }
    }

    private fun scene(width: Int = 1920, height: Int = 1080, isLight: Boolean = false) = HoleScene(isLight).apply { resize(width, height) }

    private companion object {
        /** Пять секунд по 24 кадра. */
        const val FRAMES = 120
        const val TOLERANCE = 1e-5
        val NAMES = listOf(
            "head", "mouth", "sparks", "mO", "mA", "mJ", "mK", "bl", "puff", "eye", "hC", "hS", "tA", "tB", "wave", "lip", "ball", "O2", "look", "lamp",
        )
    }
}
