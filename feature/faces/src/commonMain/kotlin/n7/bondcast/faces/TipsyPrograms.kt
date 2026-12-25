package n7.bondcast.faces

/** Программы хмельного лица. У простого вида нет ресниц и пор, тени у глаз короче, а румянец считается в вершинах. */
internal class TipsyPrograms(isLight: Boolean) : EyedPrograms(ArtKit.TIPSY, isLight, TipsyShaders.header(isLight), TipsyShaders.ROWS) {
    val bubbles = full("bubbles", TipsyShaders.BUBBLES, ArtFormat.BYTES)
    val face = spec("face", TipsyShaders.FACE_VERTEX, TipsyShaders.FACE, OUTPUT, ArtBlend.OVER, listOf(2))
    val fleck = spec("fleck", TipsyShaders.FLECK_VERTEX, TipsyShaders.FLECK, OUTPUT, ArtBlend.OVER, TipsyFlecks.PARTS, isCopied = true)
}
