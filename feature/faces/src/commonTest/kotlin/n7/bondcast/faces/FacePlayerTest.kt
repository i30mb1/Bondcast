package n7.bondcast.faces

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FacePlayerTest {

    private val played = ArrayList<Pair<FaceLook, FaceTarget>>()
    private val player = object : FacePlayer {
        override suspend fun play(look: FaceLook, target: FaceTarget, onStarted: () -> Unit) {
            played += look to target
            onStarted()
        }
    }

    @Test
    fun `имена из панели`() = runTest {
        var started = 0
        player.play("vomit", everyone = true) { started++ }
        player.play("rainbow", everyone = false) { started++ }
        assertEquals(listOf(FaceLook.VOMIT to FaceTarget.ALL, FaceLook.RAINBOW to FaceTarget.MAIN), played)
        assertEquals(2, started)
        // эти же имена — в server/stream/panel/memes.js
        assertEquals(listOf("vomit", "rainbow", "hole", "gum", "midas", "crazy", "rage", "cry", "tipsy"), FaceLook.entries.map { it.id })
    }

    @Test
    fun `вида ещё нет — ошибка до показа`() = runTest {
        assertFailsWith<IllegalArgumentException> { player.play("fish", everyone = true) {} }
        assertEquals(emptyList(), played)
    }
}
