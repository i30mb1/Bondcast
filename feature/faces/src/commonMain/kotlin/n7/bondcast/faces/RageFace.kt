package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max

/** Злое лицо: мерки с точек, гримаса и всё, что из него летит. Длины — в высотах лица, начало — в середине рта. */
internal class RageFace(slot: Int) : SlotFace(slot) {

    val mime = RageMime()
    val normals = MeshNormals(HeadShape.SKIN)
    val jets = RageJets()
    val smoke = RagePuffs()
    val sparks = RageBits()
    val bursts = RageBursts()

    /** Точки лица на экране, x и y: голову рисуем там, где она в кадре. */
    val screen = Floats(FaceMesh.POINTS * 2)

    var seed = 0
        private set
    private var state = 0

    /** Куда уплывает колечко. */
    var side = 1.0
        private set

    // полуширины рта, губы посередине, уголки, подбородок
    var lipLeft = .05
        private set
    var lipRight = .05
        private set
    val lipHalf: Double get() = (lipLeft + lipRight) / 2
    var lipUp = 0.0
        private set
    var lipLow = 0.0
        private set
    var cornerLeft = 0.0
        private set
    var cornerRight = 0.0
        private set
    var chin = 0.0
        private set

    // глаза, левый и правый в кадре
    val eyeX = DoubleArray(2)
    val eyeY = DoubleArray(2)
    val eyeWidth = DoubleArray(2)
    val eyeUp = DoubleArray(2)
    val eyeDown = DoubleArray(2)

    var noseX = 0.0
        private set
    var noseY = 0.0
        private set

    /** Ноздри: x и y по очереди. */
    val nostrils = DoubleArray(4)

    /** На бровь по четыре: внутренний конец, внешний. */
    val brows = Floats(8)

    /** Сколько брови есть куда опускаться. */
    val browDrop = DoubleArray(2)

    /** На вену по восемь: четыре точки. */
    val veins = Floats(16)

    /** Середина головы: вокруг неё она растёт и дрожит. */
    var middleX = 0.0
        private set
    var middleY = 0.0
        private set

    /** Поворот вбок и наклон вперёд, радианы. */
    var yaw = 0.0
        private set
    var pitch = 0.0
        private set

    // куда смотрит лицо
    val forwardX: Double get() = normalX
    val forwardY: Double get() = normalY

    val isSeen: Boolean get() = isUsed && shown > 0

    // середина места, которое лицо меняет в кадре: на экране, радиусом в высоту лица
    val areaX: Double get() = screenX(0.0, -.12)
    val areaY: Double get() = screenY(0.0, -.12)

    /** Высота точки к зрителю над ушами, в точках кадра. */
    fun height(i: Int): Double = earZ - landmarks[i * 3 + 2]

    /** Новый показ — новые случайности. */
    fun shuffle(show: Int) {
        seed = show + slot * 31
        state = seed * 7919 + 13
        side = if (random() < .5) -1.0 else 1.0
        forget()
    }

    override fun forget() {
        super.forget()
        smoke.clear()
        sparks.clear()
        bursts.clear()
    }

    /** mulberry32, как в образце. Порядок вызовов менять нельзя: от него зависит весь дым. */
    fun random(): Double {
        state += 0x6D2B79F5
        var x = (state xor (state ushr 15)) * (1 or state)
        x = (x + (x xor (x ushr 7)) * (61 or x)) xor x
        return (x xor (x ushr 14)).toShare()
    }

    /** От −[a] до [a]. */
    fun spread(a: Double): Double = (random() - .5) * 2 * a

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        super.update(id, mesh, dt, isSudden)
        for (i in 0 until FaceMesh.POINTS) {
            screen[i * 2] = landmarks[i * 3]
            screen[i * 2 + 1] = landmarks[i * 3 + 1]
        }
        normals.measure(landmarks)
        val top = FaceMesh.FOREHEAD * 3
        val bottom = FaceMesh.CHIN_TIP * 3
        pitch = atan2(landmarks[bottom + 2] - landmarks[top + 2], length(landmarks[bottom] - landmarks[top], landmarks[bottom + 1] - landmarks[top + 1]))
        yaw = -atan2(axisAcross[2], length(axisAcross[0], axisAcross[1]))
        measureMouth()
        for (e in 0..1) measureEye(e)
        measureNose()
        for (e in 0..1) measureBrow(e)
        middleX = mix(across(FaceMesh.FOREHEAD), across(FaceMesh.CHIN_TIP), .42)
        middleY = mix(down(FaceMesh.FOREHEAD), down(FaceMesh.CHIN_TIP), .42) - .03
    }

    private fun measureMouth() {
        lipLeft = max(-across(FaceMesh.MOUTH_LEFT), .035) * 1.04
        lipRight = max(across(FaceMesh.MOUTH_RIGHT), .035) * 1.04
        cornerLeft = down(FaceMesh.MOUTH_LEFT)
        cornerRight = down(FaceMesh.MOUTH_RIGHT)
        lipUp = down(FaceMesh.LIP_TOP)
        lipLow = down(FaceMesh.LIP_BOTTOM)
        if (lipLow < lipUp) {
            lipUp = (lipUp + lipLow) / 2
            lipLow = lipUp
        }
        chin = down(FaceMesh.CHIN_TIP)
    }

    private fun measureEye(e: Int) {
        val o = e * 4
        val left = EYES[o]
        val right = EYES[o + 1]
        val top = down(EYES[o + 2])
        val bottom = down(EYES[o + 3])
        eyeX[e] = (across(left) + across(right)) / 2
        eyeY[e] = (top + bottom) / 2
        eyeUp[e] = max(eyeY[e] - top, 0.0)
        eyeDown[e] = max(bottom - eyeY[e], 0.0)
        eyeWidth[e] = max(abs(across(right) - across(left)) / 2, .03)
    }

    private fun measureNose() {
        noseX = (across(WING_LEFT) + across(WING_RIGHT)) / 2
        noseY = (down(WING_LEFT) + down(WING_RIGHT)) / 2 + .012
        val tip = across(FaceMesh.NOSE)
        val base = down(FaceMesh.NOSE_BASE)
        nostrils[0] = mix(across(WING_LEFT), tip, .50)
        nostrils[1] = mix(down(WING_LEFT), base, .55)
        nostrils[2] = mix(across(WING_RIGHT), tip, .50)
        nostrils[3] = mix(down(WING_RIGHT), base, .55)
    }

    private fun measureBrow(e: Int) {
        for (k in 0..1) between(BROWS[e * 4 + k * 2], BROWS[e * 4 + k * 2 + 1], .35, brows, e * 4 + k * 2)
        for (k in 0..3) between(VEINS[e * 8 + k * 2], VEINS[e * 8 + k * 2 + 1], VEIN_SHARES[k], veins, e * 8 + k * 2)
        browDrop[e] = clamp(eyeY[e] - .055 - brows[e * 4 + 1], .048, .094)
    }

    /** Точка на доле [share] от [a] до [b]. */
    private fun between(a: Int, b: Int, share: Double, into: Floats, at: Int) {
        into[at] = mix(across(a), across(b), share)
        into[at + 1] = mix(down(a), down(b), share)
    }

    // где на экране точка кожи после дрожи и роста головы

    fun movedX(across: Double, down: Double): Double = screenX(movedAcross(across), movedDown(down))

    fun movedY(across: Double, down: Double): Double = screenY(movedAcross(across), movedDown(down))

    private fun movedAcross(x: Double) = middleX + (x - middleX) * (1 + mime.growX) + mime.shiftX

    private fun movedDown(y: Double) = middleY + (y - middleY) * (1 + mime.growY) + mime.shiftY

    private companion object {
        const val WING_LEFT = 48
        const val WING_RIGHT = 278

        /** Уголки, верхнее веко, нижнее. */
        val EYES = intArrayOf(33, 133, 159, 145, 362, 263, 386, 374)
        val BROWS = intArrayOf(107, 55, 70, 105, 336, 285, 300, 334)
        val VEINS = intArrayOf(105, 104, 69, 67, 104, 103, 103, 67, 334, 333, 299, 297, 333, 332, 332, 297)
        val VEIN_SHARES = doubleArrayOf(.30, .55, .75, .2)
    }
}
