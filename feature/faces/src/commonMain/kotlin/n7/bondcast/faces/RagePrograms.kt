package n7.bondcast.faces

/**
 * Программы злости. Тексты у обоих видов одни: у простого мельче картинки и меньше дыма.
 *
 * @param hasHorns без рогов их программу не собираем
 */
internal class RagePrograms(isLight: Boolean, hasHorns: Boolean = true) : ArtPrograms(ArtKit.RAGE, isLight, RageShaders.HEADER) {
    val room = room()
    val rows = full("rows", LiveShaders.LIGHT_ROWS, ArtFormat.HALF, ArtBlend.OVER)
    val head = spec("head", LiveShaders.HEAD_VERTEX, LiveShaders.HEAD, HALF, vertices = listOf(3, 4), depth = ArtDepth.NEAREST)
    val face = spec("face", RageShaders.FACE_VERTEX, RageShaders.FACE, TWO_HALVES)
    val teeth = spec("teeth", RageShaders.TEETH_VERTEX, RageShaders.TEETH, BYTES, vertices = listOf(3, 3, 4), depth = ArtDepth.NEAREST)
    val shade = spec("shade", RageSmokeShaders.SHADE_VERTEX, RageSmokeShaders.SHADE, BYTES, ArtBlend.PAINT, PUFF, isCopied = true)
    val smoke = spec("smoke", RageSmokeShaders.SMOKE_VERTEX, RageSmokeShaders.SMOKE, HALF, ArtBlend.PAINT, PUFF, isCopied = true)
    val ring = spec("ring", RageSmokeShaders.RING_VERTEX, RageSmokeShaders.RING, HALF, ArtBlend.PAINT, listOf(4, 4, 4), isCopied = true)
    val horn = if (!hasHorns) null else spec(
        "horn", RageHornShaders.HORN_VERTEX, RageHornShaders.HORN, BYTES, vertices = listOf(3, 3, 3), depth = ArtDepth.NEAREST, isSmooth = true,
    )
    val picture = full("picture", RageShaders.PICTURE, ArtFormat.OUTPUT)
    val bit = spec("bit", RageSmokeShaders.BIT_VERTEX, RageSmokeShaders.BIT, OUTPUT, ArtBlend.LAYER, listOf(4, 4), isCopied = true)

    private companion object {
        /** Как в [RagePuffs.stream]. */
        val PUFF = listOf(4, 4, 4, 4)
    }
}
