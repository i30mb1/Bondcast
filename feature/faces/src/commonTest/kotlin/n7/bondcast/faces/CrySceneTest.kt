package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Сверка рыданий с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, смена размера. Лицо — нарисованная Синтел. */
class CrySceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_cries_like_the_prototype() = compare(CryGolden.ONE, floatArrayOf(0f))

    @Test
    fun two_faces_cry_like_the_prototype() = compare(CryGolden.TWO, floatArrayOf(0f, 900f))

    private fun compare(text: String, shifts: FloatArray) {
        val scene = scene()
        val head = HeadShape(top = 1.2, side = .30, hasBody = false)
        val golden = Golden(text)
        for (i in 0 until FRAMES) {
            scene.step(i, shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) })
            golden.compare(i) { scene.numbers(it, i / 24.0, head) }
        }
        golden.finish()
    }

    /** То же, что пишет golden-cry.mjs: у чисел лица в конце имени — его место. */
    private fun CryScene.numbers(name: String, t: Double, head: HeadShape): List<Double> {
        when (name) {
            "blobs" -> return Golden.digest(water.blobs)
            "drops" -> return Golden.digest(water.drops)
            "cheeks" -> return light.cheeks.numbers()
        }
        val f = faces[name.last().digitToInt()]
        val u = f.uniforms
        return when (name.dropLast(1)) {
            "head" -> Golden.digest(head.apply { fill(f, f.moved, f.normals) }.vertices)
            "fO" -> u.origin.numbers()
            "fA" -> u.axis.numbers()
            "fL" -> u.lips.numbers()
            "mT" -> u.mouth.numbers()
            "mU" -> u.chin.numbers()
            "hd" -> u.head.numbers()
            "ro" -> u.roll.numbers()
            "bR" -> u.browRight.numbers()
            "bL" -> u.browLeft.numbers()
            "bA" -> u.brows.numbers()
            "nS" -> u.nose.numbers()
            "gz" -> u.look.numbers()
            "cry" -> u.cry.numbers()
            "fade" -> listOf(f.shown)
            "eC" -> u.place.numbers()
            "eS" -> u.real.numbers()
            "eD" -> u.drawn.numbers()
            "eB" -> u.extra.numbers()
            "other" -> FloatArray(12).also { fillOthers(f, it) }.numbers()
            "gate" -> listOf(if (water.blobs.count > 0) 1.0 else 0.0, CryTimeline.wet(t), if (f === near) 0.0 else 1.0)
            else -> error(name)
        }
    }

    // ---------- чего в эталоне нет

    @Test
    fun repeated_show_starts_clean() {
        val scene = scene()
        val first = show(scene)
        scene.restart()
        assertEquals(CryScene.NONE, scene.show)
        assertContentEquals(first, show(scene))
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: CryScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.step(i, listOf(points.face(7, i, 0f)))
            // на самом первом кадре рисовать нечего, и числа ещё от прошлого показа
            assertEquals(i > 0, scene.isPlaying)
            if (scene.isPlaying) all += scene.everything()
        }
        return all.toFloatArray()
    }

    private fun CryScene.everything(): List<Float> = light.share.toList() + water.blobs.numbers() + water.drops.numbers() +
        order.take(count).flatMap { f -> with(f.uniforms) { listOf(mouth, chin, head, roll, brows, nose, look, cry, drawn, extra).flatMap { it.toList() } } }

    private fun VertexStream.numbers(): List<Float> = data.raw.take(count * stride)

    @Test
    fun face_in_another_place_cries_another_way() {
        val scene = scene()
        scene.step(0, listOf(points.face(1, 0, 0f)))
        val first = scene.show
        scene.restart()
        scene.step(0, listOf(points.face(1, 0, 3f)))
        assertNotEquals(first, scene.show)
    }

    @Test
    fun last_frame_is_the_camera() {
        val scene = scene()
        scene.advance(listOf(points.face(1, 0, 0f)), 0.0, 1 / 24.0)
        assertTrue(!scene.isPlaying)
        for (i in 1 until (CryTimeline.LENGTH_S * 24).toInt()) {
            scene.step(i, listOf(points.face(1, i, 0f)))
            assertTrue(scene.isPlaying)
        }
        scene.advance(listOf(points.face(1, 0, 0f)), CryTimeline.LENGTH_S - .005, .01)
        // кадр камеры уже без лица, а воды и капель на нём нет
        assertEquals(0.0, CryTimeline.shown(CryTimeline.LENGTH_S - .005))
        assertEquals(0, scene.water.blobs.count + scene.water.drops.count)
        scene.advance(listOf(points.face(1, 0, 0f)), CryTimeline.LENGTH_S, .005)
        assertTrue(!scene.isPlaying)
    }

    @Test
    fun four_faces_have_water_of_their_own() {
        val scene = scene()
        var most = 0
        var drops = 0
        for (i in 0 until FRAMES) {
            scene.step(i, List(4) { points.face(it + 1, i, it * 420f) })
            assertEquals(4, scene.count)
            val sizes = List(4) { scene.order[it].size }
            assertEquals(sizes.sorted(), sizes)
            assertEquals(4, scene.faces.map { it.seed }.toSet().size)
            assertTrue(scene.everything().all { it.isFinite() })
            most = maxOf(most, scene.water.blobs.count)
            drops = maxOf(drops, scene.water.drops.count)
        }
        println("четыре лица: отрезков $most из ${scene.water.blobs.capacity}, капель $drops из ${scene.water.drops.capacity}")
        assertTrue(most < scene.water.blobs.capacity && drops < scene.water.drops.capacity)
    }

    @Test
    fun lost_face_fades_with_its_water_and_returns_without_a_jerk() {
        val scene = scene()
        for (i in 0 until 40) scene.step(i, listOf(points.face(1, i, 0f)))
        assertTrue(scene.water.blobs.count > 100)
        scene.step(40, emptyList())
        assertTrue(scene.faces[0].shown in .5.. .95)
        assertEquals(0f, scene.light.share[0])
        for (i in 41 until 49) scene.step(i, emptyList())
        assertEquals(0, scene.count + scene.water.blobs.count + scene.water.drops.count + scene.faces[0].tears.dropCount)
        // под новым номером и в стороне
        scene.step(49, listOf(points.face(2, 49, 200f)))
        assertEquals(1, scene.count)
        assertTrue(scene.faces[0].shown < 1)
        for (e in scene.faces[0].eyes) assertEquals(0.0, e.speedX)
        for (i in 50 until 56) scene.step(i, listOf(points.face(2, i, 200f)))
        assertEquals(1.0, scene.faces[0].shown)
        assertTrue(scene.water.blobs.count > 0)
    }

    @Test
    fun new_size_of_the_frame_keeps_the_show() {
        val scene = scene()
        for (i in 0 until 50) scene.step(i, listOf(points.face(1, i, 0f)))
        val show = scene.show
        scene.resize(1080, 1920)
        for (i in 50 until FRAMES) {
            scene.step(i, listOf(points.face(1, i, 0f)))
            for (surface in listOf(CheckedGpu.Output(1080, 1920), CheckedGpu.Output(360, 640))) {
                scene.boundFace(scene.faces[0], surface)
                val cut = scene.cut
                assertTrue(cut[0] >= 0 && cut[1] >= 0 && cut[0] + cut[2] <= surface.width && cut[1] + cut[3] <= surface.height, "вырез за кадром: ${cut.toList()}")
            }
            assertTrue(scene.everything().all { it.isFinite() })
        }
        assertEquals(show, scene.show)
        assertEquals(1.0, scene.faces[0].shown)
    }

    @Test
    fun pause_of_the_camera_does_not_throw_the_water_away() {
        val scene = scene()
        for (i in 0 until 26) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 40, 200f)), 2.1, 1.0)
        assertTrue(scene.everything().all { it.isFinite() })
        val tears = scene.faces[0].tears
        assertEquals(2.1, tears.time)
        for (i in 0 until 2 * CryTears.STRANDS * CryTears.NODES) if (tears.nodes[i * CryTears.NODE + CryTears.STATE] == 1.0) {
            assertTrue(tears.nodes[i * CryTears.NODE] in -4000.0..4000.0)
        }
    }

    /** Камера молчала или лица не было: пропущенные капли на стекло не шлёпаются все разом. */
    @Test
    fun missed_drops_do_not_fall_on_the_glass_together() {
        val paused = scene()
        for (i in 0 until 24) paused.step(i, listOf(points.face(1, i, 0f)))
        paused.advance(listOf(points.face(1, 72, 0f)), 3.0, 2.0)
        assertEquals(0, paused.glassDrops())
        val late = scene()
        for (i in 0 until 80) late.step(i, emptyList())
        for (i in 80 until 84) late.step(i, listOf(points.face(1, i, 0f)))
        assertEquals(0, late.glassDrops())
    }

    private fun CryScene.glassDrops() = (0 until water.drops.count).count { water.drops.data[it * water.drops.stride + 6] == ON_GLASS }

    /** Пузырь лопнул, пока камера молчала: брызги всё равно летят. */
    @Test
    fun bubble_bursts_even_during_a_pause() {
        val scene = scene()
        val last = (CryTimeline.POP * 24).toInt()
        for (i in 0..last) scene.step(i, listOf(points.face(1, i, 0f)))
        val before = scene.faces[0].tears.dropCount
        scene.advance(listOf(points.face(1, last, 0f)), CryTimeline.POP + .2, .2)
        assertTrue(scene.faces[0].tears.dropCount >= before + 12, "брызг ${scene.faces[0].tears.dropCount - before}")
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, emptyList())
            assertTrue(!scene.isPlaying)
        }
        assertEquals(CryScene.NONE, scene.show)
    }

    private fun CryScene.step(i: Int, seen: List<ArtFace>) = advance(seen, i / 24.0, 1 / 24.0)

    private fun scene() = CryScene().apply { resize(1920, 1080) }

    private companion object {
        const val FRAMES = 130

        /** Вид капли в [CryWater.drops]. */
        const val ON_GLASS = 1.0
    }
}
