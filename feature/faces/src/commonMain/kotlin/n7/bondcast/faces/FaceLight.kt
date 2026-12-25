package n7.bondcast.faces

import kotlin.math.exp

/** Откуда и насколько быстро брать свет для каждого лица: числа для [drawLightRows]. */
internal class FaceLight(places: Int) {

    val cheeks = FloatArray(places * 4)

    /** Доля нового; у пустого места и у пропавшего лица — ноль: прежнее остаётся. */
    val share = FloatArray(places)
    private val isLit = BooleanArray(places)

    fun forget(slot: Int) {
        isLit[slot] = false
    }

    fun fill(faces: Array<out SlotFace>, width: Int, height: Int, dt: Double) {
        fillCheeks(faces, width, height, cheeks)
        for (f in faces) {
            val isSeen = f.isUsed && f.lost == 0.0
            share[f.slot] = if (!isSeen) 0f else if (isLit[f.slot]) (1 - exp(-dt * 4)).toFloat() else 1f
            if (isSeen) isLit[f.slot] = true
        }
    }
}
