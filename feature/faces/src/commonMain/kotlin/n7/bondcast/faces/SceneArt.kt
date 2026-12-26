package n7.bondcast.faces

import n7.bondcast.logging.Log
import kotlin.math.min

/** У вида с теми же программами набор тот же. */
internal val FaceLook.kit: ArtKit
    get() = when (this) {
        FaceLook.VOMIT, FaceLook.RAINBOW -> ArtKit.VOMIT
        FaceLook.HOLE -> ArtKit.HOLE
        FaceLook.GUM -> ArtKit.GUM
        FaceLook.MIDAS -> ArtKit.MIDAS
        FaceLook.CRAZY -> ArtKit.CRAZY
        FaceLook.RAGE -> ArtKit.RAGE
        FaceLook.CRY -> ArtKit.CRY
        FaceLook.TIPSY -> ArtKit.TIPSY
    }

/** @param gpu свой, не общий с другими эффектами: [FaceArt.release] отпустит в нём всё */
internal fun faceArt(variant: ArtVariant, gpu: ArtGpu): FaceArt = when (variant.look.kit) {
    ArtKit.VOMIT -> VomitArt(variant.look, variant.isLight, gpu)
    ArtKit.HOLE -> HoleArt(variant.isLight, gpu)
    ArtKit.GUM -> GumArt(variant.isLight, gpu)
    ArtKit.MIDAS -> MidasArt(variant.isLight, gpu)
    ArtKit.CRAZY -> CrazyArt(variant.isLight, gpu)
    ArtKit.RAGE -> RageArt(variant, gpu)
    ArtKit.CRY -> CryArt(variant.isLight, gpu)
    ArtKit.TIPSY -> TipsyArt(variant.isLight, gpu)
}

/** Показ, нарисованный видеочипом: сборка по частям, часы и ошибки. Эффекту остаётся сказать, что собрать, и нарисовать кадр. */
internal abstract class SceneArt(protected val gpu: ArtGpu, programs: ArtPrograms) : FaceArt {

    final override var isBroken: Boolean = false
        private set

    private val programs = programs.all.associateWith(gpu::program)

    /** [NoiseTile]. */
    protected lateinit var noise: ArtTexture
        private set

    /** Кадр, под который собрали. */
    protected var width: Int = 0
        private set
    protected var height: Int = 0
        private set

    private val sizedTargets = ArrayList<ArtTarget>()
    private val steady = iterator {
        gpu.start()
        val built = this@SceneArt.programs.values
        val isAside = gpu.buildsAside
        for ((i, program) in built.withIndex()) {
            program.submit()
            if (!isAside) program.finish()
            // в стороне — отдать недолго, можно и по две
            if (!isAside || i % 2 == 1) yield(Unit)
        }
        val tile = NoiseTile()
        while (!tile.fill(NOISE_ROWS)) yield(Unit)
        // половинная точность, а не байты: растянутый шум на байтах идёт ступенями
        noise = gpu.texture(NoiseTile.SIDE, tile.levels())
        yield(Unit)
        prepareSteady()
        if (isAside) {
            yield(Unit)
            for (program in built) {
                while (!program.isReady) yield(Unit)
                program.finish()
            }
        }
    }
    /** Начало прохода с нуля. */
    protected val nothing: ArtStart = ArtStart.Clear()

    private var sized = emptyList<Unit>().iterator()
    private val clipped = IntArray(4)
    private var lastNs = NEVER

    protected fun built(spec: ProgramSpec): ArtProgram = programs.getValue(spec)

    /** Что нужно на весь показ: картинки, вершины, таблицы. Каждый `yield` — следующий кадр камеры: долгое делить, телефон тоже занят эфиром. */
    protected abstract suspend fun SequenceScope<Unit>.prepareSteady()

    /** Что зависит от [width] и [height]; картинки — через [sizedTarget]. Сменился размер — позовут снова. */
    protected abstract suspend fun SequenceScope<Unit>.prepareSized()

    /** Расчёт кадра без видеочипа. @param t секунды от начала показа. @param dt с прошлого кадра, как есть: после паузы камеры бывает большим. */
    protected abstract fun advance(faces: List<ArtFace>, t: Double, dt: Double)

    protected abstract fun paint(frame: ArtFrame, t: Double, dt: Double)

    final override fun prepare(width: Int, height: Int): Boolean {
        if (isBroken) return false
        try {
            if (width != this.width || height != this.height) {
                sizedTargets.forEach(gpu::release)
                sizedTargets.clear()
                this.width = width
                this.height = height
                sized = iterator {
                    prepareSized()
                    yield(Unit)
                }
            }
            return !steady.isWorking() && !sized.isWorking()
        } catch (e: Throwable) {
            // и нехватка памяти: поток общий с камерой
            Log.w(TAG, "эффект не собрался на ${gpu.name}", e)
            isBroken = true
            release()
            return false
        }
    }

    /** Делает следующую часть. */
    private fun Iterator<Unit>.isWorking(): Boolean = gpu.portion { hasNext().also { if (it) next() } }

    protected fun sizedTarget(
        name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean = false, hasDepth: Boolean = false,
        isSmooth: Boolean = false,
    ): ArtTarget = gpu.target(name, width, height, *formats, isMipmapped = isMipmapped, hasDepth = hasDepth, isSmooth = isSmooth).also { sizedTargets += it }

    override fun restart() {
        lastNs = NEVER
    }

    final override fun draw(frame: ArtFrame, faces: List<ArtFace>, passedNs: Long) {
        val t = passedNs / 1e9
        val dt = if (lastNs == NEVER) FIRST_S else (passedNs - lastNs) / 1e9
        lastNs = passedNs
        advance(faces, t, dt)
        gpu.begin()
        try {
            paint(frame, t, dt)
        } finally {
            gpu.end()
        }
    }

    protected fun ArtProgram.setSize() = set("size", width.toFloat(), height.toFloat())

    /** Размер цели округлён, и вырез бывает на точку больше, а то и пустой: GL такое стерпит, а Metal роняет. */
    protected fun drawInside(cut: IntArray, into: ArtSurface) {
        cut.copyInto(clipped)
        clipped[2] = min(cut[2], into.width - cut[0])
        clipped[3] = min(cut[3], into.height - cut[1])
        if (clipped[2] > 0 && clipped[3] > 0) gpu.drawFull(clipped)
    }

    final override fun release() {
        sizedTargets.clear()
        gpu.release()
    }

    private companion object {
        const val TAG = "SceneArt"
        const val NEVER = -1L
        const val FIRST_S = 1.0 / 30

        /** Строк шума за кадр: на телефоне пара миллисекунд. */
        const val NOISE_ROWS = 128
    }
}
