package n7.bondcast.faces

/** Программы рвоты: что собрать до первого кадра. */
internal class VomitPrograms(private val isLight: Boolean) {

    private val header = VomitShaders.header(isLight)
    private val liquid = listOf(ArtFormat.HALF, ArtFormat.HALF)

    val copy = full("copy", VomitShaders.COPY, ArtFormat.OUTPUT)
    val room = full("room", VomitShaders.ROOM, ArtFormat.BYTES)
    val light = full("light", VomitShaders.LIGHT, ArtFormat.HALF, ArtBlend.MIX)
    val film = full("film", VomitShaders.FILM, ArtFormat.HALF)
    val dab = spec("dab", VomitShaders.DAB_VERTEX, VomitShaders.DAB, listOf(ArtFormat.HALF), ArtBlend.MAX, listOf(4, 4), isCopied = true)
    val mask = spec("mask", VomitShaders.MASK_VERTEX, VomitShaders.MASK, listOf(ArtFormat.BYTES), ArtBlend.MAX, listOf(2, 4))
    val segment =
        spec("segment", VomitShaders.SEGMENT_VERTEX, VomitShaders.SEGMENT, liquid, ArtBlend.ADD, listOf(4, 4, 4, 4), isCopied = true)
    val skin = spec("skin", VomitShaders.SKIN_VERTEX, VomitShaders.SKIN, liquid, ArtBlend.ADD, listOf(2, 3))
    val surface = full("surface", VomitShaders.SURFACE, ArtFormat.HALF)
    val blur = full("blur", VomitShaders.BLUR, ArtFormat.HALF)
    val picture = spec("picture", VomitShaders.PICTURE_VERTEX, VomitShaders.PICTURE, listOf(ArtFormat.OUTPUT))
    val drop =
        spec("drop", VomitShaders.DROP_VERTEX, VomitShaders.DROP, listOf(ArtFormat.OUTPUT), ArtBlend.OVER, listOf(4, 4, 4), isCopied = true)

    val all = listOf(copy, room, light, film, dab, mask, segment, skin, surface, blur, picture, drop)

    private fun full(name: String, fragment: String, into: ArtFormat, blend: ArtBlend = ArtBlend.NONE) =
        spec(name, VomitShaders.FULL_VERTEX, fragment, listOf(into), blend)

    private fun spec(
        name: String,
        vertex: String,
        fragment: String,
        into: List<ArtFormat>,
        blend: ArtBlend = ArtBlend.NONE,
        vertices: List<Int> = emptyList(),
        isCopied: Boolean = false,
    ) = ProgramSpec(name, isLight, header, vertex, fragment, into, blend, vertices, isCopied)
}
