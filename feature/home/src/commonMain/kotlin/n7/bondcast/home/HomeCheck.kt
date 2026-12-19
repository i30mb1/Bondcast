package n7.bondcast.home

/** Кто ответил по адресу. */
public sealed interface HomeAnswer {

    /** Наш сервер. [home] — какие домашние адреса у него сейчас; пусто — не знает. */
    public data class Ours(val home: List<String>) : HomeAnswer

    /** Наш сервер, но пароль у него другой: код отсканирован до того, как пароль сменили. */
    public data object WrongPassword : HomeAnswer

    /** Кто-то ответил, но на наш сервер не похож. */
    public data object Stranger : HomeAnswer

    public data object Silent : HomeAnswer
}

/** Один вопрос по одному адресу. Не бросает, кроме отмены. */
public interface HomeCheck {
    public suspend fun ask(network: HomeNetwork, host: String, port: Int, password: String): HomeAnswer
}
