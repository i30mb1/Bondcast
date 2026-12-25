package n7.bondcast.faces

/**
 * Маски рта: горло и верхняя губа, за которой жидкость прячется. Ещё сетки лица — для бледной кожи и для плёнки.
 *
 * @param cell пикселей кадра в точке маски
 */
internal class VomitMouth(cell: Double) {

    /** x, y; верхняя губа, горло, 0, глубина горла. */
    val mouth = VertexStream(VomitScene.FACES * 800, 2, 4)

    /** x, y; 0, 0, бледность, 0. */
    val tone = VertexStream(FaceMesh.POINTS, 2, 4)

    /** x, y; место на плёнке, её доля. */
    val skin = VertexStream(FaceMesh.POINTS, 2, 3)

    private val ring = LipRing(1.5 * cell)

    private val toneShare = Floats(FaceMesh.POINTS)
    private val skinShare = Floats(FaceMesh.POINTS)

    init {
        toneShare.raw.fill(1f)
        skinShare.raw.fill(1f)
        for (i in FaceMesh.NEAR_CORNERS) skinShare[i] = .4
        for (i in FaceMesh.INNER) skinShare[i] = .22
        for (i in FaceMesh.CORNERS) skinShare[i] = 0.0
        for (i in FaceMesh.OVAL) {
            skinShare[i] = 0.0
            toneShare[i] = 0.0
        }
    }

    fun build(faces: Array<VomitFace>, t: Double) {
        mouth.count = 0
        val jaw = VomitTimeline.jaw(t)
        for (f in faces) {
            if (!f.isUsed) continue
            val open = clamp(jaw * f.shown * 2.2, 0.0, 1.0)
            if (open < .02) continue
            ring.build(f.moved, open)
            throat(f, open)
            lip(f)
        }
    }

    private fun vertex(x: Double, y: Double, lip: Double, hole: Double, depth: Double) {
        if (mouth.isFull) return
        val d = mouth.data
        val o = mouth.next()
        d[o] = x
        d[o + 1] = y
        d[o + 2] = lip
        d[o + 3] = hole
        d[o + 4] = 0.0
        d[o + 5] = depth
    }

    private fun throat(f: VomitFace, open: Double) {
        ring.throat(f.screenX(0.0, .02), f.screenY(0.0, .02), open, open * .34) { x, y, hole, depth -> vertex(x, y, 0.0, hole, depth) }
    }

    /** Полоса над верхней губой прячет жидкость за собой. */
    private fun lip(f: VomitFace) {
        val upX = f.axisY * f.size * .22
        val upY = -f.axisX * f.size * .22
        for (i in 0 until LipRing.UPPER) {
            val ax = ring.points[i * 2]
            val ay = ring.points[i * 2 + 1]
            val bx = ring.points[i * 2 + 2]
            val by = ring.points[i * 2 + 3]
            vertex(ax, ay, 1.0, 0.0, 0.0)
            vertex(bx, by, 1.0, 0.0, 0.0)
            vertex(ax + upX, ay + upY, 1.0, 0.0, 0.0)
            vertex(ax + upX, ay + upY, 1.0, 0.0, 0.0)
            vertex(bx, by, 1.0, 0.0, 0.0)
            vertex(bx + upX, by + upY, 1.0, 0.0, 0.0)
        }
    }

    /** Сетка в [tone] — одна на все лица: наполнить, нарисовать, наполнить следующей. */
    fun fillTone(f: VomitFace, t: Double) {
        val pale = VomitTimeline.queasy(t) * f.shown
        val d = tone.data
        tone.count = FaceMesh.POINTS
        for (i in 0 until FaceMesh.POINTS) {
            val o = i * tone.stride
            d[o] = f.moved[i * 2]
            d[o + 1] = f.moved[i * 2 + 1]
            d[o + 4] = pale * toneShare[i]
        }
    }

    /** То же для [skin]. */
    fun fillSkin(f: VomitFace) {
        val d = skin.data
        skin.count = FaceMesh.POINTS
        for (i in 0 until FaceMesh.POINTS) {
            val o = i * skin.stride
            d[o] = f.moved[i * 2]
            d[o + 1] = f.moved[i * 2 + 1]
            d[o + 2] = f.canon[i * 2] / VomitFilm.WIDTH + .5
            d[o + 3] = (f.canon[i * 2 + 1] - VomitFilm.TOP) / VomitFilm.HEIGHT
            d[o + 4] = skinShare[i]
        }
    }
}
