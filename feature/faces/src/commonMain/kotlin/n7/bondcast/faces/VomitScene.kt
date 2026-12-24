package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Размеры промежуточных картинок. */
internal class VomitSizes(val width: Int, val height: Int, isLight: Boolean) {
    /** Пикселей кадра в точке поля жидкости. */
    val cell = if (isLight) 3 else 2
    val fieldWidth = max(1, (width / cell.toDouble()).roundToInt())
    val fieldHeight = max(1, (height / cell.toDouble()).roundToInt())

    /** Размытая высота: для теней. */
    val blurWidth = max(1, (width / BLUR.toDouble()).roundToInt())
    val blurHeight = max(1, (height / BLUR.toDouble()).roundToInt())

    /** Маленькая камера: для отражений и света. */
    val roomWidth = max(1, (ROOM * width / max(width, height)).roundToInt())
    val roomHeight = max(1, (ROOM * height / max(width, height)).roundToInt())

    companion object {
        const val BLUR = 8
        private const val ROOM = 256.0
    }
}

/**
 * Расчёт рвоты: слежение за лицами, движение жидкости и числа для видеочипа. Видеочипа не касается, поэтому один на обе платформы.
 * Перенесён из lab/faces/shader/vomit.js и сверен с ним тестом; менять вид — сначала там.
 *
 * Память просит один раз, на кадрах — ничего.
 */
internal class VomitScene(isStriped: Boolean, private val isLight: Boolean) {

    val faces = Array(FACES) { VomitFace(it) }
    val liquid = VomitLiquid(isStriped, VomitSizes(1, 1, isLight).cell.toDouble())
    val mouth = VomitMouth(VomitSizes(1, 1, isLight).cell.toDouble())
    val film = VomitFilm(isStriped)
    val boxes = VomitBoxes()
    val uniforms = VomitUniforms()

    var sizes = VomitSizes(1, 1, isLight)
        private set

    /** Самое крупное лицо. */
    var biggest = 1.0
        private set

    /** На сколько сменить свет на лицах в этом кадре: 1 — сразу. */
    var lightShare = 1.0
        private set

    /** Место занял другой человек: его плитку плёнки стереть. Читает и сбрасывает тот, кто рисует. */
    val isTileStale = BooleanArray(FACES)

    private val spray = VomitSpray(isStriped)
    private val stream = VomitStream(spray, isStriped, isLight)
    private val chin = VomitChin(spray, isStriped)
    private val taken = BooleanArray(FACES)

    /** Докуда дошёл расчёт. */
    private var stepped = 0.0
    private var isLit = false
    private var isCrowd = false

    /** Прежнее всё забудется: жидкость посчитана в пикселях старого кадра. */
    fun resize(width: Int, height: Int) {
        sizes = VomitSizes(width, height, isLight)
        restart()
    }

    fun restart() {
        faces.forEach { it.forget() }
        spray.clear()
        stepped = 0.0
        isLit = false
        isCrowd = false
        isTileStale.fill(true)
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        val frame = clamp(dt, .001, .1)
        track(seen, t, max(dt, .001))
        for (f in faces) if (f.isUsed) f.place(JAW * VomitTimeline.jaw(t) * f.shown)
        // шаги одинаковые; что в кадр не влезло, пропускаем, а не копим
        var steps = max(0, floor((t - stepped) / STEP + 1e-4).toInt())
        if (steps > MAX_STEPS) {
            stepped += (steps - MAX_STEPS) * STEP
            steps = MAX_STEPS
        }
        repeat(steps) {
            stepped += STEP
            step(stepped, clamp((stepped - t + frame) / frame, 0.0, 1.0))
        }
        liquid.build(faces, spray, t, clamp(t - stepped, 0.0, STEP))
        mouth.build(faces, t)
        boxes.build(faces, sizes.width, sizes.height)
        film.build(faces, t)
        uniforms.fill(faces, t, sizes.width, sizes.height)
        lightShare = if (isLit) 1 - exp(-frame * 4) else 1.0
        isLit = uniforms.count > 0
    }

    // ---------- лица

    private fun track(seen: List<ArtFace>, t: Double, dt: Double) {
        taken.fill(false)
        for (i in seen.indices) {
            val f = known(seen[i].id) ?: continue
            taken[f.slot] = true
            f.update(seen[i].id, seen[i].mesh, dt, isSudden = false)
        }
        for (i in seen.indices) {
            if (known(seen[i].id) != null) continue
            val f = place(seen[i].mesh) ?: continue
            taken[f.slot] = true
            f.update(seen[i].id, seen[i].mesh, dt, isSudden = t > SUDDEN_S)
        }
        var count = 0
        biggest = 1.0
        for (f in faces) {
            if (!f.isUsed) continue
            if (!taken[f.slot]) f.hold(dt)
            if (f.lost > FORGET_S) {
                free(f)
                continue
            }
            if (f.shown > 0) count++
            biggest = max(biggest, f.size)
        }
        // лишние пряди посреди показа не добавляем
        isCrowd = isCrowd || count > 1
    }

    private fun known(id: Int): VomitFace? {
        for (f in faces) if (f.isUsed && f.id == id) return f
        return null
    }

    /** Место новому номеру: то же лицо, если нашлось рядом с потерянным; пустое; занятое тем, кого уже не видно. */
    private fun place(mesh: FloatArray): VomitFace? {
        var best: VomitFace? = null
        var nearest = SAME_FACE
        for (f in faces) {
            if (!f.isUsed || taken[f.slot]) continue
            val distance = f.distanceTo(mesh)
            if (distance >= nearest) continue
            nearest = distance
            best = f
        }
        if (best != null) return best
        for (f in faces) if (!f.isUsed) return f
        for (f in faces) if (!taken[f.slot] && f.shown == 0.0 && f.lost > (best?.lost ?: 0.0)) best = f
        return best?.also(::free)
    }

    private fun free(f: VomitFace) {
        f.forget()
        spray.forget(f.slot)
        isTileStale[f.slot] = true
    }

    // ---------- шаг

    /** @param part какая часть видеокадра уже прошла. */
    private fun step(t: Double, part: Double) {
        val bottom = sizes.height.toDouble()
        for (f in faces) {
            if (!f.isUsed) continue
            // без лица новая жидкость висела бы в воздухе; прядь потом начнётся заново, а не дотянется к старой
            if (f.lost > EMIT_S) f.run.fill(0) else if (t < VomitTimeline.DRY) stream.emit(f, t, part, isCrowd)
            stream.step(f, t, STEP, bottom)
            if (!f.isChinReady) chin.prepare(f, t)
            if (f.shown > 0) chin.step(f, t, STEP)
        }
        spray.step(faces, STEP, bottom)
    }

    companion object {
        /** Лиц сразу; столько же плиток плёнки. */
        const val FACES = 4
        const val STEP = 1.0 / 60

        /** Насколько опускается нижняя губа, в высотах лица. */
        const val JAW = .078

        /** Хватает на 10 к/с: в темноте камера сама опускается до 15, а пропущенный шаг — это поперечный шов на струе. */
        private const val MAX_STEPS = 6

        /** Лицо ближе стольких высот к потерянному — то же самое. */
        private const val SAME_FACE = 1.3
        private const val EMIT_S = .1

        /** К этому времени улетели и последние капли пропавшего лица. */
        private const val FORGET_S = 1.6

        /** До этого рот ещё закрыт, и раскрывать его плавно незачем. */
        private const val SUDDEN_S = .1
    }
}
