package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Маленькая камера: для отражений и света. Длинная сторона [ROOM], со всеми уменьшенными копиями. */
internal class RoomSize(width: Int, height: Int) {
    val width = side(width, max(width, height))
    val height = side(height, max(width, height))

    private fun side(it: Int, longest: Int) = max(1, (ROOM * it / longest).roundToInt())

    private companion object {
        const val ROOM = 256.0
    }
}

/** Сторона картинки мельче кадра в [k] раз. */
internal fun part(side: Int, k: Double): Int = max(1, (side / k).roundToInt())

internal fun part(side: Int, k: Int): Int = part(side, k.toDouble())

/** Кадр как есть; остальное рисуют поверх, в том же проходе. */
internal fun ArtGpu.drawCamera(copy: ArtProgram, frame: ArtFrame) {
    open(frame.output, ArtStart.Overwrite)
    use(copy)
    copy.set("cam", frame.picture)
    drawFull()
}

/** @param into картинка размера [RoomSize] с уменьшенными копиями. */
internal fun ArtGpu.drawRoom(room: ArtProgram, camera: ArtTexture, into: ArtTarget) {
    open(into, ArtStart.Overwrite)
    use(room)
    room.set("cam", camera)
    room.set("px", 1f / into.width, 1f / into.height)
    drawFull()
    buildMipmaps(into)
}

/** @param into по точке на место. @param cheeks из [fillCheeks]. @param share доля нового: 1 — сразу. */
internal fun ArtGpu.drawLight(light: ArtProgram, room: ArtTarget, into: ArtTarget, cheeks: FloatArray, share: Float) {
    open(into, ArtStart.Keep)
    use(light, share)
    light.set("env", room.texture)
    light.set4("cheeks", cheeks)
    drawFull()
}

/**
 * Свет по лицам, см. [LiveShaders.LIGHT_ROWS].
 *
 * @param into строка на лицо, по точкам текста. @param more свои числа вида, если текст у него свой. @param lamp сила света: у вида может быть своя.
 */
internal inline fun ArtGpu.drawLightRows(
    rows: ArtProgram, room: ArtTarget, into: ArtTarget, light: FaceLight, lamp: FloatArray = SOFT_LAMP, more: ArtProgram.() -> Unit = {},
) {
    open(into, ArtStart.Keep)
    use(rows)
    rows.set("env", room.texture)
    rows.set4("cheeks", light.cheeks)
    rows.set4("share", light.share)
    rows.set4("lamp", lamp)
    rows.more()
    drawFull()
}

/** Обычная сила света для [drawLightRows]. */
internal val SOFT_LAMP = floatArrayOf(1.35f, .20f, .27f, .72f)

/** Рельеф голов. @param into с глубиной. @param fill наполнить сетку лица, см. [HeadShape.fill]. */
internal inline fun <F : SlotFace> ArtGpu.drawHeads(
    head: ArtProgram, mesh: ArtVertices, into: ArtTarget, faces: Array<F>, width: Int, height: Int, fill: (F) -> Unit,
) {
    open(into, NOTHING)
    use(head)
    head.set("size", width.toFloat(), height.toFloat())
    for (f in faces) {
        if (!f.isUsed || f.shown <= 0) continue
        fill(f)
        head.set("depth", (1 / f.size).toFloat())
        draw(mesh)
    }
}

/** Просветы раскрытых ртов: у закрытых там нули. */
internal fun ArtGpu.drawMouth(mouth: ArtProgram, vertices: ArtVertices, mask: MouthMask, into: ArtTarget, width: Int, height: Int) {
    open(into, NOTHING)
    if (mask.stream.count == 0) return
    use(mouth)
    mouth.set("size", width.toFloat(), height.toFloat())
    draw(vertices)
}

private val NOTHING = ArtStart.Clear()

/** Щёки на картинке, откуда берём свет: левая и правая, по местам лиц; пустым — середина кадра. */
internal fun fillCheeks(faces: Array<out SlotFace>, width: Int, height: Int, cheeks: FloatArray) {
    cheeks.fill(.5f)
    for (f in faces) if (f.isUsed) for (j in 0..1) {
        val from = FaceMesh.CHEEKS[j] * 3
        cheeks[f.slot * 4 + j * 2] = (f.landmarks[from] / width).toFloat()
        cheeks[f.slot * 4 + j * 2 + 1] = (1 - f.landmarks[from + 1] / height).toFloat()
    }
}

/** Вырез для видеочипа по краям в точках картинки, y вниз: целые точки, не больше картинки, y вверх. */
internal fun IntArray.cover(left: Double, top: Double, right: Double, bottom: Double, width: Int, height: Int) {
    this[0] = floor(left).toInt().coerceIn(0, width)
    this[1] = floor(height - bottom).toInt().coerceIn(0, height)
    this[2] = max(0, ceil(right).toInt().coerceIn(0, width) - this[0])
    this[3] = max(0, ceil(height - top).toInt().coerceIn(0, height) - this[1])
}
