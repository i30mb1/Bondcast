package n7.bondcast.faces

/** Программы безумных глаз. У простого вида нет ресниц, а растянутая кожа читается одной точкой. */
internal class CrazyPrograms(isLight: Boolean) : EyedPrograms(ArtKit.CRAZY, isLight, CrazyShaders.header(isLight)) {
    val face = spec("face", CrazyShaders.FACE_VERTEX, CrazyShaders.FACE, OUTPUT, ArtBlend.OVER)
}
