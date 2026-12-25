package n7.bondcast.faces

/** Программы безумных глаз. У простого вида нет ресниц и пор, а тени у глаз короче. */
internal class CrazyPrograms(isLight: Boolean) : EyedPrograms(ArtKit.CRAZY, isLight, CrazyShaders.header(isLight)) {
    val face = spec("face", CrazyShaders.FACE_VERTEX, CrazyShaders.FACE, OUTPUT, ArtBlend.OVER)
}
