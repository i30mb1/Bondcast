package n7.srtla.scheduler

public data class WindowParams(
    val windowMin: Int = 1,
    val windowDef: Int = 20,
    val windowMax: Int = 60,
    val windowMult: Int = 1000,
    val windowIncr: Int = 30,
    val windowDecr: Int = 100,
    val pktLogSize: Int = 256,
    val connTimeoutNanos: Long = 4_000_000_000L,
    val idleNanos: Long = 1_000_000_000L,
    /** Минимальный интервал повторного REG2 для таймаутнувшего линка — без него REG2 летит каждый тик. */
    val reg2ResendNanos: Long = 1_000_000_000L,
    /**
     * Подтверждение опаздывает на столько — линк завис, новых пакетов ему не даём, пока не ответит на
     * keepalive. У медленного линка порог выше: две его обычные задержки.
     */
    val stallNanos: Long = 350_000_000L,
    /** Выше этого порог не растёт; он же действует, пока задержка линка ещё не измерена. */
    val stallMaxNanos: Long = 1_000_000_000L,
    /** Зависший линк столько проверяем одними keepalive, потом пробуем данными. */
    val stallRetryNanos: Long = 6_000_000_000L,
    /** Сервер подтверждает пачками по 10, остаток держит у себя: раньше 20 пакетов ответ не обязан прийти. */
    val stallMinPackets: Int = 20,
    /** Сколько отправленных номеров помнить для задержки подтверждений: секунда на 20 Мбит/с. */
    val sentLogSize: Int = 2_048,
    /** Ушло столько после подтверждённого — ответ уже должен был прийти: пачка в 10 и две потери. */
    val overduePackets: Int = 12,
    /** Запас для отставших линков. null — без него, как было до 19.12.2026: для сравнения в тестах и на стенде. */
    val reserve: ReserveParams? = ReserveParams(),
    /** Не слать то, что опоздает. null — слать всё, как до 19.12.2026: для сравнения в тестах и на стенде. */
    val late: LateParams? = LateParams(),
) {
    public companion object {
        public val DEFAULT: WindowParams = WindowParams()
    }
}
