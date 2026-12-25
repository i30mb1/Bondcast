package n7.bondcast.faces

/**
 * Программа для Metal: тексты и места, куда класть числа и картинки. У Metal, в отличие от GL, по имени место не спросить.
 *
 * Строка 0 у всех картинок — нижняя, как в GL: переворот уже в текстах вершин.
 *
 * @param fingerprint отпечаток текстов GLSL, из которых это переведено; сверяет MetalTextsTest
 */
internal class MetalProgram(val vertex: MetalStage, val fragment: MetalStage, val fingerprint: ULong)

/**
 * Вершинная или фрагментная часть. Одинаковые у разных программ и видов — один и тот же объект, собирать его дважды незачем.
 *
 * @param entry имя функции в [text]
 * @param size байт в блоке чисел; 0 — блока нет. Блок свой у каждой части, место — [NUMBERS_BUFFER]
 * @param numbers числа блока по имени uniform
 * @param textures номер картинки по имени uniform
 * @param samplers номер выборки по имени того же uniform
 * @param attributes у вершинной: что она читает из записи [VertexStream] в буфере [VERTEX_BUFFER]: с начала и вплотную; хвост бывает не нужен
 * @param outputs у фрагментной: во сколько картинок рисует сразу
 */
internal class MetalStage(
    val text: String,
    val entry: String,
    val size: Int = 0,
    val numbers: Map<String, MetalNumbers> = emptyMap(),
    val textures: Map<String, Int> = emptyMap(),
    val samplers: Map<String, Int> = emptyMap(),
    val attributes: List<MetalAttribute> = emptyList(),
    val outputs: Int = 1,
) {
    companion object {
        const val NUMBERS_BUFFER = 0
        const val VERTEX_BUFFER = 1
    }
}

/**
 * Место uniform в блоке, в байтах. Числа по 4 байта: Float, а у faces и slot — Int.
 *
 * @param size чисел в одном элементе
 * @param count элементов в массиве
 * @param stride байт от элемента до элемента: у vec3 и int в массиве остаётся пустое место; 0 — не массив
 */
internal class MetalNumbers(val offset: Int, val size: Int, val count: Int = 1, val stride: Int = 0)

/** @param size сколько Float */
internal class MetalAttribute(val name: String, val index: Int, val size: Int)

/** Перевод программы эффекта. */
internal fun ProgramSpec.metal(): MetalProgram = when (kit) {
    ArtKit.VOMIT -> VomitMetalShaders.programs(isLight)
    ArtKit.HOLE -> HoleMetalShaders.programs(isLight)
    ArtKit.GUM -> GumMetalShaders.programs(isLight)
    ArtKit.MIDAS -> MidasMetalShaders.programs(isLight)
    ArtKit.CRAZY -> CrazyMetalShaders.programs(isLight)
    ArtKit.RAGE -> RageMetalShaders.programs(isLight)
    ArtKit.CRY -> CryMetalShaders.programs(isLight)
    ArtKit.TIPSY -> TipsyMetalShaders.programs(isLight)
}.getValue(name)
