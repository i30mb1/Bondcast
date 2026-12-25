package n7.bondcast.faces

/** Программы рвоты и радуги. */
internal class VomitPrograms(isLight: Boolean) : ArtPrograms(ArtKit.VOMIT, isLight, VomitShaders.header(isLight)) {
    val room = room()
    val light = light()
    val film = full("film", VomitShaders.FILM, ArtFormat.HALF)
    val dab = spec("dab", VomitShaders.DAB_VERTEX, VomitShaders.DAB, HALF, ArtBlend.MAX, listOf(4, 4), isCopied = true)
    val mask = spec("mask", VomitShaders.MASK_VERTEX, VomitShaders.MASK, BYTES, ArtBlend.MAX, listOf(2, 4))
    val segment =
        spec("segment", VomitShaders.SEGMENT_VERTEX, VomitShaders.SEGMENT, TWO_HALVES, ArtBlend.ADD, listOf(4, 4, 4, 4), isCopied = true)
    val skin = spec("skin", VomitShaders.SKIN_VERTEX, VomitShaders.SKIN, TWO_HALVES, ArtBlend.ADD, listOf(2, 3))
    val surface = full("surface", VomitShaders.SURFACE, ArtFormat.HALF)
    val blur = full("blur", VomitShaders.BLUR, ArtFormat.HALF)
    val picture = spec("picture", VomitShaders.PICTURE_VERTEX, VomitShaders.PICTURE, OUTPUT)
    val drop = spec("drop", VomitShaders.DROP_VERTEX, VomitShaders.DROP, OUTPUT, ArtBlend.OVER, listOf(4, 4, 4), isCopied = true)
}
