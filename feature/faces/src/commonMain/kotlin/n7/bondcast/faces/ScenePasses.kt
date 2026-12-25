package n7.bondcast.faces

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

/** Щёки на картинке, откуда берём свет: левая и правая, по местам лиц; пустым — середина кадра. */
internal fun fillCheeks(faces: Array<out SlotFace>, width: Int, height: Int, cheeks: FloatArray) {
    cheeks.fill(.5f)
    for (f in faces) if (f.isUsed) for (j in 0..1) {
        val from = FaceMesh.CHEEKS[j] * 3
        cheeks[f.slot * 4 + j * 2] = (f.landmarks[from] / width).toFloat()
        cheeks[f.slot * 4 + j * 2 + 1] = (1 - f.landmarks[from + 1] / height).toFloat()
    }
}
