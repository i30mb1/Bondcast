package n7.bondcast.faces

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Сверка с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, пустой кадр. Лицо — нарисованная Синтел. */
class VomitSceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_moves_like_the_approved_effect() =
        compare(scene(isStriped = false, isLight = false), VomitGolden.NATURAL_COUNTS, VomitGolden.NATURAL, floatArrayOf(0f))

    @Test
    fun light_rainbow_on_two_faces_moves_like_the_approved_effect() =
        compare(scene(isStriped = true, isLight = true), VomitGolden.RAINBOW_COUNTS, VomitGolden.RAINBOW, floatArrayOf(0f, 900f))

    @Test
    fun noise_is_the_same() {
        val tile = NoiseTile()
        while (!tile.fill(50)) Unit
        val levels = tile.levels()
        for (line in VomitGolden.NOISE.lines()) {
            val (at, value) = line.split(' ')
            assertEquals(value.toFloat(), levels[0][at.toInt()], 1e-6f, "точка $at")
        }
        assertEquals(9, levels.size)
        for (layer in 0..3) {
            val mean = (0 until 256 * 256).sumOf { levels[0][it * 4 + layer].toDouble() } / (256 * 256)
            assertEquals(mean, levels[8][layer].toDouble(), 1e-4)
        }
    }

    private fun compare(scene: VomitScene, counts: String, details: String, shifts: FloatArray) {
        val expected = details.split("frame ").drop(1).associate { frame ->
            val lines = frame.trim().lines()
            lines[0].toInt() to lines.drop(1).associate { line -> line.substringBefore(' ') to line.split(' ').drop(1).filter { it.isNotEmpty() }.map { it.toDouble() } }
        }
        var worst = 0.0
        counts.lines().forEachIndexed { i, line ->
            scene.advance(shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) }, i / 24.0, 1 / 24.0)
            assertEquals(line, with(scene) { "${liquid.segments.count} ${liquid.drops.count} ${film.dabs.count} ${mouth.mouth.count}" }, "кадр $i")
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

    /** То же, что пишет golden.mjs. */
    private fun VomitScene.numbers(name: String, t: Double): List<Double> = when (name) {
        "segs" -> digest(liquid.segments)
        "drops" -> digest(liquid.drops)
        "dabs" -> digest(film.dabs)
        "mask" -> digest(mouth.mouth)
        "tone" -> perFace(mouth.tone) { if (VomitTimeline.queasy(t) > .01) mouth.fillTone(it, t) }
        "skin" -> perFace(mouth.skin) { if (t > VomitTimeline.READY && VomitTimeline.drain(t) < 1) mouth.fillSkin(it) }
        "cheeks" -> uniforms.cheeks.map { it.toDouble() }
        "grav" -> uniforms.gravity.map { it.toDouble() }
        "fO" -> uniforms.origin.map { it.toDouble() }
        "fA" -> uniforms.axis.map { it.toDouble() }
        "fJ" -> uniforms.jaw.map { it.toDouble() }
        "fK" -> uniforms.lips.map { it.toDouble() }
        "S0" -> listOf(biggest)
        "light" -> listOf(lightShare)
        // поле рисуется раньше кадра
        "boxes" -> listOf(1.0 / sizes.cell, 1.0).flatMap { scale -> (0 until boxes.count).flatMap { i -> cut(i, scale) } }
        else -> error(name)
    }

    private fun VomitScene.cut(i: Int, scale: Double) = IntArray(4).also { boxes.cut(i, scale, it) }.map { it.toDouble() }

    private fun VomitScene.perFace(stream: VertexStream, fill: (VomitFace) -> Unit): List<Double> {
        val all = ArrayList<Float>()
        for (f in faces) if (f.isUsed) {
            stream.count = 0
            fill(f)
            all += stream.data.raw.take(stream.count * stream.stride)
        }
        return digest(all.toFloatArray(), stream.stride)
    }

    private fun digest(stream: VertexStream) = digest(stream.data.raw.copyOf(stream.count * stream.stride), stream.stride)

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
        assertTrue(scene.isTileStale.all { it }, "плёнка прошлого показа должна стереться")
        assertContentEquals(first, show(scene))
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: VomitScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.advance(listOf(points.face(7, i, 0f)), i / 24.0, 1 / 24.0)
            for (stream in listOf(scene.liquid.segments, scene.liquid.drops, scene.film.dabs, scene.mouth.mouth)) {
                all += stream.data.raw.take(stream.count * stream.stride)
            }
        }
        return all.toFloatArray()
    }

    @Test
    fun four_faces_fit() {
        for (isLight in listOf(false, true)) {
            val scene = scene(isLight = isLight)
            var most = 0
            for (i in 0 until FRAMES) {
                scene.advance(List(4) { points.face(it + 1, i, it * 420f) }, i / 24.0, 1 / 24.0)
                assertEquals(4, scene.uniforms.count)
                assertContentEquals(intArrayOf(0, 1, 2, 3), scene.uniforms.slots)
                for (stream in listOf(scene.liquid.segments, scene.liquid.drops, scene.film.dabs, scene.mouth.mouth)) assertTrue(!stream.isFull)
                scene.checkFinite()
                most = maxOf(most, scene.liquid.segments.count)
            }
            assertTrue(most > 500, "жидкости всего $most")
        }
    }

    @Test
    fun fifth_face_waits() {
        val scene = scene()
        for (i in 0 until 30) scene.advance(List(5) { points.face(it + 1, i, it * 380f) }, i / 24.0, 1 / 24.0)
        assertEquals(4, scene.uniforms.count)
        assertEquals(listOf(1, 2, 3, 4), scene.faces.map { it.id })
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.advance(emptyList(), i / 24.0, 1 / 24.0)
            assertEquals(0, scene.liquid.segments.count + scene.liquid.drops.count + scene.boxes.count + scene.uniforms.count)
        }
    }

    @Test
    fun upright_frame_works() {
        val scene = VomitScene(isStriped = false, isLight = false).apply { resize(1080, 1920) }
        assertEquals(listOf(540, 960, 135, 240, 144, 256), with(scene.sizes) { listOf(fieldWidth, fieldHeight, blurWidth, blurHeight, roomWidth, roomHeight) })
        val cut = IntArray(4)
        for (i in 0 until FRAMES) {
            scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
            scene.checkFinite()
            for (box in 0 until scene.boxes.count) {
                scene.boxes.cut(box, .5, cut)
                assertTrue(cut[0] >= 0 && cut[1] >= 0 && cut[0] + cut[2] <= 540 && cut[1] + cut[3] <= 960, "вырез за кадром: ${cut.toList()}")
            }
        }
    }

    @Test
    fun lost_face_closes_its_mouth_and_leaves() {
        val scene = scene()
        for (i in 0 until 24) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        assertTrue(scene.mouth.mouth.count > 0 && scene.uniforms.jaw[0] > .03f)
        for (i in 24 until 32) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        // рот закрылся, но то, что вылетело, ещё падает
        assertEquals(0f, scene.uniforms.jaw[0], "рот остался висеть")
        assertEquals(0, scene.mouth.mouth.count)
        assertEquals(0, scene.film.dabs.count)
        assertTrue(scene.liquid.segments.count > 0)
        for (i in 32 until 64) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        assertEquals(0, scene.uniforms.count)
        assertEquals(0, scene.liquid.segments.count + scene.liquid.drops.count)
    }

    @Test
    fun same_face_under_a_new_number_keeps_its_place() {
        val scene = scene()
        for (i in 0 until 24) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        for (i in 24 until 34) scene.advance(emptyList(), i / 24.0, 1 / 24.0)
        scene.isTileStale.fill(false)
        for (i in 34 until 44) scene.advance(listOf(points.face(2, i, 0f)), i / 24.0, 1 / 24.0)
        assertEquals(listOf(true, false, false, false), scene.faces.map { it.isUsed })
        assertEquals(1.0, scene.faces[0].shown)
        assertTrue(scene.isTileStale.none { it }, "плёнка на подбородке должна остаться")
    }

    @Test
    fun new_face_takes_the_place_of_a_long_lost_one() {
        val scene = scene()
        for (i in 0 until 24) scene.advance(List(4) { points.face(it + 1, i, it * 420f) }, i / 24.0, 1 / 24.0)
        val left = listOf(1, 2, 4)
        for (i in 24 until 36) scene.advance(left.map { points.face(it, i, (it - 1) * 420f) }, i / 24.0, 1 / 24.0)
        scene.isTileStale.fill(false)
        val faces = left.map { points.face(it, 36, (it - 1) * 420f) } + points.face(9, 36, 0f, down = 2500f)
        scene.advance(faces, 36 / 24.0, 1 / 24.0)
        assertEquals(listOf(1, 2, 9, 4), scene.faces.map { it.id })
        assertContentEquals(booleanArrayOf(false, false, true, false), scene.isTileStale)
        assertTrue(scene.faces[2].shown < 1, "посреди показа рот открывается плавно")
    }

    @Test
    fun pause_of_the_camera_does_not_throw_the_liquid_away() {
        val scene = scene()
        for (i in 0 until 24) scene.advance(listOf(points.face(1, i, 0f)), i / 24.0, 1 / 24.0)
        scene.advance(listOf(points.face(1, 28, 0f)), 1.96, 1.0)
        assertTrue(abs(scene.faces[0].speedX) < 500, "рывок ${scene.faces[0].speedX}")
        scene.checkFinite()
    }

    @Test
    fun shaders_start_with_the_version_and_have_only_ascii() {
        for (isLight in listOf(false, true)) assertTrue(VomitShaders.header(isLight).startsWith("#version 300 es\n"))
        val all = with(VomitShaders) {
            listOf(
                FULL_VERTEX, COPY, ROOM, LIGHT, FILM, DAB_VERTEX, DAB, MASK_VERTEX, MASK, SEGMENT_VERTEX, SEGMENT, SKIN_VERTEX, SKIN, SURFACE, BLUR,
                PICTURE_VERTEX, PICTURE, DROP_VERTEX, DROP,
            )
        }
        for (text in all) assertTrue(text.all { it.code < 128 }, text.filter { it.code >= 128 })
    }

    @Test
    fun triangles_point_to_the_mesh() {
        assertEquals(2562, FaceMesh.triangles.size)
        assertContentEquals(shortArrayOf(0, 11, 37, 0, 11, 267, 0, 37), FaceMesh.triangles.copyOf(8))
        assertTrue(FaceMesh.triangles.all { it in 0 until FaceMesh.POINTS })
    }

    private fun VomitScene.checkFinite() {
        for (stream in listOf(liquid.segments, liquid.drops, film.dabs, mouth.mouth)) {
            for (i in 0 until stream.count * stream.stride) assertTrue(stream.data.raw[i].isFinite())
        }
    }

    private fun scene(isStriped: Boolean = false, isLight: Boolean = false) = VomitScene(isStriped, isLight).apply { resize(1920, 1080) }

    private companion object {
        /** Пять секунд по 24 кадра. */
        const val FRAMES = 120
        const val TOLERANCE = 1e-5
    }
}

/** Точки Синтел из [VomitGolden]; как они записаны — в golden.mjs. */
internal class SintelFace {

    private val frames: List<IntArray>

    init {
        val values = numbers().iterator()
        val moving = VomitGolden.MOVING.split(' ').flatMap { p -> List(3) { p.toInt() * 3 + it } }
        val first = IntArray(SIZE)
        for (i in first.indices) first[i] = values.next() + if (i > 2) first[i - 3] else 0
        val all = arrayListOf(first)
        for (k in 1 until COUNT) {
            val last = all[k - 1]
            // остальные точки едут вместе с носом
            val next = IntArray(SIZE) { first[it] }
            for (i in moving) next[i] = values.next() + if (k > 1) 2 * last[i] - all[k - 2][i] else first[i]
            val fixed = moving.toHashSet()
            for (i in next.indices) if (i !in fixed) next[i] = first[i] - first[3 + i % 3] + next[3 + i % 3]
            all += next
        }
        frames = all
    }

    private fun numbers(): List<Int> {
        val out = ArrayList<Int>()
        var z = 0
        var shift = 0
        for (c in VomitGolden.POINTS) {
            val d = DIGITS.indexOf(c)
            if (d < 0) continue
            z = z or ((d and 31) shl shift)
            shift += 5
            if (d and 32 != 0) continue
            out += if (z and 1 != 0) -(z shr 1) else z shr 1
            z = 0
            shift = 0
        }
        return out
    }

    /** Кадр ролика туда и обратно, в 1920×1080. */
    fun face(id: Int, frame: Int, shift: Float, down: Float = 0f): ArtFace {
        val s = frame % (COUNT * 2 - 2)
        val from = frames[if (s < COUNT) s else COUNT * 2 - 2 - s]
        return ArtFace(id, FloatArray(SIZE) { (from[it] / 8.0 * 1.5 + (if (it % 3 == 0) shift else if (it % 3 == 1) down else 0f)).toFloat() })
    }

    private companion object {
        const val COUNT = 29
        const val SIZE = Face.MESH_POINTS * 3
        const val DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    }
}
