package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EffectPlayerTest {

    private fun play(effect: FaceEffect, faces: List<Face>, fps: Int = 30, each: (EffectPlayer) -> Unit = {}): EffectPlayer {
        val player = EffectPlayer(effect, 1920, 1080, seed = 5)
        while (!player.isOver) {
            player.step(1f / fps, faces)
            each(player)
        }
        return player
    }

    @Test
    fun every_effect_shows_something_and_ends() {
        for (effect in FaceEffects.all) {
            var shown = 0
            val player = play(effect, listOf(head(960f, 400f, 150f))) { if (it.area != null) shown++ }
            assertTrue(shown > 30, "${effect.id}: видно $shown кадров")
            assertEquals(effect.seconds + EffectPlayer.TAIL_S, player.time, .1f)
        }
    }

    @Test
    fun without_faces_nothing_is_drawn() {
        for (effect in FaceEffects.all) play(effect, emptyList()) { assertNull(it.area, effect.id) }
    }

    @Test
    fun crowd_and_edges_do_not_break_it() {
        val crowd = (0..11).map { i -> head(i * 190f - 60, 60f + i * 95, 20f + i * 12).let { Face(i, it.points) } }
        for (effect in FaceEffects.all) for (fps in listOf(24, 60)) play(effect, crowd, fps) { player ->
            player.area?.let {
                assertTrue(it.left >= 0 && it.top >= 0 && it.right <= 1920 && it.bottom <= 1080, effect.id)
            }
        }
    }

    @Test
    fun liquid_is_opaque_inside_and_empty_outside() {
        val field = LiquidField(assertNotNull(FaceEffects.byId("vomit")).layers.filterIsInstance<FaceLayer.Pour>().first().ink, 1920, 1080)
        repeat(3) { field.drop(960f, 540f, 90f) }
        val pixels = IntArray(field.width * field.height)
        field.paint(pixels, field.width, field.height, 0, 0)
        val alpha = { x: Int, y: Int -> pixels[y * field.width + x] ushr 24 }
        assertTrue(alpha(160, 90) > 240)
        assertEquals(0, alpha(5, 5))
        // предумноженная альфа: цвет не ярче своей непрозрачности
        assertTrue(pixels.all { (it shr 8 and 0xFF) <= (it ushr 24) && (it shr 16 and 0xFF) <= (it ushr 24) })
        field.clear()
        field.paint(pixels, field.width, field.height, 0, 0)
        assertTrue(pixels.all { it == 0 })
    }
}
