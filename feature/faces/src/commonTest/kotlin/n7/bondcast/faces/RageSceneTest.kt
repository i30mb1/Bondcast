package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Сверка злости с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, смена размера. Лицо — нарисованная Синтел. */
class RageSceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_rages_like_the_prototype() = compare(RageGolden.ONE, floatArrayOf(0f))

    @Test
    fun two_faces_rage_like_the_prototype() = compare(RageGolden.TWO, floatArrayOf(0f, 900f))

    private fun compare(text: String, shifts: FloatArray) {
        val scene = scene()
        val golden = Golden(text)
        for (i in 0 until FRAMES) {
            scene.step(i, shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) })
            golden.compare(i) { scene.numbers(it) }
        }
        golden.finish()
    }

    /** То же, что пишет golden-rage.mjs: после двоеточия — место лица у клубов, иначе — какое по счёту рисование. */
    private fun RageScene.numbers(name: String): List<Double> {
        val at = name.substringAfter(':', "0").toInt()
        return when (val what = name.substringBefore(':')) {
            "share" -> light.share.numbers()
            "bits" -> Golden.digest(bits)
            "rings" -> Golden.digest(rings)
            "puffs" -> Golden.digest(faces[at].smoke.stream)
            "visible" -> listOf(order[at].smoke.visible.toDouble())
            else -> when (what.substringBefore('.')) {
                "face" -> face(what.substringAfter('.'), order[at])
                "teeth" -> teeth(what.substringAfter('.'), order[at / 2], isUpper = at % 2 == 1)
                "smoke" -> smoke(what.substringAfter('.'), order[at])
                else -> picture(what.substringAfter('.'))
            }
        }
    }

    private fun RageScene.face(name: String, f: RageFace): List<Double> {
        uniforms.fill(f, mood, order, count)
        return when (name) {
            "middle" -> listOf(f.areaX, f.areaY)
            "shown" -> listOf(f.shown)
            "vein" -> listOf(mood.vein)
            "brow" -> listOf(f.across(8), f.down(8))
            "other" -> uniforms.others.numbers()
            "fO" -> uniforms.place.numbers()
            "fA" -> uniforms.axis.numbers()
            "fL" -> uniforms.lips.numbers()
            "mA" -> uniforms.mouth.numbers()
            "mB" -> uniforms.roll.numbers()
            "fC" -> uniforms.cheeks.numbers()
            "fN" -> uniforms.nose.numbers()
            "fE" -> uniforms.eyes.numbers()
            "eyeW" -> uniforms.eyeWidth.numbers()
            "eyeH" -> uniforms.eyeHeight.numbers()
            "drop" -> uniforms.drop.numbers()
            "fH" -> uniforms.head.numbers()
            "fB" -> f.brows.raw.numbers()
            "fV" -> f.veins.raw.numbers()
            "mood" -> uniforms.mood.numbers()
            "stir" -> uniforms.stir.numbers()
            else -> error(name)
        }
    }

    private fun RageScene.teeth(name: String, f: RageFace, isUpper: Boolean): List<Double> {
        uniforms.bite(f, teethPart)
        return when (name) {
            "slot" -> listOf(f.slot.toDouble())
            "turn" -> uniforms.turn.numbers()
            "cell" -> uniforms.cell.numbers()
            "jaw" -> listOf(uniforms.jaw * (if (isUpper) .75 else -1.25), RageJaws.HINGE)
            else -> error(name)
        }
    }

    private fun RageScene.smoke(name: String, f: RageFace): List<Double> {
        uniforms.light(f, mood)
        return when (name) {
            "slot" -> listOf(f.slot.toDouble())
            "S" -> listOf(f.size)
            "fire" -> uniforms.fire.numbers()
            "blush" -> uniforms.blush.numbers()
            else -> error(name)
        }
    }

    private fun RageScene.picture(name: String): List<Double> {
        if (hasTeeth) for (i in 0 until count) uniforms.bite(order[i], teethPart)
        return when (name) {
            "fO" -> uniforms.faces.numbers()
            "fA" -> uniforms.axes.numbers()
            "mouth" -> uniforms.mouths.numbers()
            "look" -> uniforms.looks.numbers()
            "fire" -> uniforms.fires.numbers()
            "wave" -> uniforms.waves.numbers()
            "teeth" -> uniforms.teeth.numbers()
            "shake" -> uniforms.shake.numbers()
            "flush" -> uniforms.flush.numbers()
            "sootK" -> uniforms.soot.numbers()
            "whole" -> listOf(RageTimeline.shown(mood.t), biggest, teethPart, 768.0)
            else -> error(name)
        }
    }

    // ---------- чего в эталоне нет

    @Test
    fun repeated_show_starts_clean() {
        val scene = scene()
        val first = show(scene)
        scene.restart()
        assertEquals(RageScene.NONE, scene.show)
        assertContentEquals(first, show(scene))
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: RageScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.step(i, listOf(points.face(7, i, 0f)))
            if (scene.isPlaying) all += scene.everything()
        }
        return all.toFloatArray()
    }

    private fun RageScene.everything(): List<Float> =
        with(uniforms) { listOf(faces, axes, mouths, looks, fires, waves, shake, flush, soot, light.share).flatMap { it.toList() } } +
            faces.flatMap { it.smoke.stream.filled() } + bits.filled() + rings.filled()

    private fun VertexStream.filled(): List<Float> = List(count * stride) { data.raw[it] }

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
        for (i in 0 until FRAMES) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 0, 0f)), RageTimeline.LENGTH_S - .001, .02)
        assertEquals(0.0, RageTimeline.shown(RageTimeline.LENGTH_S - .001))
        // искры и копоть ложатся поверх кадра, мимо общей доли показа
        assertTrue(scene.bits.filled().chunked(8).all { it[5] == 0f && it[6] == 0f })
        scene.advance(listOf(points.face(1, 0, 0f)), RageTimeline.LENGTH_S, .001)
        assertFalse(scene.isPlaying)
    }

    @Test
    fun four_faces_share_the_smoke_and_near_ones_are_drawn_last() {
        val alone = scene()
        val scene = scene()
        var one = 0
        var shared = 0
        for (i in 0 until FRAMES) {
            alone.step(i, listOf(points.face(1, i, 0f)))
            scene.step(i, List(4) { points.face(it + 1, i, it * 420f) })
            if (!scene.isPlaying) continue
            assertEquals(4, scene.count)
            val sizes = List(4) { scene.order[it].size }
            assertEquals(sizes.sorted(), sizes)
            assertTrue(scene.everything().all { it.isFinite() })
            one += alone.faces[0].smoke.visible
            shared += scene.faces[0].smoke.visible
        }
        assertTrue(shared < one * .65, "$shared из $one")
    }

    @Test
    fun lost_face_fades_and_returns_without_a_jerk() {
        val scene = scene()
        for (i in 0 until 40) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.step(40, emptyList())
        assertTrue(scene.faces[0].shown in .5.. .95)
        assertEquals(0f, scene.light.share[0])
        for (i in 41 until 49) scene.step(i, emptyList())
        assertFalse(scene.isPlaying)
        // под новым номером и в стороне
        scene.step(49, listOf(points.face(2, 49, 200f)))
        assertTrue(scene.isPlaying)
        assertTrue(scene.faces[0].shown < 1)
        assertEquals(0.0, scene.faces[0].speedX)
        for (i in 50 until 56) scene.step(i, listOf(points.face(2, i, 200f)))
        assertEquals(1.0, scene.faces[0].shown)
    }

    /** Колечко — только у тех, кто был при этом: пришедшему позже его не из чего выпустить. */
    @Test
    fun late_face_has_no_ring() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, List(if (i < 112) 1 else 2) { points.face(it + 1, i, it * 900f) })
            if (i > 112) assertTrue(scene.rings.count <= 1)
        }
    }

    @Test
    fun new_size_of_the_frame_keeps_the_show() {
        val scene = scene()
        for (i in 0 until 70) scene.step(i, listOf(points.face(1, i, 0f)))
        val show = scene.show
        scene.resize(1080, 1920)
        assertFalse(scene.isPlaying)
        for (i in 70 until FRAMES) {
            scene.step(i, listOf(points.face(1, i, 0f)))
            assertTrue(scene.isPlaying)
            assertTrue(scene.everything().all { it.isFinite() })
        }
        assertEquals(show, scene.show)
        assertEquals(1.0, scene.faces[0].shown)
    }

    @Test
    fun pause_of_the_camera_does_not_blow_the_smoke_away() {
        val scene = scene()
        for (i in 0 until 35) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 40, 200f)), 2.4, 1.0)
        assertTrue(scene.everything().all { it.isFinite() })
        assertTrue(scene.faces[0].smoke.visible > 0)
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, emptyList())
            assertFalse(scene.isPlaying || scene.hasTeeth)
        }
        assertEquals(RageScene.NONE, scene.show)
    }

    /** Числа посчитаны отдельно, на Node: ready-jaws.js. */
    @Test
    fun jaws_are_read_whole() {
        val jaws = RageJaws(appFile("jaws.bin"))
        for ((count, triangles, sum, numbers) in listOf(LOWER, UPPER)) {
            val jaw = jaws.read()
            assertEquals(count.toInt(), jaw.vertices.count)
            assertEquals(jaw.vertices.capacity, jaw.vertices.count)
            assertEquals(triangles.toInt() * 3, jaw.triangles.size)
            assertEquals(sum, jaw.vertices.data.raw.sumOf { it.toDouble() }, 1e-3)
            assertEquals(numbers, jaw.triangles.sumOf { (it.toInt() and 0xffff).toDouble() })
        }
    }

    private fun RageScene.step(i: Int, seen: List<ArtFace>) = advance(seen, i / 24.0, 1 / 24.0)

    private fun scene() = RageScene(isLight = false).apply { resize(1920, 1080) }

    private companion object {
        const val FRAMES = 130

        // вершин, треугольников, сумма всех чисел, сумма номеров
        val LOWER = listOf(11715.0, 21506.0, 40480.15943, 397424392.0)
        val UPPER = listOf(11922.0, 21872.0, 43299.73386, 409688452.0)
    }
}
