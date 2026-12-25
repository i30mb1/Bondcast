package n7.bondcast.faces

/**
 * Хмельное лицо: [TipsyScene] считает, что оно делает, здесь его рисует видеочип — [EyedArt], потом сетка на каждое лицо, поверх — летящая
 * пена. Кожу двигают кисти в вершинах сетки, а глаза, рот и пенные усы считаются в точке.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class TipsyArt(
    isLight: Boolean, gpu: ArtGpu, private val tipsy: TipsyScene = TipsyScene(), programs: TipsyPrograms = TipsyPrograms(isLight),
) : EyedArt<TipsyFace>(gpu, programs, tipsy, isLight, TipsyScene.ROW) {

    override val lengthNs: Long = (TipsyTimeline.LENGTH_S * 1e9).toLong()

    private val bubbles = built(programs.bubbles)
    private val face = built(programs.face)
    private val fleck = built(programs.fleck)

    private lateinit var grid: ArtVertices
    private lateinit var flecks: ArtVertices

    /** Плитка с пузырьками пены: одна на все показы. */
    private lateinit var foam: ArtTarget

    /** Сколько её строк уже готово. */
    private var baked = 0
    private val cut = IntArray(4)

    override suspend fun SequenceScope<Unit>.prepareMore() {
        foam = gpu.target("foam", TILE, TILE, ArtFormat.BYTES, isMipmapped = true, isRepeated = true)
        flecks = gpu.strips(tipsy.flecks)
        yield(Unit)
        val points = VertexStream((CELLS + 1) * (CELLS + 1), 2)
        for (j in 0..CELLS) for (i in 0..CELLS) {
            val o = points.next()
            points.data[o] = i / CELLS.toDouble()
            points.data[o + 1] = j / CELLS.toDouble()
        }
        grid = gpu.mesh(points, gpu.numbers(GumMesh.grid(CELLS, CELLS)))
    }

    override fun drift(t: Double): Double = TipsyTimeline.drift(t)

    override fun ArtProgram.setRows() {
        tipsy.fillSpots(roomMap.width)
        set3("spots", tipsy.spots)
    }

    override fun paintFaces(frame: ArtFrame, t: Double) {
        if (baked < TILE) {
            bakeFoam(t)
            gpu.open(frame.output, ArtStart.Keep)
        }
        gpu.use(face)
        face.setPictures(frame.picture)
        face.set("bub", foam.texture)
        for (i in 0 until tipsy.count) {
            face.setTipsy(tipsy.order[i], t)
            gpu.draw(grid)
        }
        tipsy.fillFlecks(t)
        if (tipsy.flecks.count > 0) drawFlecks()
    }

    /** По полосе за кадр: до первой пены ещё есть время. Лицо пришло поздно — всё сразу. */
    private fun bakeFoam(t: Double) {
        val rows = if (t > HURRY_S) TILE - baked else TILE / BAKE_PARTS
        gpu.open(foam, if (baked == 0) nothing else ArtStart.Keep)
        gpu.use(bubbles)
        cut[1] = baked
        cut[2] = TILE
        cut[3] = rows
        gpu.drawFull(cut)
        baked += rows
        if (baked == TILE) gpu.buildMipmaps(foam)
    }

    private fun ArtProgram.setTipsy(f: TipsyFace, t: Double) {
        setFace(f)
        tipsy.fillOwn(f, t)
        val u = tipsy.own
        set("show", (TipsyTimeline.shown(t) * f.shown).toFloat())
        set4("quad", u.quad)
        set4("head", u.head)
        set4("sway", u.sway)
        set4("bA", f.mime.brushes.places.raw)
        set4("bB", f.mime.brushes.shapes.raw)
        set4("flap", f.mime.flap)
        set4("mK", u.wide)
        set2("fm", f.foam.line.raw)
        set4("fx", u.foam)
        set3("fk", u.foamAge)
        set4("fN", u.nose)
        set4("fC", u.cheeks)
        set3("fS", u.glow)
        set4("fW", u.folds)
        set2("eT", u.spots)
    }

    private fun drawFlecks() {
        gpu.use(fleck)
        fleck.set("room", mirrorMap.texture)
        fleck.set("noiseT", noise)
        fleck.set("lightT", rowsMap.texture)
        fleck.set("bub", foam.texture)
        fleck.setSize()
        gpu.draw(flecks)
    }

    private companion object {
        /** Клеток в сетке лица по каждой стороне. */
        const val CELLS = 88
        const val TILE = 512
        const val BAKE_PARTS = 4

        /** Раньше пены на лице не видно, см. [TipsyTimeline.FOAM]. */
        const val HURRY_S = .1
    }
}
