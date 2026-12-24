package n7.bondcast.faces

/** Лицо для рисования: номер держится, пока лицо в кадре, [mesh] — [Face.MESH_POINTS] троек x, y вниз и глубина, в пикселях кадра. */
internal class ArtFace(val id: Int, val mesh: FloatArray)
