package n7.bondcast.faces

/** Программы рыданий. У простого вида сухая кожа не блестит, а на воде нет пены и ряби. */
internal class CryPrograms(isLight: Boolean) : ArtPrograms(ArtKit.CRY, isLight, CryShaders.header(isLight)) {
    val room = room()
    val rows = full("rows", LiveShaders.LIGHT_ROWS, ArtFormat.HALF, ArtBlend.OVER)
    val mirror = spec("mirror", LiveShaders.MIRROR_VERTEX, CryShaders.MIRROR, HALF)
    val head = spec("head", LiveShaders.HEAD_VERTEX, LiveShaders.HEAD, HALF, vertices = listOf(3, 4), depth = ArtDepth.NEAREST)
    val folds = spec("folds", CryShaders.FACE_VERTEX, CryShaders.FOLDS, HALF)
    val blob = spec("blob", CryShaders.BLOB_VERTEX, CryShaders.BLOB, HALF, ArtBlend.ADD, listOf(4, 4, 2), isCopied = true)
    val picture = spec("picture", CryShaders.FACE_VERTEX, CryShaders.PICTURE, OUTPUT)
    val drop = spec("drop", CryShaders.DROP_VERTEX, CryShaders.DROP, OUTPUT, ArtBlend.LAYER, listOf(4, 4), isCopied = true)
}
