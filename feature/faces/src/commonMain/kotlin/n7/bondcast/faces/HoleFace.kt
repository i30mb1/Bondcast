package n7.bondcast.faces

/** Одно лицо: что с ним сделала дыра. Глотает её только главное, остальным достаётся свет. */
internal class HoleFace(slot: Int) : SlotFace(slot) {

    val jaw = HoleJaw(this)

    /** Куда смотрит кожа: по ней ложится свет дыры. */
    val normals = MeshNormals(HeadShape.SKIN)

    /** Щель между губами до эффекта, в высотах лица. */
    val gap: Double
        get() = length(
            landmarks[FaceMesh.LIP_TOP * 3] - landmarks[FaceMesh.LIP_BOTTOM * 3],
            landmarks[FaceMesh.LIP_TOP * 3 + 1] - landmarks[FaceMesh.LIP_BOTTOM * 3 + 1],
        ) / size
}
