package n7.bondcast.home

/** Каким адресом идти к серверу через главную сеть телефона — для всего, что не выбирает сеть само. */
public interface HomeRoute {

    /** Домашний адрес, если по нему прямо сейчас отвечает наш сервер; null — идти на внешний. */
    public suspend fun hostFor(server: HomeServer): String?

    /** Выбранный адрес подвёл: в следующий раз проверить заново. */
    public fun forget()
}
