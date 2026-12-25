package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Клочья после хлопка. Полёт — формулой: любой кадр считается без прошлого. Первые летят прямо в камеру. */
internal class GumShreds(private val perFace: Int, faces: Int) {

    val stream = VertexStream(perFace * faces, 4, 4, 4)
    private var width = 1.0
    private var height = 1.0

    fun resize(width: Int, height: Int) {
        this.width = width.toDouble()
        this.height = height.toDouble()
    }

    /** @param show [GumScene.show]. */
    fun build(faces: Array<GumFace>, t: Double, show: Int) {
        stream.count = 0
        val passed = t - GumTimeline.POP
        if (passed < 0 || passed > LIFE_S) return
        for (f in faces) if (f.isPopped) for (i in 0 until perFace) add(f.popped, f.slot, i, passed, 101 + f.slot * 13 + show * 31)
    }

    private fun add(b: GumBall, slot: Int, i: Int, passed: Double, seed: Int) {
        val isNear = i < NEAR
        val a = passed - random(i, 2, seed) * .045
        if (a <= 0) return
        // откуда на пузыре
        val angle = random(i, 0, seed) * 6.2832
        val away = if (isNear) random(i, 1, seed) * .34 else .25 + random(i, 1, seed) * .75
        val dx = cos(angle) * away
        val dy = sin(angle) * away
        val dz = sqrt(max(1 - away * away, 0.0))
        // куда долетел: воздух тормозит, тяжесть тянет
        val size = b.size
        val drag = if (isNear) 1.2 else 5.5 + 3 * random(i, 3, seed)
        val speed = size * if (isNear) .9 + 1.1 * random(i, 4, seed) else 3.2 + 5.2 * random(i, 4, seed)
        val slow = exp(-drag * a)
        val run = (1 - slow) / drag
        val fall = size * 13 * (a / drag - run / drag) * if (isNear) .12 else 1.0
        val x = b.centerX + dx * b.seenRadius + dx * speed * run
        val y = b.centerY + dy * b.seenRadius + (dy * speed - size * .35) * run + fall
        val z = b.radius * (1 + dz) + (if (isNear) size * (4.2 + 4 * random(i, 5, seed)) else dz * speed * .35) * run
        val near = 1 / (1 - z / (size * GumBall.LENS))
        if (near < 0 || near > 9) return

        val screenX = b.x + (x - b.x) * near
        val screenY = b.y + (y - b.y) * near
        val radius = size * near *
            if (isNear) .040 + .040 * random(i, 6, seed) else .012 + .046 * random(i, 6, seed) * random(i, 6, seed)
        val shown = (1 - smooth(6.8, 9.0, near)) * if (isNear) 1.0 else 1 - smooth(.75, 1.2, a)
        if (shown <= 0 || screenX < -radius * 3 || screenX > width + radius * 3 || screenY < -radius * 3 || screenY > height + radius * 3) return
        val rush = if (isNear) near * near * 1.6 else 0.0
        val speedX = dx * speed * slow * near + (x - b.x) * rush
        val speedY = (dy * speed * slow + size * (if (isNear) 1.5 else 13.0) * run) * near + (y - b.y) * rush

        val o = stream.next()
        val d = stream.data
        d[o] = screenX
        d[o + 1] = screenY
        d[o + 2] = radius
        d[o + 3] = clamp((near - 1.6) * size * .012, 0.0, size * .08)
        d[o + 4] = random(i, 7, seed) * 6 + a * (random(i, 8, seed) - .5) * 26
        d[o + 5] = random(i, 9, seed) * 6 + a * (random(i, 10, seed) - .5) * 26
        d[o + 6] = random(i, 11, seed) * 6 + a * (random(i, 12, seed) - .5) * 14
        d[o + 7] = random(i, 13, seed) * 9 + i
        d[o + 8] = speedX * .010
        d[o + 9] = speedY * .010
        d[o + 10] = shown
        d[o + 11] = slot.toDouble()
    }

    private fun random(i: Int, what: Int, seed: Int): Double = hash(i * 17 + what, seed)

    private companion object {
        const val LIFE_S = 1.3
        const val NEAR = 12
    }
}
