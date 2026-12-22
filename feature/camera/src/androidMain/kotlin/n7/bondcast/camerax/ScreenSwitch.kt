package n7.bondcast.camerax

/**
 * Решает, рисовать ли сейчас камере для экрана. Камера и экран появляются и пропадают в любом порядке: эфир идёт и с погашенным
 * экраном, а при смене камеры новый источник приходит раньше, чем уходит старый.
 */
internal class ScreenSwitch {

    // при пересоздании экрана новая картинка может появиться раньше, чем уйдёт старая, поэтому счёт, а не флаг
    private var shown = 0
    private var owner: Any? = null
    private var output: ScreenOutput? = null

    fun onShown() {
        shown++
        current()?.show()
    }

    fun onHidden() {
        if (--shown == 0) current()?.hide()
    }

    fun onTurned(source: Any) {
        if (shown > 0 && isOwner(source)) current()?.show()
    }

    fun attach(source: Any, output: ScreenOutput) {
        synchronized(this) {
            owner = source
            this.output = output
        }
        if (shown > 0) output.show()
    }

    @Synchronized
    fun isOwner(source: Any): Boolean = owner === source

    /** @return false — экраном уже владеет другой источник. */
    @Synchronized
    fun detach(source: Any): Boolean {
        if (owner !== source) return false
        owner = null
        output = null
        return true
    }

    @Synchronized
    private fun current(): ScreenOutput? = output
}
