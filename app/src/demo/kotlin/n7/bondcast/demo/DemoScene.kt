package n7.bondcast.demo

import android.content.Intent
import n7.bondcast.steps.StepsBadge

/** Что показать: приходит параметрами запуска, по умолчанию — обычный эфир по Wi-Fi и сотовой. */
internal class DemoScene(intent: Intent) {
    /**
     * idle, live, spare, cafe, cell, wifi, lost, reconnect, joining, joined, tunnel (обе сети пропали, обрыв ещё не замечен), silent
     * (сервер молчит), never (эфир ни разу не вышел), weak (сеть не успевает, картинка мутная).
     */
    val name: String = intent.getStringExtra("scene") ?: "live"
    val expert: Boolean = intent.getBooleanExtra("expert", false)

    /** Остались ли числа от «Эксперта». */
    val custom: Boolean = intent.getBooleanExtra("custom", false)

    /** Сколько сообщений в секунду приходит в чат; -1 — чат выключен. */
    val chatPerSecond: Int = intent.getIntExtra("chat", -1)
    val steps: Int = intent.getIntExtra("steps", -1)
    val stepsX: Float = intent.getFloatExtra("stepsx", StepsBadge.DEFAULT_X)
    val stepsY: Float = intent.getFloatExtra("stepsy", StepsBadge.DEFAULT_Y)
    val stepsSensor: Boolean = intent.getBooleanExtra("sensor", true)

    /** Уровень нагрева, как у PowerManager. Через [coolAfter] секунд телефон остывает. */
    val heat: Int = intent.getIntExtra("heat", 0)
    val coolAfter: Int = intent.getIntExtra("cool", 0)
    val preview: Boolean = intent.getBooleanExtra("preview", true)

    /** Адрес подставного OBS; пусто — пульт не настроен. */
    val obsHost: String = intent.getStringExtra("obs").orEmpty()
    val trouble: String? = intent.getStringExtra("trouble")
    val openSettings: Boolean = intent.getBooleanExtra("settings", false)

    /** Ответ сервера на проверку связи: имя TelemetryCheck. */
    val check: String = intent.getStringExtra("check") ?: "OK"
    val twitch: Boolean = intent.getBooleanExtra("twitch", false)
    val server: Boolean = intent.getBooleanExtra("server", true)
    val bonding: Boolean = intent.getBooleanExtra("bonding", true)

    /** Ники в чате выключены ещё «Экспертом». */
    val nicknames: Boolean = intent.getBooleanExtra("nicknames", true)
    val viewers: Int = intent.getIntExtra("viewers", 25)

    /** Чужой канал, чей чат показан; пусто — свой. */
    val channel: String = intent.getStringExtra("channel").orEmpty()

    /** Голосование за баллы: ready, login (нужен новый вход), refused, open, locked; пусто — его нет. */
    val vote: String = intent.getStringExtra("vote").orEmpty()

    /**
     * Донат в кадре: short, long (200 знаков), anonymous, voice; пусто — донатов нет. Приходит раз в двадцать секунд.
     *
     * Состояния экрана: login (не вошли; вход удаётся сразу), failed (вход не удаётся), again (нужен новый вход), connecting (связи с
     * DonationAlerts нет), list (вошли, и в списке уже сто).
     */
    val donation: String = intent.getStringExtra("donation").orEmpty()

    /** Считать перерисовки каждой функции и писать их в журнал раз в минуту. */
    val trace: Boolean = intent.getBooleanExtra("trace", false)
}
