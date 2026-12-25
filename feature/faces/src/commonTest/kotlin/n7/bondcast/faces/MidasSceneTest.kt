package n7.bondcast.faces

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Сверка с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, пустой кадр. Лицо — нарисованная Синтел. */
class MidasSceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_turns_to_gold_like_the_prototype() = compare(scene(isLight = false), MidasGolden.ONE_COUNTS, MidasGolden.ONE, floatArrayOf(0f))

    @Test
    fun light_gold_on_two_faces_is_like_the_prototype() =
        compare(scene(isLight = true), MidasGolden.TWO_COUNTS, MidasGolden.TWO, floatArrayOf(0f, 900f))

    @Test
    fun gold_flows_like_in_the_prototype() {
        val flow = MidasFlow()
        val parts = with(flow) { sequence { prepare() }.count() }
        assertTrue(parts >= 6, "частей $parts")
        var worst = 0.0
        for (line in MidasGolden.FLOW.lines()) {
            val numbers = line.split(' ').map { it.toDouble() }
            for (k in 0..3) {
                val difference = abs(numbers[k + 1] - flow.data[numbers[0].toInt() * 4 + k])
                worst = maxOf(worst, difference)
                assertTrue(difference < 1e-4, "точка ${numbers[0]}, число $k: было ${numbers[k + 1]}, стало ${flow.data[numbers[0].toInt() * 4 + k]}")
            }
        }
        println("карта потока: $parts частей, расхождение с JS: $worst")
    }

    private fun compare(scene: MidasScene, counts: String, details: String, shifts: FloatArray) {
        val expected = details.split("frame ").drop(1).associate { frame ->
            val lines = frame.trim().lines()
            lines[0].toInt() to lines.drop(1).associate { line -> line.substringBefore(' ') to line.split(' ').drop(1).map { it.toDouble() } }
        }
        var worst = 0.0
        counts.split(' ').forEachIndexed { i, count ->
            scene.advance(shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) }, i / 24.0, 1 / 24.0)
            assertEquals(count.toInt(), scene.drips.threads.count, "кадр $i")
            for ((name, numbers) in expected[i].orEmpty()) {
                val actual = scene.numbers(name, i / 24.0)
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

    /** То же, что пишет golden-midas.mjs. */
    private fun MidasScene.numbers(name: String, t: Double): List<Double> = when (name) {
        "surface" -> digest(faces.filter { it.isUsed }.flatMap { fillSurface(it); surface.numbers() }, surface.stride)
        "threads" -> digest(drips.threads.numbers(), drips.threads.stride)
        "pour" -> MidasFlow().let { listOf(it.pourX, it.pourY, faces.last { f -> f.isUsed }.stream) }
        "lids" -> listOf(MidasTimeline.leftLid(t), MidasTimeline.rightLid(t))
        "drift" -> listOf(MidasTimeline.drift(t))
        "fO" -> uniforms.origin.map { it.toDouble() }
        "cheeks" -> uniforms.cheeks.map { it.toDouble() }
        "brow" -> uniforms.brows.map { it.toDouble() }
        "eyes" -> uniforms.eyes.map { it.toDouble() }
        "gaze" -> uniforms.gaze.map { it.toDouble() }
        "box" -> uniforms.box.map { it.toDouble() }
        "shutter" -> listOf(uniforms.smearX, uniforms.smearY)
        "cut" -> uniforms.cut.map { it.toDouble() }
        else -> error(name)
    }

    private fun VertexStream.numbers() = data.raw.take(count * stride)

    private fun digest(data: List<Float>, stride: Int): List<Double> {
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
        assertTrue(scene.faces.none { it.isUsed || it.isCaught || it.isCaptured || it.isNoseGone || it.drops.count > 0 })
        assertContentEquals(first, show(scene))
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: MidasScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.advance(listOf(points.face(7, i, 0f)), i / 24.0, 1 / 24.0)
            scene.fillSurface(scene.faces[0])
            all += scene.surface.numbers() + scene.drips.threads.numbers()
        }
        return all.toFloatArray()
    }

    @Test
    fun four_faces_fit_and_the_fifth_waits() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.advance(List(5) { points.face(it + 1, i, it * 380f) }, i / 24.0, 1 / 24.0)
            assertEquals(4, scene.uniforms.count)
            assertEquals(listOf(1, 2, 3, 4), scene.faces.map { it.id })
            assertTrue(!scene.drips.threads.isFull)
            scene.checkFinite()
        }
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.advance(emptyList(), i / 24.0, 1 / 24.0)
            assertEquals(0, scene.uniforms.count + scene.drips.threads.count)
        }
    }

    @Test
    fun cut_stays_inside_an_upright_frame() {
        val scene = MidasScene(isLight = false).apply { resize(1080, 1920) }
        for (i in 0 until FRAMES) {
            scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
            val cut = scene.uniforms.cut
            assertTrue(cut.all { it >= 0 } && cut[0] + cut[2] <= 1080 && cut[1] + cut[3] <= 1920, "вырез за кадром: ${cut.toList()}")
        }
    }

    /** Эталонное лицо во весь кадр, и на нём не видно, что струю над головой обрезало. */
    @Test
    fun stream_reaches_the_top_edge_over_a_small_face() {
        val scene = MidasScene(isLight = false).apply { resize(1080, 1920) }
        for (i in 0 until FRAMES) {
            val t = i / 24.0
            scene.advance(listOf(points.face(1, i, 0f, down = 700f)), t, 1 / 24.0)
            val cut = scene.uniforms.cut
            if (t < MidasTimeline.CALM) assertEquals(1920, cut[1] + cut[3], "$t с: струя обрезана сверху")
        }
        assertTrue(scene.uniforms.cut.let { it[1] + it[3] } < 1920, "лицо у самого края, проверять нечего")
    }

    @Test
    fun face_outside_the_frame_leaves_an_empty_cut() {
        val scene = scene()
        scene.advance(listOf(points.face(1, 0, 9000f, down = 9000f)), 0.0, 1 / 24.0)
        assertTrue(scene.uniforms.cut.all { it >= 0 }, "${scene.uniforms.cut.toList()}")
    }

    @Test
    fun lost_face_drops_its_gold_and_leaves() {
        val scene = scene()
        for (i in 0 until 48) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        assertTrue(scene.drips.threads.count > 0 && scene.faces[0].isCaught)
        for (i in 48 until 56) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        assertEquals(0.0, scene.faces[0].shown)
        assertEquals(0, scene.drips.threads.count, "потёки остались висеть")
        for (i in 56 until 88) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        assertEquals(0, scene.uniforms.count)
        assertTrue(!scene.faces[0].isCaught, "новому лицу чужое выражение не нужно")
    }

    @Test
    fun same_face_under_a_new_number_keeps_its_mask() {
        val scene = scene()
        for (i in 0 until 40) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        scene.faces[0].isCaptured = true
        for (i in 40 until 50) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        for (i in 50 until 60) scene.advance(listOf(points.face(2, i, 0f)), i / 24.0, 1 / 24.0)
        assertEquals(listOf(true, false, false, false), scene.faces.map { it.isUsed })
        assertEquals(1.0, scene.faces[0].shown)
        assertTrue(scene.faces[0].isCaught && scene.faces[0].isCaptured, "маска должна остаться прежней")
    }

    @Test
    fun mask_does_not_move_with_the_living_face() {
        val scene = scene()
        for (i in 0 until 36) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        // рот открыт: нижняя губа ушла на десятую долю лица
        val speaking = points.face(1, 36, 0f)
        val gap = scene.lipGap()
        for (i in FaceMesh.LOWER) speaking.mesh[i * 3 + 1] += 60f
        scene.advance(listOf(speaking), 48 / 24.0, 1 / 24.0)
        assertTrue(abs(scene.lipGap() - gap) < .01, "губы разошлись с $gap до ${scene.lipGap()}")
    }

    private fun MidasScene.lipGap() = with(faces[0]) { (points[FaceMesh.LIP_BOTTOM * 3 + 1] - points[FaceMesh.LIP_TOP * 3 + 1]) / size }

    @Test
    fun new_frame_size_forgets_drops_of_the_old_one() {
        val scene = scene()
        for (i in 0 until 96) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        assertTrue(scene.faces[0].drops.count > 0)
        scene.resize(1080, 1920)
        assertTrue(scene.faces.none { it.isUsed || it.drops.count > 0 })
        scene.advance(listOf(points.face(1, 96, 0f)), 96 / 24.0, 1 / 24.0)
        scene.checkFinite()
    }

    @Test
    fun pause_of_the_camera_is_not_a_jerk() {
        val scene = scene()
        for (i in 0 until 24) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        scene.advance(listOf(points.face(1, 28, 0f)), 1.96, 1.0)
        scene.advance(listOf(points.face(1, 28, 0f)), 1.96, 0.0)
        scene.checkFinite()
    }

    @Test
    fun mesh_is_whole() {
        assertTrue(MidasMesh.triangles.all { it in 0 until MidasMesh.POINTS })
        for (i in 0 until MidasMesh.SKIRT_FROM * 2) assertTrue(MidasMesh.places[i] in 0.0..1.0, "точка ${i / 2} вне плитки")
        assertEquals(36, MidasMesh.hold.count { it == 0.0 }, "на краю лица держится столько точек, сколько в овале")
    }

    private fun MidasScene.checkFinite() {
        val u = uniforms
        for (numbers in listOf(u.origin, u.cheeks, u.brows, u.eyes, u.gaze, u.box)) assertTrue(numbers.all { it.isFinite() })
        assertTrue(u.smearX.isFinite() && u.smearY.isFinite())
        assertTrue(drips.threads.numbers().all { it.isFinite() })
        for (f in faces) if (f.isUsed) {
            fillSurface(f)
            assertTrue(surface.numbers().all { it.isFinite() })
        }
    }

    private fun scene(isLight: Boolean = false) = MidasScene(isLight).apply { resize(1920, 1080) }

    private companion object {
        /** Пять секунд по 24 кадра. */
        const val FRAMES = 120
        const val TOLERANCE = 1e-5
    }
}
