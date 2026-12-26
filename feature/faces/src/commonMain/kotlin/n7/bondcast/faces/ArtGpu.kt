package n7.bondcast.faces

/**
 * Видеочип глазами эффекта: здесь проходы, а не вызовы GL или Metal. Порядок проходов — в эффекте ([SceneArt]), платформа только исполняет.
 * Android — `GlArtGpu`.
 *
 * Свой у каждого эффекта и живёт вместе с ним: всё созданное отпускает [release]. Зовут с одного потока — того, что рисует кадр.
 *
 * **Строки снизу вверх**, как в GL: нулевая строка любой картинки — нижняя, вырез отсчитан от левого нижнего угла, `uv` (0, 0) — там же.
 * Где у платформы наоборот, переворот делают вершинные шейдеры и приём кадра камеры, а не этот интерфейс и не тексты шейдеров.
 *
 * **Сборка** идёт вне кадра, по части за кадр камеры: [start], [program], [texture], [picture], [target], [numbers], вершины — всё внутри [portion].
 *
 * **Кадр**: [begin], потом проходы, потом [end]. Проход — это [open], за ним сколько угодно пар [use] и рисования; кончается он следующим
 * [open], [clear], [buildMipmaps] или [end]. Рисовать без [open] нельзя. Картинку, открытую сейчас, программа не читает, а законченную
 * читает уже следующий проход того же кадра.
 */
internal interface ArtGpu {

    /** Для журнала. */
    val name: String

    /** Умеет ли собирать программы в стороне. true — отдаём сразу все и ждём [ArtProgram.isReady]; false — ждём каждую на месте. */
    val buildsAside: Boolean

    // ---------- сборка

    /** Самое первое. @throws IllegalStateException чип не рисует в половинной точности со смешиванием: эффекта не будет. */
    fun start()

    /**
     * Обёртка части сборки: сюда — проверка ошибок чипа, а где нужно, свой буфер команд и пул объектов.
     *
     * @param work вернёт false, если делать уже нечего. @return то же. @throws Throwable часть не вышла: эффект отпустит всё и сломан.
     */
    fun portion(work: () -> Boolean): Boolean

    /** Ничего не собирает, только запоминает: собирает [ArtProgram.submit]. */
    fun program(spec: ProgramSpec): ArtProgram

    /**
     * Картинка, в которую рисуют и из которой потом читают. Новая — в нулях. Выборка линейная.
     *
     * @param formats по одному на выход шейдера, все одного размера.
     * @param isMipmapped с уменьшенными копиями до 1×1 и плавным переходом между ними; наполняет их [buildMipmaps].
     * @param hasDepth есть глубина, см. [ArtDepth]. Живёт она один проход: в начале каждого — самая дальняя, что бы ни сказал [ArtStart], а
     * после него не нужна. Прочесть её нельзя.
     * @param isRepeated за краем — повтор, а не крайняя точка.
     * @param isSmooth края треугольников сглажены: четыре пробы на точку, сводятся в одну в конце прохода. Начинать проход только с нуля.
     */
    fun target(
        name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean = false, hasDepth: Boolean = false,
        isRepeated: Boolean = false, isSmooth: Boolean = false,
    ): ArtTarget

    /**
     * Неизменная квадратная картинка [ArtFormat.HALF]: шум. Выборка линейная и между копиями тоже, за краем — повтор.
     *
     * @param levels копии от полной [side]×[side] до 1×1, по четыре числа на точку, строки подряд. Числа обычной точности: в половинную
     * переводит платформа.
     */
    fun texture(side: Int, levels: List<FloatArray>): ArtTexture

    /**
     * Таблица, которую эффект посчитал сам: неизменная [ArtFormat.HALF] без уменьшенных копий. Выборка линейная, за краем — крайняя точка.
     *
     * @param points по четыре числа на точку, строки подряд, первая — нижняя. Точность — как у [texture].
     */
    fun table(name: String, width: Int, height: Int, points: FloatArray): ArtTexture

    /**
     * Готовая неизменная картинка [ArtFormat.BYTES], например из [ReadyPicture]. Выборка линейная и между копиями тоже, за краем — крайняя точка.
     *
     * @param pixels по четыре числа на точку, строки подряд, первая — нижняя.
     * @param levels сколько всего копий, считая полную: остальные уменьшает платформа.
     */
    fun picture(name: String, width: Int, height: Int, pixels: ByteArray, levels: Int = 1): ArtTexture

    /** Номера вершин, по три на треугольник, каждый меньше 65536: один раз и навсегда. */
    fun numbers(triangles: ShortArray): ArtNumbers

    /** Полоски из четырёх вершин, по одной на запись [stream]: углы шейдер берёт из номера вершины. */
    fun strips(stream: VertexStream): ArtVertices

    /** Треугольники: три записи [stream] подряд или, если даны [numbers], по номерам — тогда рисуются всегда все. */
    fun triangles(stream: VertexStream, numbers: ArtNumbers? = null): ArtVertices

    /** Неизменные треугольники по номерам: [stream] уже наполнен и в видеопамять уходит один раз, сейчас. Менять его потом нельзя. */
    fun mesh(stream: VertexStream, numbers: ArtNumbers): ArtVertices

    /** Одну картинку раньше остальных: кадр сменил размер. Рисованный с ней кадр мог ещё не закончиться. */
    fun release(target: ArtTarget)

    /** Всё созданное, даже недособранное. Можно звать и второй раз. */
    fun release()

    // ---------- кадр

    /** Перед первым проходом: чужое состояние сбросить. */
    fun begin()

    /** После последнего прохода и после ошибки посреди кадра тоже: вернуть состояние хозяину. Ждать чип здесь не нужно, это дело [ShowGpu.end]. */
    fun end()

    /** Начать проход во всю [surface], без выреза. [ArtStart] задан сразу: в Metal это свойство прохода, а не команда. Нарисованное сохраняется. */
    fun open(surface: ArtSurface, start: ArtStart)

    /** Нули в вырезе, остальное цело. Отдельная операция, вне прохода: в Metal начало прохода вырез не замечает. @param cut см. [drawFull]. */
    fun clear(target: ArtTarget, cut: IntArray)

    /**
     * Программа для следующих рисований вместе с её смешиванием. Числа ей задают после этого.
     *
     * @param share доля нового цвета, только для [ArtBlend.MIX].
     */
    fun use(program: ArtProgram, share: Float = 1f)

    /**
     * Три вершины без данных: треугольник больше экрана.
     *
     * @param cut слева, снизу, ширина, высота в точках открытой картинки; всегда непустой и внутри неё. null — вся. Действует на одно
     * рисование. Массив один на все вызовы: прочитать сразу.
     */
    fun drawFull(cut: IntArray? = null)

    /**
     * Рисует то, что в потоке сейчас: числа забирает при каждом вызове. За кадр один и тот же поток наполняют и рисуют несколько раз, по
     * разу на лицо, поэтому прошлую порцию затирать нельзя — чип её ещё не прочёл. Пустой поток — ничего.
     */
    fun draw(vertices: ArtVertices)

    /** Уменьшенные копии из только что нарисованного, у каждого выхода. */
    fun buildMipmaps(target: ArtTarget)
}

/**
 * Программа и её числа. Собирается в два приёма: [submit] отдаёт, [finish] забирает.
 *
 * Числа помнит сама, и между кадрами тоже; рисование берёт те, что заданы к этому мигу, а поменять их потом можно не трогая уже
 * нарисованного. Картинки — не помнит: задать после каждого [ArtGpu.use].
 *
 * Имена — из текстов шейдеров. Нужны они могут быть вершинному шейдеру, основному или обоим. Незнакомое имя молча пропустить:
 * в простом виде часть чисел не нужна, и сборщик их выбросил.
 */
internal interface ArtProgram {

    fun submit()

    /** Собралась или сломалась. Спрашивают, только если [ArtGpu.buildsAside]. */
    val isReady: Boolean

    /** @throws IllegalStateException не собралась. */
    fun finish()

    fun set(name: String, value: Int)
    fun set(name: String, value: Float)

    /** `vec2`. */
    fun set(name: String, x: Float, y: Float)

    /** `vec3`. */
    fun set(name: String, x: Float, y: Float, z: Float)

    /** `vec4`. */
    fun set(name: String, x: Float, y: Float, z: Float, w: Float)

    /** `int[]`. Числа подряд; если в блоке Metal каждое занимает 16 байт, раздвигает платформа. */
    fun set(name: String, values: IntArray)

    /** `vec2` или `vec2[]`, по два числа подряд. Про 16 байт — то же. */
    fun set2(name: String, values: FloatArray)

    /** `vec3` или `vec3[]`, по три числа подряд. Про 16 байт — то же. */
    fun set3(name: String, values: FloatArray)

    /** `vec4` или `vec4[]`, по четыре числа подряд. */
    fun set4(name: String, values: FloatArray)

    fun set(name: String, texture: ArtTexture)
}

/**
 * Всё, что о программе надо знать до её сборки: в Metal формат цели, смешивание и вид вершин — часть собранного.
 *
 * Картинок у программы не больше 16, обе части вместе: столько обещают и OpenGL ES 3.0, и Metal.
 *
 * @param kit чья программа. По нему, [name] и [isLight] платформа со своими текстами находит перевод.
 * @param header начало обоих текстов: версия GLSL, точность и у кого что ещё.
 * @param into форматы открытой картинки, в том же порядке.
 * @param vertices сколько чисел в каждом атрибуте вершины, номер атрибута — `location`; числа лежат подряд, без пропусков. Пусто — вершин нет.
 * @param isCopied атрибуты одни на всю полоску ([ArtGpu.strips]), а не свои у каждой вершины.
 * @param isOneSided рисует только треугольники, которые на экране идут по часовой стрелке. Экран — где строка 0 внизу; в Metal из-за
 * переворота в вершинах те же треугольники идут против часовой.
 * @param isSmooth рисует в сглаженную картинку, см. [ArtGpu.target].
 */
internal class ProgramSpec(
    val kit: ArtKit,
    val name: String,
    val isLight: Boolean,
    val header: String,
    val vertex: String,
    val fragment: String,
    val into: List<ArtFormat>,
    val blend: ArtBlend = ArtBlend.NONE,
    val vertices: List<Int> = emptyList(),
    val isCopied: Boolean = false,
    val depth: ArtDepth = ArtDepth.NONE,
    val isOneSided: Boolean = false,
    val isSmooth: Boolean = false,
)

/** Чьи программы: у каждого эффекта свои, имена между ними повторяются. */
internal enum class ArtKit { VOMIT, HOLE, GUM, MIDAS, CRAZY, RAGE, CRY, TIPSY }

internal enum class ArtFormat {
    /** RGBA по байту, без sRGB. */
    BYTES,

    /** RGBA половинной точности. */
    HALF,

    /** Какой у кадра эфира: знает платформа. */
    OUTPUT,
}

/** Как новый цвет s ложится на прежний d. */
internal enum class ArtBlend {
    /** s. */
    NONE,

    /** s + d. */
    ADD,

    /** max(s, d) по каждому числу. */
    MAX,

    /** s·доля + d·(1 − доля), и у прозрачности тоже. */
    MIX,

    /** s·s.a + d·(1 − s.a); прозрачность остаётся прежней. */
    OVER,

    /** s + d·(1 − s.a): краска уже умножена на свою прозрачность. Прозрачность остаётся прежней. */
    LAYER,

    /** s + d·(1 − s.a), и у прозрачности тоже: краска, уже умноженная на свою прозрачность, копится в картинке, начатой с нуля. */
    PAINT,

    /** s + d·(1 − s) по каждому цвету: свет, и чем ярче было, тем меньше прибавит. Прозрачность остаётся прежней. */
    GLOW,
}

/** Что программа делает с глубиной открытой картинки. В Metal это часть собранного, поэтому наличие глубины знает и тот, кому она не нужна. */
internal enum class ArtDepth {
    /** У картинки её нет. */
    NONE,

    /** Есть, но программа рисует поверх всего и глубину не меняет. */
    SKIPPED,

    /** Рисует только то, что ближе уже нарисованного: ближе — у кого меньше `gl_Position.z`, она от −1 до 1, как в GL. */
    NEAREST,
}

/** Что в картинке к началу прохода. */
internal sealed class ArtStart {

    /** Прежнее нужно. */
    data object Keep : ArtStart()

    /** Закроем целиком: прежнее можно не читать, а если не закрыли — там мусор. */
    data object Overwrite : ArtStart()

    /** @param color четыре числа, одни на все выходы. Эффект меняет их между кадрами: прочитать при открытии. */
    class Clear(val color: FloatArray = FloatArray(4)) : ArtStart()
}

/** Картинка, из которой читает шейдер. Что внутри, знает платформа. */
internal interface ArtTexture

/** То, во что рисуют: [ArtTarget] или кадр эфира. */
internal interface ArtSurface {
    val width: Int
    val height: Int
}

/** Своя картинка. @see ArtGpu.target */
internal interface ArtTarget : ArtSurface {
    val texture: ArtTexture

    /** Второй выход шейдера; есть, только если форматов два. */
    val second: ArtTexture
}

internal interface ArtVertices

internal interface ArtNumbers

/**
 * Кадр камеры и куда его рисовать.
 *
 * Эффекту [picture] достаётся своей копией ([FrameSlots.picture]): RGB, размера [output], стоит прямо, выборка линейная, за краем —
 * крайняя точка.
 *
 * @param output весь кадр эфира вместе с эффектом.
 * @param timeNs часы камеры.
 */
internal class ArtFrame(val picture: ArtTexture, val output: ArtSurface, val timeNs: Long) {
    val width: Int get() = output.width
    val height: Int get() = output.height
}
