package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceTest {

    @Test
    fun straight_face_looks_down() {
        val face = head(500f, 400f, 100f)
        assertEquals(0f, face.downX, 1e-3f)
        assertEquals(1f, face.downY, 1e-3f)
        assertEquals(100f, face.radius, 1f)
        assertEquals(0f, face.turn, 1e-3f)
    }

    @Test
    fun mirrored_points_are_put_back_as_seen() {
        val face = head(500f, 400f, 100f, isMirrored = true)
        assertTrue(face.x(FacePart.EYE_LEFT) < face.x(FacePart.EYE_RIGHT))
        assertTrue(face.x(FacePart.MOUTH_LEFT) < face.x(FacePart.MOUTH_RIGHT))
        assertTrue(face.x(FacePart.SIDE_LEFT) < face.x(FacePart.SIDE_RIGHT))
    }

    @Test
    fun spot_leans_with_the_head() {
        // голова лежит на боку: низ лица смотрит влево
        val face = Face.of { part ->
            val (x, y) = head(0f, 0f, 100f).let { it.x(part) to it.y(part) }
            500 - y to 400 + x
        }
        assertEquals(-1f, face.downX, 1e-3f)
        assertEquals(90f, face.angle(), .1f)
        val (x, y) = Spot(SpotAt.MOUTH, down = 1f).on(face)
        assertEquals(face.mouthX - 100, x, .5f)
        assertEquals(face.mouthY, y, .5f)
    }

    @Test
    fun face_is_built_from_the_mesh() {
        // у каждой точки свои числа: видно, какая куда попала. Глаза — над ртом, левый слева: иначе стороны поменялись бы местами
        val size = Face.MESH_POINTS * 3
        val two = FloatArray(size * 2) { it.toFloat() }
        two[468 * 3] = 0f
        two[468 * 3 + 1] = 0f
        two[473 * 3] = 5000f
        two[473 * 3 + 1] = 0f
        val face = Face.ofMesh(two)
        assertTrue(face.hasMesh)
        val expected = mapOf(
            FacePart.EYE_LEFT to 468, FacePart.EYE_RIGHT to 473, FacePart.LIP_TOP to 13, FacePart.LIP_BOTTOM to 14, FacePart.NOSE to 4, FacePart.CHIN to 152,
            FacePart.FOREHEAD to 10, FacePart.MOUTH_LEFT to 61, FacePart.MOUTH_RIGHT to 291, FacePart.SIDE_LEFT to 234, FacePart.SIDE_RIGHT to 454,
        )
        for ((part, point) in expected) {
            assertEquals(two[point * 3], face.x(part), part.name)
            assertEquals(two[point * 3 + 1], face.y(part), part.name)
        }
        val mesh = FloatArray(size).also(face::copyMesh)
        assertContentEquals(two.copyOf(size), mesh)

        // второе лицо в том же массиве
        val second = FloatArray(size).also(Face.ofMesh(two, from = size)::copyMesh)
        assertContentEquals(two.copyOfRange(size, size * 2), second)
    }
}

/** Лицо прямо в камеру с полушириной [r]; глаза на 0,05 выше центра, рот на 0,55 ниже. */
internal fun head(x: Float, y: Float, r: Float, isMirrored: Boolean = false): Face = Face.of { part ->
    val s = if (isMirrored) -1 else 1
    val (dx, dy) = when (part) {
        FacePart.EYE_LEFT -> -.38f * s to -.25f
        FacePart.EYE_RIGHT -> .38f * s to -.25f
        FacePart.MOUTH_LEFT -> -.3f * s to .6f
        FacePart.MOUTH_RIGHT -> .3f * s to .6f
        FacePart.SIDE_LEFT -> -1f * s to 0f
        FacePart.SIDE_RIGHT -> 1f * s to 0f
        FacePart.LIP_TOP -> 0f to .58f
        FacePart.LIP_BOTTOM -> 0f to .62f
        FacePart.NOSE -> 0f to .2f
        FacePart.CHIN -> 0f to 1.1f
        FacePart.FOREHEAD -> 0f to -1f
    }
    x + dx * r to y + dy * r
}
