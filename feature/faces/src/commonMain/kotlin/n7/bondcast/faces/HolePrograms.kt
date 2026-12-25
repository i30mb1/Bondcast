package n7.bondcast.faces

/** Программы чёрной дыры. */
internal class HolePrograms(isLight: Boolean) : ArtPrograms(ArtKit.HOLE, isLight, HoleShaders.header(isLight)) {
    val head = spec("head", LiveShaders.HEAD_VERTEX, LiveShaders.HEAD, HALF, vertices = listOf(3, 4), depth = ArtDepth.NEAREST)
    val mouth = spec("mouth", HoleShaders.MOUTH_VERTEX, HoleShaders.MOUTH, BYTES, ArtBlend.MAX, listOf(2, 2))
    val street = spec("street", SceneShaders.FULL_VERTEX, HoleShaders.STREET, listOf(ArtFormat.BYTES, ArtFormat.BYTES))
    val lamp = full("lamp", HoleShaders.LAMP, ArtFormat.HALF)
    val hole = full("hole", HoleShaders.HOLE, ArtFormat.HALF)
    val picture = full("picture", HoleShaders.PICTURE, ArtFormat.OUTPUT)
    val spark = spec("spark", HoleShaders.SPARK_VERTEX, HoleShaders.SPARK, OUTPUT, ArtBlend.GLOW, listOf(4, 4), isCopied = true)
}
