package n7.bondcast.faces

/** Программы золотой маски. Тексты у обоих видов одни. */
internal class MidasPrograms(isLight: Boolean) : ArtPrograms(ArtKit.MIDAS, isLight, MidasShaders.HEADER) {
    val room = room()
    val shape = spec("shape", MidasShaders.TILE_VERTEX, MidasShaders.SHAPE, HALF, vertices = SURFACE)
    val capture = spec("capture", MidasShaders.TILE_VERTEX, MidasShaders.CAPTURE, HALF, ArtBlend.MIX, SURFACE)
    val blur = full("blur", MidasShaders.BLUR, ArtFormat.HALF)
    val film = full("film", MidasShaders.FILM, ArtFormat.HALF)
    val bump = full("bump", MidasShaders.BUMP, ArtFormat.HALF)
    val mirror = spec("mirror", MidasShaders.MIRROR_VERTEX, MidasShaders.MIRROR, HALF)
    val metal =
        spec("metal", MidasShaders.METAL_VERTEX, MidasShaders.METAL, TWO_HALVES, vertices = SURFACE, depth = ArtDepth.NEAREST)
    val drop = spec(
        "drop", MidasShaders.DROP_VERTEX, MidasShaders.DROP, TWO_HALVES, ArtBlend.ADD, listOf(4, 4, 4), isCopied = true,
        depth = ArtDepth.SKIPPED,
    )
    val glow = full("glow", MidasShaders.GLOW, ArtFormat.HALF)
    val picture = spec("picture", MidasShaders.PICTURE_VERTEX, MidasShaders.PICTURE, OUTPUT)

    private companion object {
        /** Как в [MidasScene.surface]. */
        val SURFACE = listOf(2, 3, 2)
    }
}
