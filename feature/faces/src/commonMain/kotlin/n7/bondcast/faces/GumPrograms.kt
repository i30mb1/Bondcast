package n7.bondcast.faces

/** Программы жвачки. */
internal class GumPrograms(isLight: Boolean) : ArtPrograms(ArtKit.GUM, isLight, GumShaders.header(isLight)) {
    val room = room()
    val light = light()
    val relief = full("relief", GumShaders.RELIEF, ArtFormat.HALF)
    val picture = spec("picture", GumShaders.PICTURE_VERTEX, GumShaders.PICTURE, OUTPUT)
    val web = layer("web", GumStringShaders.WEB_VERTEX, GumStringShaders.WEB, listOf(4, 2))
    val skin = layer("skin", GumShaders.SKIN_VERTEX, GumShaders.SKIN, listOf(4, 4, 3), isOneSided = true)
    val rope = layer("rope", GumStringShaders.ROPE_VERTEX, GumStringShaders.ROPE, listOf(4, 3, 2))
    val ball = layer("ball", GumBallShaders.BALL_VERTEX, GumBallShaders.BALL, listOf(2), isOneSided = true)
    val tear = layer("tear", GumBallShaders.TEAR_VERTEX, GumBallShaders.TEAR, listOf(2))
    val shred = layer("shred", GumBallShaders.SHRED_VERTEX, GumBallShaders.SHRED, listOf(4, 4, 4), isCopied = true)

    private fun layer(
        name: String, vertex: String, fragment: String, vertices: List<Int>, isCopied: Boolean = false, isOneSided: Boolean = false,
    ) = spec(name, vertex, fragment, OUTPUT, ArtBlend.LAYER, vertices, isCopied, isOneSided = isOneSided)
}
