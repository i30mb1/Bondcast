package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** Числа для видеочипа; порядок в каждом описан в [RageShaders.WARP], [RageShaders.PICTURE] и [RageSmokeShaders]. */
internal class RageUniforms {

    // одно лицо: [fill] перед его проходом
    val place = FloatArray(4)
    val axis = FloatArray(4)
    val lips = FloatArray(4)
    val mouth = FloatArray(4)
    val roll = FloatArray(4)
    val cheeks = FloatArray(4)
    val nose = FloatArray(4)
    val eyes = FloatArray(4)
    val eyeWidth = FloatArray(2)
    val eyeHeight = FloatArray(4)
    val drop = FloatArray(2)
    val head = FloatArray(4)
    val mood = FloatArray(4)
    val stir = FloatArray(4)
    val others = FloatArray(12)

    // весь кадр: по четыре на место, у пустых — нули
    val faces = FloatArray(16)
    val axes = FloatArray(16)
    val mouths = FloatArray(16)
    val looks = FloatArray(16)
    val fires = FloatArray(16)
    val waves = FloatArray(16)

    /** Середина и размер зубов, 1 — есть. */
    val teeth = FloatArray(16)
    val shake = FloatArray(4)
    val flush = FloatArray(4)
    val soot = FloatArray(4)

    // зубы и дым одного лица
    val turn = FloatArray(9)
    val cell = FloatArray(3)
    val fire = FloatArray(4)
    val blush = FloatArray(4)

    /** Насколько у корней рогов вздут лоб и сколько там складок. */
    val roots = FloatArray(2)

    // рога одного лица: [horns]
    val hornFire = FloatArray(4)
    val hornHeat = FloatArray(4)

    /** Угол, на который раскрыта челюсть. */
    var jaw = 0.0
        private set

    fun fill(f: RageFace, mood: RageMood, order: Array<RageFace>, count: Int) {
        val m = f.mime
        place.put(f.x, f.y, f.size, f.chin - f.lipLow)
        axis.put(f.axisX, f.axisY, f.lipLeft, f.lipRight)
        lips.put(f.lipUp, f.lipLow, f.cornerLeft, f.cornerRight)
        mouth.put(m.width, m.up, m.low, m.round)
        roll.put(m.rollUp, m.rollLow, m.corners, 0.0)
        cheeks.put(m.puffLeft, m.puffRight, m.jaw, m.chin)
        nose.put(f.noseX, f.noseY, m.flare, m.wrinkles)
        eyes.put(f.eyeX[0], f.eyeY[0], f.eyeX[1], f.eyeY[1])
        eyeHeight.put(f.eyeUp[0], f.eyeDown[0], f.eyeUp[1], f.eyeDown[1])
        for (e in 0..1) {
            eyeWidth[e] = f.eyeWidth[e].toFloat()
            drop[e] = f.browDrop[e].toFloat()
        }
        head.put(f.middleX, f.middleY, m.growX, m.growY)
        this.mood.put(m.brow, mood.innocent, m.squint, mood.blink)
        stir.put(m.shiftX, m.shiftY, m.turn, 0.0)
        others.fill(0f)
        var n = 0
        for (i in 0 until count) {
            val other = order[i]
            if (other !== f) others.put(other.areaX, other.areaY, other.size * other.shown, 1.0, at = n++ * 4)
        }
    }

    /** @param amount насколько виден самый видный. @param short короткая сторона кадра. */
    fun fill(mood: RageMood, all: Array<RageFace>, amount: Double, short: Int) {
        for (group in listed) group.fill(0f)
        for (f in all) if (f.isSeen) fill(f, mood)
        val t = mood.t
        val shift = mood.shake * short * amount
        shake.put(shift * sin(t * 113), shift * sin(t * 89 + 1), 1 + shift * 3.2 / short + mood.zoom * amount, .006 * mood.fire * amount)
        flush.put(mood.column, mood.blood, mood.beat, mood.throat)
        soot.put(mood.soot, mood.fallen, t, mood.fire)
        if (!mood.hasHorns) return
        roots[0] = RageHorns.bulge(t).toFloat()
        roots[1] = RageHorns.folds(t).toFloat()
    }

    private val listed = arrayOf(faces, axes, mouths, looks, fires, waves, teeth)

    private fun fill(f: RageFace, mood: RageMood) {
        val o = f.slot * 4
        val m = f.mime
        val s = f.size
        faces.put(f.x, f.y, s, f.shown, at = o)
        axes.put(f.axisX, f.axisY, f.eyeWidth[0], f.eyeWidth[1], at = o)
        mouths.put(m.cave, m.low - m.up, m.low, .558 * (f.lipLeft + f.lipRight), at = o)
        looks.put(f.eyeX[0], f.eyeY[0], f.eyeX[1], f.eyeY[1], at = o)
        val hot = mix(m.up, m.low, .6)
        val x = f.screenX(0.0, hot)
        val y = f.screenY(0.0, hot)
        fires.put(x + f.forwardX * .25 * s, y + .06 * s, f.height(FaceMesh.LIP_BOTTOM) / s + .22, mood.flame * .40 * f.shown, at = o)
        val since = mood.t - RageTimeline.ROAR
        waves.put(x, y, max(since, 0.0) * s * 4.2, if (since > 0 && since < 1.4) .055 * s * exp(-since * 5.5) * f.shown else 0.0, at = o)
    }

    /** Чем освещены клубы лица: огонь изо рта и красная кожа. */
    fun light(f: RageFace, mood: RageMood) {
        val s = f.size
        val hot = mix(f.mime.up, f.mime.low, .6)
        val z = f.height(FaceMesh.LIP_BOTTOM) / s
        fire.put(f.screenX(0.0, hot) + f.forwardX * .3 * s, f.screenY(0.0, hot) + .05 * s, z + .30, mood.flame * .75)
        val red = .030 * mood.blood * smooth(.6, 1.1, mood.t)
        blush.put(f.screenX(f.noseX, f.noseY - .05), f.screenY(f.noseX, f.noseY - .05), 0.0, red)
    }

    /** Огонь — тот же, что светит на всё вокруг, только в высотах лица. */
    fun horns(f: RageFace, mood: RageMood) {
        val o = f.slot * 4
        hornFire.put(fires[o] / f.size, fires[o + 1] / f.size, fires[o + 2].toDouble(), fires[o + 3].toDouble())
        hornHeat.put(RageHorns.front(mood.t), RageHorns.heat(mood.t, mood.fire), mood.t, mood.blood * smooth(.6, 1.1, mood.t))
    }

    /** Зубы лица: куда повёрнуты, насколько раскрыты, где на картинке и где на экране. @param part доля стороны картинки на одно лицо. */
    fun bite(f: RageFace, part: Double) {
        val m = f.mime
        val wide = (f.lipLeft + f.lipRight) * m.width * 1.04
        val half = max(m.low - m.up, 0.0) / 2 / wide
        jaw = clamp((half - .17) / .52, 0.0, .8)
        val x = (f.lipRight - f.lipLeft) * m.width / 2
        val y = (m.up + m.low) / 2 + .004 + m.shiftY
        teeth.put(f.screenX(x, y), f.screenY(x, y), wide * f.size, 1.0, at = f.slot * 4)
        val yaw = f.yaw * .8
        val pitch = f.pitch * .4
        val cy = cos(yaw)
        val sy = sin(yaw)
        val cx = cos(pitch)
        val sx = sin(pitch)
        column(0, cy, sx * sy, -cx * sy, f)
        column(1, 0.0, cx, sx, f)
        column(2, sy, -sx * cy, cx * cy, f)
        val isAlone = part == 1.0
        cell[0] = if (isAlone) 0f else (f.slot and 1) - .5f
        cell[1] = if (isAlone) 0f else (f.slot shr 1) - .5f
        cell[2] = part.toFloat()
    }

    /** Наклон головы вбок поворачивает и зубы; на картинке y вверх. */
    private fun column(i: Int, x: Double, y: Double, z: Double, f: RageFace) {
        turn[i * 3] = (f.axisX * x + f.axisY * y).toFloat()
        turn[i * 3 + 1] = (-f.axisY * x + f.axisX * y).toFloat()
        turn[i * 3 + 2] = z.toFloat()
    }
}
