package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Где дыра: прилетает издалека на ту сторону от головы, где больше места, и у рта упирается, прежде чем её проглотят. */
internal class HolePath {

    var x = 0.0
        private set
    var y = 0.0
        private set

    /** Пикселей в единице массы; радиус тени — 5,2 массы. */
    var mass = 1.0
        private set

    /** 0..1: мало места, дыра закроет край головы. */
    var tight = 0.0
        private set

    /** Пикселей до головы или края кадра: линза шире показала бы голову с другой стороны дыры. */
    var space = 0.0
        private set

    /** Справа от головы — 1, слева — −1; выбираем один раз. */
    var side = 1
        private set

    // голова, сглаженная: дыра тяжёлая и за кивками не поспевает
    private var isKnown = false
    private var headY = 0.0
    private var size = 0.0
    private var left = 0.0
    private var right = 0.0

    fun restart() {
        isKnown = false
    }

    fun follow(f: HoleFace, t: Double, dt: Double, width: Int, height: Int) {
        smoothHead(f, dt, width)
        val least = min(width, height).toDouble()
        val edge = if (side > 0) right else left
        val wall = if (side > 0) width.toDouble() else 0.0
        val room = abs(wall - edge)
        tight = 1 - smooth(.35, .75, room / size)
        // вблизи тень — около трети лица, в тесном кадре меньше
        val massNear = clamp(min(size * .040, (room + .10 * size) / 25), least * mix(.0125, .0200, tight), least * .025)
        val massFar = massNear * .48
        val radius = 13 * massNear

        var nearX = edge + side * (.10 * size + radius)
        var nearY = headY + size * mix(.02, -.13, tight)
        // в тесном кадре часть диска уходит за край
        val keep = radius * mix(.62, .92, smooth(1.2, 2.0, room / radius))
        nearX = if (side > 0) min(nearX, width - keep) else max(nearX, keep)
        nearY = clamp(nearY, radius * 1.1, height - radius * 1.4)
        var farX = edge + side * max(.34 * size, room * .62)
        farX = if (side > 0) min(farX, width - least * .17) else max(farX, least * .17)
        val farY = clamp(headY - size * mix(.62, .56, tight), least * .20, height * .7)

        // перспектива: вблизи растёт быстрее
        mass = 1 / mix(1 / massFar, 1 / massNear, HoleTimeline.near(t))
        val way = (mass - massFar) / (massNear - massFar)
        val arc = sin(PI * way)
        x = mix(farX, nearX, way) + side * arc * size * .07 + sin(t * 2.1) * size * .006
        y = mix(farY, nearY, way) - arc * size * .05 + sin(t * 2.9 + 1) * size * .008
        space = min(abs(x - edge), abs(wall - x))
        struggle(f, t)
    }

    private fun smoothHead(f: HoleFace, dt: Double, width: Int) {
        var l = Double.MAX_VALUE
        var r = -Double.MAX_VALUE
        for (i in FaceMesh.OVAL) {
            l = min(l, f.landmarks[i * 3])
            r = max(r, f.landmarks[i * 3])
        }
        if (!isKnown) {
            isKnown = true
            headY = f.headY
            size = f.size
            left = l
            right = r
            side = if (width - r > l) 1 else -1
        }
        val k = 1 - exp(-dt * 5)
        headY += (f.headY - headY) * k
        size += (f.size - size) * k
        left += (l - left) * k
        right += (r - right) * k
    }

    /** Почуяла рот: дёргается прочь. */
    private fun struggle(f: HoleFace, t: Double) {
        val tug = bump(t, 2.80, 2.96, 3.0, 3.14)
        val dx = x - f.x
        val dy = y - f.y
        val d = length(dx, dy).orOne()
        x += dx / d * size * .055 * tug + tug * sin(t * 60) * size * .004
        y += dy / d * size * .055 * tug
    }
}
