package n7.bondcast.faces

/** Одно лицо: что с ним сделала дыра. Глотает её только главное, остальным достаётся свет. */
internal class HoleFace(slot: Int) : SlotFace(slot) {

    val jaw = HoleJaw(this)

    /** Куда смотрит кожа: по ней ложится свет дыры. */
    val normals = MeshNormals(HoleHead.SKIN)

    /** Щель между губами до эффекта, в высотах лица. */
    val gap: Double
        get() = length(
            landmarks[FaceMesh.LIP_TOP * 3] - landmarks[FaceMesh.LIP_BOTTOM * 3],
            landmarks[FaceMesh.LIP_TOP * 3 + 1] - landmarks[FaceMesh.LIP_BOTTOM * 3 + 1],
        ) / size

    /** Глубина ушей: от неё считаем высоту к зрителю. */
    val earZ: Double get() = (landmarks[FaceMesh.EAR_LEFT * 3 + 2] + landmarks[FaceMesh.EAR_RIGHT * 3 + 2]) / 2

    // середина головы на экране
    val headX: Double get() = (landmarks[FaceMesh.EAR_LEFT * 3] + landmarks[FaceMesh.EAR_RIGHT * 3]) / 2
    val headY: Double get() = (landmarks[FaceMesh.FOREHEAD * 3 + 1] + landmarks[FaceMesh.CHIN_TIP * 3 + 1]) / 2
}
