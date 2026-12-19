package n7.bondcast.logging

import kotlin.test.Test
import kotlin.test.assertEquals

class PlatformLogTest {

    @Test
    fun writesAnyTextWithoutCrash() {
        // падение здесь роняет весь прогон на симуляторе — этого и хватает
        Log.i("Тест", "проценты 100% и %@ %s %n, юникод ✓")
        Log.e("Тест", "ошибка", IllegalStateException("50%"))
    }

    @Test
    fun percentsAreNotFormat() {
        assertEquals("100%% %%@", nsLogFormat("100% %@"))
    }
}
