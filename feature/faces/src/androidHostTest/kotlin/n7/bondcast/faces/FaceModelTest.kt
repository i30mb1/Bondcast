package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class FaceModelTest {

    @Test
    fun `кадр не дошёл до модели — она свободна для следующего`() {
        val model = FaceModel(finder = { error("не дошло") }, onFaces = { _, _ -> })
        assertFails { model.offer(2f, 1) { throw OutOfMemoryError() } }
        var asked = 0
        repeat(2) { model.offer(2f, 1) { asked++; null } }
        assertEquals(2, asked)
    }
}
