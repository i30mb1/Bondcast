package n7.bondcast.faces

/** Очередь «самое раннее — первым» для [MidasFlow]. */
internal class MidasHeap {

    private var times = DoubleArray(4096)
    private var cells = IntArray(4096)
    var size = 0
        private set

    val firstTime: Double get() = times[0]
    val firstCell: Int get() = cells[0]

    fun add(time: Double, cell: Int) {
        if (size == times.size) {
            times = times.copyOf(size * 2)
            cells = cells.copyOf(size * 2)
        }
        times[size] = time
        cells[size] = cell
        var i = size++
        while (i > 0) {
            val up = (i - 1) / 2
            if (times[up] <= times[i]) return
            swap(i, up)
            i = up
        }
    }

    fun removeFirst() {
        size--
        times[0] = times[size]
        cells[0] = cells[size]
        var i = 0
        while (true) {
            var next = 2 * i + 1
            if (next >= size) return
            if (next + 1 < size && times[next + 1] < times[next]) next++
            if (times[i] <= times[next]) return
            swap(i, next)
            i = next
        }
    }

    private fun swap(a: Int, b: Int) {
        val time = times[a]
        val cell = cells[a]
        times[a] = times[b]
        cells[a] = cells[b]
        times[b] = time
        cells[b] = cell
    }
}
