package n7.bondcast.faces

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceTrackerTest {

    private val tracker = FaceTracker()
    private fun ms(value: Int) = 1_000_000_000L + value * 1_000_000L

    @Test
    fun face_keeps_its_number_while_it_moves_and_another_joins() {
        tracker.update(listOf(head(500f, 400f, 100f)), ms(0))
        val id = tracker.at(ms(0)).single().id
        tracker.update(listOf(head(1200f, 400f, 130f), head(530f, 400f, 100f)), ms(50))
        assertEquals(id, tracker.at(ms(50)).single { it.eyesX < 800 }.id)
        assertEquals(2, tracker.at(ms(50)).size)
    }

    @Test
    fun lost_face_is_held_for_a_moment_and_then_gone() {
        tracker.update(listOf(head(500f, 400f, 100f)), ms(0))
        tracker.update(emptyList(), ms(50))
        assertEquals(1, tracker.at(ms(200)).size)
        assertEquals(0, tracker.at(ms(400)).size)
    }

    @Test
    fun face_that_comes_back_soon_is_the_same() {
        tracker.update(listOf(head(500f, 400f, 100f)), ms(0))
        tracker.update(emptyList(), ms(50))
        val id = tracker.at(ms(50)).single().id
        tracker.update(listOf(head(510f, 400f, 100f)), ms(150))
        assertEquals(id, tracker.at(ms(150)).single().id)
    }

    @Test
    fun trembling_points_are_calmed() {
        val random = Random(1)
        var raw = 0f
        var smooth = 0f
        var lastRaw = 500f
        var lastSmooth = 500f
        for (i in 0..100) {
            val x = 500f + random.nextFloat() * 6 - 3
            tracker.update(listOf(head(x, 400f, 100f)), ms(i * 40))
            val shown = tracker.at(ms(i * 40)).single().eyesX
            raw += abs(x - lastRaw)
            smooth += abs(shown - lastSmooth)
            lastRaw = x
            lastSmooth = shown
        }
        assertTrue(smooth < raw * .6f, "дрожь: было $raw, стало $smooth")
    }

    /** Разбор раз в 40 мс и отвечает через 40: без доводки эффект отставал бы от идущего лица. */
    @Test
    fun walking_face_is_led_to_the_frame_time() {
        val speed = 300f // px/с, три полуширины головы
        for (i in 0..20) tracker.update(listOf(head(200 + speed * i * .04f, 400f, 100f)), ms(i * 40))
        val late = 40
        val truth = 200 + speed * (20 * .04f + late / 1000f)
        val shown = tracker.at(ms(20 * 40 + late)).single().eyesX
        assertTrue(abs(shown - truth) < 8f, "ждали $truth, вышло $shown")
    }

    /** Голова рванула и встала: у придержанного кадра точки между разборами известны, угадывать нечего. */
    @Test
    fun held_frame_gets_the_place_where_the_face_really_was() {
        fun truth(ms: Int) = 500f + 400f * ((ms - 400) / 200f).coerceIn(0f, 1f)
        for (now in 0..1000 step 33) {
            tracker.update(listOf(head(truth(now), 400f, 100f)), ms(now))
            if (now < 100) continue
            val held = now - 50
            val shown = tracker.at(ms(held)).single().eyesX
            assertTrue(abs(shown - truth(held)) < 14f, "$held мс: ждали ${truth(held)}, вышло $shown")
        }
    }

    @Test
    fun held_frame_of_a_still_face_does_not_tremble() {
        val random = Random(1)
        var raw = 0f
        var smooth = 0f
        var lastRaw = 500f
        var lastSmooth = 500f
        for (i in 0..100) {
            val x = 500f + random.nextFloat() - .5f
            tracker.update(listOf(head(x, 400f, 100f)), ms(i * 33))
            if (i < 2) continue
            val shown = tracker.at(ms(i * 33 - 33)).single().eyesX
            raw += abs(x - lastRaw)
            smooth += abs(shown - lastSmooth)
            lastRaw = x
            lastSmooth = shown
        }
        assertTrue(smooth < raw * .6f, "дрожь: было $raw, стало $smooth")
    }

    @Test
    fun held_frame_does_not_trail_behind_a_turn() {
        fun truth(i: Int) = 500f + 60f * minOf(i % 20, 20 - i % 20)
        for (i in 0..60) {
            tracker.update(listOf(head(truth(i), 400f, 100f)), ms(i * 33))
            if (i < 3) continue
            val shown = tracker.at(ms(i * 33 - 66)).single().eyesX
            assertTrue(abs(shown - truth(i - 2)) < 1f, "кадр $i: ждали ${truth(i - 2)}, вышло $shown")
        }
    }

    @Test
    fun face_is_not_shown_before_it_was_seen() {
        tracker.update(listOf(head(500f, 400f, 100f)), ms(100))
        assertEquals(0, tracker.at(ms(60)).size)
    }
}
