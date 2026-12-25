package n7.bondcast.faces

import n7.bondcast.logging.Log
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

/** Сколько стоил показ: одна строка в журнал после него. Сколько это на чужом телефоне, иначе не узнать. */
internal class FrameTimes {

    private val gpu = ArrayList<Double>()
    private val whole = ArrayList<Double>()

    /** Кадров с эффектом с прошлого отчёта. */
    @Volatile
    var count = 0
        private set

    /** @param seconds сколько кадр рисовал чип. */
    fun add(seconds: Double) {
        gpu += seconds * 1000
        count++
    }

    /** @param ms сколько кадр держал поток камеры. Кадры без эффекта не считаем. */
    fun addWhole(ms: Double) {
        if (whole.size < gpu.size) whole += ms
    }

    fun report() {
        Log.i("FacePainter", "показ: кадров ${gpu.size}, видеочип ${gpu.text()} мс, весь кадр ${whole.text()} мс (середина, 95 %, худший)")
        gpu.clear()
        whole.clear()
        count = 0
    }

    private fun List<Double>.text(): String {
        if (isEmpty()) return "—"
        val sorted = sorted()
        return listOf(sorted[size / 2], sorted[size * 95 / 100], sorted.last()).joinToString(" / ") { "${(it * 10).roundToInt() / 10.0}" }
    }
}
