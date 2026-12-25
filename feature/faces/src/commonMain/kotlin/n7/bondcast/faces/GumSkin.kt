package n7.bondcast.faces

import kotlin.math.abs

/** Прилипшая жвачка — на сетке самого лица, поэтому держится на нём, как бы оно ни повернулось. */
internal class GumSkin {

    val stream = VertexStream(FaceMesh.POINTS, 4, 4, 3)

    fun fill(f: GumFace) {
        stream.count = 0
        for (i in 0 until FaceMesh.POINTS) {
            val o = stream.next()
            val x = GumMesh.canon[i * 2]
            stream.data[o] = f.points[i * 2]
            stream.data[o + 1] = f.points[i * 2 + 1]
            stream.data[o + 2] = f.landmarks[i * 3]
            stream.data[o + 3] = f.landmarks[i * 3 + 1]
            stream.data[o + 4] = x
            stream.data[o + 5] = GumMesh.canon[i * 2 + 1]
            stream.data[o + 6] = 1 - smooth(.30, .42, abs(x))
            stream.data[o + 7] = 0.0
            for (k in 0..2) stream.data[o + 8 + k] = f.normals.data[i * 3 + k]
        }
    }
}
