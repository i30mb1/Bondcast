package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Сверка хмельного лица с эталоном на JS и то, чего в эталоне нет: потеря лица, повторы, смена размера. Лицо — нарисованная Синтел. */
class TipsySceneTest {

    private val points = SintelFace()

    // ---------- эталон

    @Test
    fun one_face_moves_like_the_prototype() = compare(TipsyGolden.ONE, floatArrayOf(0f))

    @Test
    fun two_faces_move_like_the_prototype() = compare(TipsyGolden.TWO, floatArrayOf(0f, 900f))

    private fun compare(text: String, shifts: FloatArray) {
        val scene = scene()
        val golden = Golden(text)
        for (i in 0 until FRAMES) {
            scene.step(i, shifts.mapIndexed { k, shift -> points.face(k + 1, i, shift) })
            scene.fillFlecks(i / 24.0)
            scene.fillSpots(ROOM)
            golden.compare(i) { scene.numbers(it, i / 24.0) }
        }
        golden.finish()
    }

    /** То же, что пишет golden-tipsy.mjs: у чисел лица в конце имени — его место. */
    private fun TipsyScene.numbers(name: String, t: Double): List<Double> {
        when (name) {
            "mouth" -> return Golden.digest(mouth.stream)
            "bits" -> return Golden.digest(flecks)
            "share" -> return light.share.numbers()
            "spots" -> return digest(spots, 3)
        }
        val f = faces[name.last().digitToInt()]
        fill(f)
        fillOwn(f, t)
        return when (name.dropLast(1)) {
            "slot" -> listOf(f.slot.toDouble())
            "show" -> listOf(TipsyTimeline.shown(t) * f.shown)
            "quad" -> own.quad.numbers()
            "head" -> own.head.numbers()
            "sway" -> own.sway.numbers()
            "flap" -> f.mime.flap.numbers()
            "bA" -> digest(f.mime.brushes.places.raw, 4)
            "bB" -> digest(f.mime.brushes.shapes.raw, 4)
            "fm" -> digest(f.foam.line.raw, 2)
            "fx" -> own.foam.numbers()
            "fk" -> own.foamAge.numbers()
            "fN" -> own.nose.numbers()
            "fC" -> own.cheeks.numbers()
            "fS" -> own.glow.numbers()
            "fW" -> own.folds.numbers()
            "other" -> uniforms.others.numbers()
            "cheek" -> uniforms.cheek.numbers()
            "mO" -> uniforms.mouth.numbers()
            "mA" -> uniforms.axis.numbers()
            "mJ" -> uniforms.jaw.numbers()
            "mK" -> own.wide.numbers()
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

    private fun digest(numbers: FloatArray, stride: Int): List<Double> {
        val stream = VertexStream(numbers.size / stride, stride)
        numbers.copyInto(stream.data.raw)
        stream.count = stream.capacity
        return Golden.digest(stream)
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

    @Test
    fun show_cut_short_leaves_nothing_to_the_next() {
        val scene = scene()
        // оборвался, пока летит сдутая пена
        for (i in 0 until 112) scene.step(i, listOf(points.face(3, i, 0f)))
        scene.fillFlecks(111 / 24.0)
        assertTrue(scene.flecks.count > 20)
        scene.restart()
        assertContentEquals(show(scene()), show(scene))
    }

    /** Весь показ одной строкой чисел. */
    private fun show(scene: TipsyScene): FloatArray {
        val all = ArrayList<Float>()
        for (i in 0 until FRAMES) {
            scene.step(i, listOf(points.face(7, i, 0f)))
            all += scene.everything(i / 24.0)
        }
        return all.toFloatArray()
    }

    private fun TipsyScene.everything(t: Double): List<Float> {
        fillFlecks(t)
        val flying = (0 until flecks.count * flecks.stride).map { flecks.data[it].toFloat() }
        return flying + light.share.toList() + irisAt.toList() + (0 until count).flatMap { i ->
            val f = order[i]
            fill(f)
            fillOwn(f, t)
            val ours = with(own) { listOf(quad, head, sway, wide, foam, foamAge, nose, cheeks, glow, folds) }
            val eyes = with(uniforms) { listOf(jaw, drawn, lids, look, iris, shake) }
            (ours + eyes + listOf(f.mime.flap, f.mime.brushes.places.raw, f.mime.brushes.shapes.raw, f.foam.line.raw)).flatMap { it.toList() }
        }
    }

    @Test
    fun face_in_another_place_plays_another_way() {
        val scene = scene()
        scene.step(0, listOf(points.face(1, 0, 0f)))
        val first = scene.faces[0].hiccup
        scene.restart()
        scene.step(0, listOf(points.face(1, 0, 3f)))
        assertNotEquals(first, scene.faces[0].hiccup)
    }

    @Test
    fun last_frame_is_the_camera() {
        val scene = scene()
        for (i in 0..(TipsyTimeline.LENGTH_S * 24).toInt()) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 0, 0f)), TipsyTimeline.LENGTH_S, .01)
        scene.fillFlecks(TipsyTimeline.LENGTH_S)
        assertEquals(0.0, TipsyTimeline.shown(TipsyTimeline.LENGTH_S))
        assertEquals(0, scene.flecks.count)
        val f = scene.faces[0]
        val moves = with(f.sway) { listOf(x, y, roll, wide, tall) } + listOf(f.drop, f.mouthOpen, f.mime.flush, f.eyes[0].growth, f.eyes[1].growth)
        for (x in moves) assertEquals(0.0, x, 1e-12)
        // и кожа на месте
        for (i in 0 until TipsyBrushes.COUNT) for (k in 2..3) {
            assertEquals(0.0, f.mime.brushes.places[i * 4 + k], .05, "кисть $i сдвигает")
            assertEquals(0.0, f.mime.brushes.shapes[i * 4 + k], 1e-3, "кисть $i раздувает")
        }
    }

    @Test
    fun four_faces_have_room_for_all_their_foam() {
        val scene = scene()
        var most = 0
        for (i in 0 until FRAMES) {
            scene.step(i, List(4) { points.face(it + 1, i, it * 420f) })
            assertEquals(4, scene.count)
            val sizes = List(4) { scene.order[it].size }
            assertEquals(sizes.sorted(), sizes)
            assertTrue(scene.everything(i / 24.0).all { it.isFinite() })
            most = maxOf(most, scene.flecks.count)
            assertTrue(!scene.flecks.isFull)
        }
        assertTrue(most > 100, "пены в воздухе самое большее $most")
    }

    @Test
    fun lost_face_fades_with_its_foam_and_returns_without_a_jerk() {
        val scene = scene()
        for (i in 0 until 108) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.fillFlecks(107 / 24.0)
        assertTrue(scene.flecks.count > 20)
        scene.step(108, emptyList())
        assertTrue(scene.faces[0].shown in .5.. .95)
        for (i in 109 until 117) scene.step(i, emptyList())
        scene.fillFlecks(116 / 24.0)
        assertEquals(0, scene.count + scene.mouth.stream.count + scene.flecks.count)
        // под новым номером и в стороне
        scene.step(117, listOf(points.face(2, 117, 200f)))
        val f = scene.faces[0]
        assertEquals(1, scene.count)
        assertTrue(f.shown < 1)
        assertEquals(0.0, f.sway.speed)
        for (e in f.eyes) assertEquals(0.0, e.headX)
        for (i in 118 until 124) scene.step(i, listOf(points.face(2, i, 200f)))
        assertEquals(1.0, f.shown)
    }

    @Test
    fun new_size_of_the_frame_keeps_the_show() {
        val scene = scene()
        for (i in 0 until 70) scene.step(i, listOf(points.face(1, i, 0f)))
        val show = scene.show
        val hiccup = scene.faces[0].hiccup
        scene.resize(1080, 1920)
        for (i in 70 until FRAMES) {
            scene.step(i, listOf(points.face(1, i, 0f)))
            assertTrue(scene.everything(i / 24.0).all { it.isFinite() })
            val quad = scene.own.quad
            assertTrue(quad[0] >= 0 && quad[1] >= 0 && quad[2] <= 1080 && quad[3] <= 1920, "сетка за кадром: ${quad.toList()}")
        }
        assertEquals(show, scene.show)
        assertEquals(hiccup, scene.faces[0].hiccup)
        assertEquals(1.0, scene.faces[0].shown)
    }

    @Test
    fun pause_of_the_camera_does_not_tear_the_face() {
        val scene = scene()
        for (i in 0 until 30) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.advance(listOf(points.face(1, 40, 200f)), 2.3, 1.0)
        assertTrue(scene.everything(2.3).all { it.isFinite() })
        val f = scene.faces[0]
        for (e in f.eyes) assertTrue(e.lookX in -.8.. .8 && e.slipX in -.09.. .09)
        for (jelly in listOf(f.sway.cheeks, f.sway.jaw)) assertTrue(length(jelly.x, jelly.y) <= .0551)
    }

    /** Сдул пену, пока камера молчала: хлопья всё равно в воздухе. */
    @Test
    fun foam_flies_off_even_during_a_pause() {
        val scene = scene()
        val last = (TipsyTimeline.BLOW * 24).toInt()
        for (i in 0..last) scene.step(i, listOf(points.face(1, i, 0f)))
        scene.fillFlecks(last / 24.0)
        assertEquals(0, scene.flecks.count)
        scene.advance(listOf(points.face(1, last, 0f)), TipsyTimeline.BLOW + .3, .3)
        scene.fillFlecks(TipsyTimeline.BLOW + .3)
        assertTrue(scene.flecks.count > 20, "хлопьев ${scene.flecks.count}")
    }

    @Test
    fun empty_frame_is_not_a_crash() {
        val scene = scene()
        for (i in 0 until FRAMES) {
            scene.step(i, emptyList())
            scene.fillFlecks(i / 24.0)
            assertEquals(0, scene.count + scene.mouth.stream.count + scene.flecks.count)
        }
        assertEquals(EyedScene.NONE, scene.show)
    }

    private fun TipsyScene.step(i: Int, seen: List<ArtFace>) = advance(seen, i / 24.0, 1 / 24.0)

    private fun scene() = TipsyScene().apply { resize(1920, 1080) }

    private companion object {
        const val FRAMES = 127

        /** Ширина маленькой камеры при кадре 1920×1080, см. [RoomSize]. */
        const val ROOM = 256
    }
}
