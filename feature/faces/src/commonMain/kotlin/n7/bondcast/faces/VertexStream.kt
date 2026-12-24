package n7.bondcast.faces

/** Числа для видеочипа вперемешку: вершина или копия — [stride] чисел, [parts] — сколько из них в каждом атрибуте. Наполняется каждый кадр. */
internal class VertexStream(val capacity: Int, vararg val parts: Int) {
    val stride: Int = parts.sum()
    val data = Floats(capacity * stride)
    var count = 0

    val isFull: Boolean get() = count >= capacity

    /** Место следующей вершины в [data]; сначала проверить [isFull]. */
    fun next(): Int = count++ * stride
}
