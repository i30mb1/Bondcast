package n7.bondcast.voice

import kotlin.test.Test
import kotlin.test.assertEquals

class ReadableTextTest {

    @Test
    fun `спрятанное слово пропускаем целиком`() {
        assertEquals("зайди на", "зайди на, ***ец".withoutStars())
        assertEquals("ну ты, привет", "ну ты ***, привет".withoutStars())
        assertEquals("500 рублей", "500 рублей: ***".withoutStars())
        assertEquals("5 5", "5*5".withoutStars())
        assertEquals("", "***".withoutStars())
        assertEquals("Привет! 👋 -5 градусов", "Привет! 👋 -5 градусов".withoutStars())
    }

    @Test
    fun `голосу телефона - без эмодзи и подчёркиваний`() {
        assertEquals("Привет из Гродно!", "Привет из Гродно! 👋🏻❤️ <3".forPhone())
        assertEquals("Night Wolf 2007", "Night_Wolf_2007".forPhone())
        // й из двух знаков остаётся собой
        assertEquals("мои\u0306 дом +20° №5", "мои\u0306 дом +20° №5".forPhone())
        assertEquals("", "👨‍👩‍👧 ❤️".forPhone())
    }
}
