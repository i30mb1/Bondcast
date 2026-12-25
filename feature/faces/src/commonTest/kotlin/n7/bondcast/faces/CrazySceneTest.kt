package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Сверка безумных глаз с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, смена размера. Лицо — нарисованная Синтел. */
class CrazySceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_moves_like_the_prototype() = compare(CrazyGolden.ONE, floatArrayOf(0f))

    @Test
    fun two_faces_move_like_the_prototype() = compare(CrazyGolden.TWO, floatArrayOf(0f, 900f))

    private fun compare(text: String, shifts: FloatArray) {
        val scene = scene()
        val golden = Golden(text)
        for (i in 0 until FRAMES) {
            scene.step(i, shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) })
            golden.compare(i) { scene.numbers(it, i / 24.0) }
        }
        golden.finish()
    }

    /** То же, что пишет golden-crazy.mjs: у чисел лица в конце имени — его место. */
    private fun CrazyScene.numbers(name: String, t: Double): List<Double> {
        if (name == "mouth") return Golden.digest(mouth.stream)
        if (name == "share") return light.share.numbers()
        val f = faces[name.last().digitToInt()]
        fill(f)
        val nose = FaceMesh.NOSE_BASE * 3
        return when (name.dropLast(1)) {
            "slot" -> listOf(f.slot.toDouble())
            "show" -> listOf(CrazyTimeline.shown(t) * f.shown)
            "head" -> listOf(f.landmarks[nose], f.landmarks[nose + 1], -f.stretch * .55, f.stretch)
            "other" -> uniforms.others.numbers()
            "cheek" -> uniforms.cheek.numbers()
            "mO" -> uniforms.mouth.numbers()
            "mA" -> uniforms.axis.numbers()
            "mJ" -> uniforms.jaw.numbers()
            "mK" -> uniforms.wide.numbers()
            "eC" -> uniforms.place.numbers()
            "eS" -> uniforms.real.numbers()
            "eD" -> uniforms.drawn.numbers()
            "eL" -> uniforms.lids.numbers()
            "eG" -> uniforms.look.numbers()
            "eP" -> uniforms.iris.numbers()
            "eM" -> uniforms.shake.numbers()
            else -> error(name)
        }
    }

    // ---------- чего в эталоне нет

    @Test
    fun repeated_show_starts_clean() {
        val scene = scene()
        val first = show(scene)
        scene.restart()
        assertEquals(EyedScene.NONE, scene.show)
        assertContentEquals(first, show(scene))
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: CrazyScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.step(i, listOf(points.face(7, i, 0f)))
            all += scene.everything()
        }
        return all.toFloatArray()
    }

    private fun CrazyScene.everything(): List<Float> = light.share.toList() + irisAt.toList() + (0 until count).flatMap {
        fill(order[it])
        with(uniforms) { listOf(jaw, drawn, lids, look, iris, shake).flatMap { it.toList() } }
    }

    @Test
    fun face_in_another_place_plays_another_way() {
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
        for (i in 0..(CrazyTimeline.LENGTH_S * 24).toInt()) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 0, 0f)), CrazyTimeline.LENGTH_S, .01)
        assertEquals(0.0, CrazyTimeline.shown(CrazyTimeline.LENGTH_S))
        val f = scene.faces[0]
        for (x in listOf(f.drop, f.stretch, f.mouthOpen, f.eyes[0].growth, f.eyes[1].growth)) assertEquals(0.0, x, 1e-12)
    }

    @Test
    fun near_faces_are_drawn_last_and_only_new_ones_ask_for_the_iris() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, List(4) { points.face(it + 1, i, it * 420f) })
            assertEquals(4, scene.count)
            val sizes = List(4) { scene.order[it].size }
            assertEquals(sizes.sorted(), sizes)
            assertEquals(i < 2, scene.needsIris, "кадр $i")
            assertTrue(scene.everything().all { it.isFinite() })
        }
    }

    @Test
    fun lost_face_fades_and_returns_without_a_jerk() {
        val scene = scene()
        for (i in 0 until 40) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.step(40, emptyList())
        assertTrue(scene.faces[0].shown in .5.. .95)
        assertEquals(0f, scene.light.share[0])
        for (i in 41 until 49) scene.step(i, emptyList())
        assertEquals(0, scene.count)
        assertEquals(0, scene.mouth.stream.count)
        // под новым номером и в стороне
        scene.step(49, listOf(points.face(2, 49, 200f)))
        assertEquals(1, scene.count)
        assertTrue(scene.faces[0].shown < 1)
        for (e in scene.faces[0].eyes) assertEquals(0.0, e.headX)
        for (i in 50 until 56) scene.step(i, listOf(points.face(2, i, 200f)))
        assertEquals(1.0, scene.faces[0].shown)
    }

    @Test
    fun new_size_of_the_frame_keeps_the_show() {
        val scene = scene()
        for (i in 0 until 70) scene.step(i, listOf(points.face(1, i, 0f)))
        val show = scene.show
        scene.resize(1080, 1920)
        for (i in 70 until FRAMES) {
            scene.step(i, listOf(points.face(1, i, 0f)))
            scene.bound(scene.faces[0])
            val cut = scene.cut
            assertTrue(cut[0] >= 0 && cut[1] >= 0 && cut[0] + cut[2] <= 1080 && cut[1] + cut[3] <= 1920, "вырез за кадром: ${cut.toList()}")
            assertTrue(scene.everything().all { it.isFinite() })
        }
        assertEquals(show, scene.show)
        assertEquals(1.0, scene.faces[0].shown)
    }

    @Test
    fun pause_of_the_camera_does_not_tear_the_eyes_off() {
        val scene = scene()
        for (i in 0 until 30) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 40, 200f)), 2.3, 1.0)
        assertTrue(scene.everything().all { it.isFinite() })
        for (e in scene.faces[0].eyes) assertTrue(e.lookX in -.8.. .8 && e.slipX in -.09.. .09)
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, emptyList())
            assertEquals(0, scene.count + scene.mouth.stream.count)
        }
        assertEquals(EyedScene.NONE, scene.show)
    }

    private fun CrazyScene.step(i: Int, seen: List<ArtFace>) = advance(seen, i / 24.0, 1 / 24.0)

    private fun scene() = CrazyScene().apply { resize(1920, 1080) }

    private companion object {
        const val FRAMES = 130
    }
}
