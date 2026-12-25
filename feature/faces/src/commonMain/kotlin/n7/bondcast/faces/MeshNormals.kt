package n7.bondcast.faces

/** Куда смотрит кожа в каждой точке сетки: x, y вниз, z к зрителю. @param triangles по часовой стрелке, как [FaceMesh.oriented]. */
internal class MeshNormals(private val triangles: ShortArray) {

    val data = Floats(FaceMesh.POINTS * 3)

    /** @param points [SlotFace.landmarks]. */
    fun measure(points: Floats) {
        data.clear()
        for (i in triangles.indices step 3) {
            val a = triangles[i] * 3
            val b = triangles[i + 1] * 3
            val c = triangles[i + 2] * 3
            val ux = points[b] - points[a]
            val uy = points[b + 1] - points[a + 1]
            val uz = points[a + 2] - points[b + 2]
            val vx = points[c] - points[a]
            val vy = points[c + 1] - points[a + 1]
            val vz = points[a + 2] - points[c + 2]
            val x = uy * vz - uz * vy
            val y = uz * vx - ux * vz
            val z = ux * vy - uy * vx
            add(a, x, y, z)
            add(b, x, y, z)
            add(c, x, y, z)
        }
        for (i in 0 until data.size step 3) {
            val l = length(data[i], data[i + 1], data[i + 2]).orOne()
            data[i] /= l
            data[i + 1] /= l
            data[i + 2] /= l
        }
    }

    private fun add(at: Int, x: Double, y: Double, z: Double) {
        data[at] += x
        data[at + 1] += y
        data[at + 2] += z
    }
}
