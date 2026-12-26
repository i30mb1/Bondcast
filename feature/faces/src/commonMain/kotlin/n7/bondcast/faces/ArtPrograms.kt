package n7.bondcast.faces

/** Программы одного эффекта: что собрать до первого кадра. */
internal abstract class ArtPrograms(private val kit: ArtKit, private val isLight: Boolean, private val header: String) {

    /** В том порядке, в каком объявлены. */
    val all: List<ProgramSpec> get() = made
    private val made = ArrayList<ProgramSpec>()

    /** Кадр как есть, см. [drawCamera]. */
    val copy = full("copy", SceneShaders.COPY, ArtFormat.OUTPUT)

    /** Для [drawRoom]. */
    protected fun room() = full("room", SceneShaders.ROOM, ArtFormat.BYTES)

    /** Для [drawLight]. */
    protected fun light() = full("light", SceneShaders.LIGHT, ArtFormat.HALF, ArtBlend.MIX)

    /** На всю картинку. */
    protected fun full(name: String, fragment: String, into: ArtFormat, blend: ArtBlend = ArtBlend.NONE) =
        spec(name, SceneShaders.FULL_VERTEX, fragment, listOf(into), blend)

    protected fun spec(
        name: String,
        vertex: String,
        fragment: String,
        into: List<ArtFormat>,
        blend: ArtBlend = ArtBlend.NONE,
        vertices: List<Int> = emptyList(),
        isCopied: Boolean = false,
        depth: ArtDepth = ArtDepth.NONE,
        isOneSided: Boolean = false,
        isSmooth: Boolean = false,
    ) = ProgramSpec(kit, name, isLight, header, vertex, fragment, into, blend, vertices, isCopied, depth, isOneSided, isSmooth).also { made += it }

    protected companion object {
        val BYTES = listOf(ArtFormat.BYTES)
        val HALF = listOf(ArtFormat.HALF)
        val TWO_HALVES = listOf(ArtFormat.HALF, ArtFormat.HALF)
        val OUTPUT = listOf(ArtFormat.OUTPUT)
    }
}
