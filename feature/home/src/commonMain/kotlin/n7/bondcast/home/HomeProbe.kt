package n7.bondcast.home

/** Спрашивает сервер по всем адресам, когда эфир не подключается: молчит он, сменил пароль или отвечает, но эфир не берёт. */
public fun interface HomeProbe {

    /** null — телефон не в Wi-Fi и не на кабеле: домашнего адреса там нет, и молчание ничего не скажет. */
    public suspend fun ask(server: HomeServer): HomeSearch.Result?
}

/** @param network домашняя сеть, в которой телефон сейчас; null — её нет. */
public fun homeProbe(search: HomeSearch, network: () -> HomeNetwork?): HomeProbe = HomeProbe { server ->
    network()?.let { search.find(server, it, atHome = true, TIMEOUT_MS, GRACE_MS) }
}

private const val TIMEOUT_MS = 3_000L
private const val GRACE_MS = 500L
