package n7.bondcast.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Место, которое меняют и здесь, и в панели. Чужая правка видна сразу, а пока пример держат — когда отпустят, если сами не сдвинули.
 *
 * Запись возвращается из настроек не сразу: за это время человек успевает шагнуть ещё раз, и вернувшийся первый шаг не должен
 * отменить второй.
 */
internal class SharedPlace<T : Any>(private var stored: T) {

    /** Что на экране. */
    var shown: T by mutableStateOf(stored)
        private set

    /** Что останется на экране, если отпустить, ничего не сдвинув. */
    private var settled = stored
    private var isHeld = false

    /** Записано, но из настроек ещё не вернулось. */
    private val sent = ArrayDeque<T>()

    fun hold() {
        isHeld = true
    }

    fun move(place: T) {
        isHeld = true
        shown = place
    }

    /** Отпустили, а сдвиг не нужен. */
    fun release() {
        isHeld = false
        shown = settled
    }

    /** Отпустили: возвращает место, которое надо записать. */
    fun save(): T {
        // то же самое место настройки второй раз не пришлют, и ждать его нечего
        if (shown != settled) sent += shown
        settled = shown
        isHeld = false
        return shown
    }

    /** В настройках сейчас [place]. Одно и то же можно сообщать сколько угодно раз. */
    fun onStored(place: T) {
        if (place == stored) return
        stored = place
        // настройки могли прислать только последнюю из нескольких записей подряд
        val own = sent.indexOf(place)
        repeat(own + 1) { sent.removeFirst() }
        val isOutdated = own >= 0 && sent.isNotEmpty()
        if (isOutdated) return
        settled = place
        if (!isHeld) shown = place
    }
}
