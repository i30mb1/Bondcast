package n7.srtla.scheduler

/**
 * Приёмник действий шедулера без промежуточных аллокаций: io-цикл пишет прямо в сокеты,
 * минуя List и объекты SchedulerAction на каждый пакет. List-перегрузка onEvent сохранена
 * для тестов и бенчмарков, прод (LinkIoLoop) ходит через этот sink.
 */
public interface SchedulerActionSink {
    public fun sendOnLink(linkId: Int, data: ByteArray, length: Int = data.size): Boolean
    public fun sendToLocal(data: ByteArray, length: Int = data.size)

    /**
     * Сменить линку сокет, а с ним и адрес, по которому его знает сервер. Ответы на старый адрес больше не нужны.
     * false — не вышло, линк остаётся на старом.
     */
    public fun reopenLink(linkId: Int): Boolean = false
}
