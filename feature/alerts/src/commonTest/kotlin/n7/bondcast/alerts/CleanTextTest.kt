package n7.bondcast.alerts

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class CleanTextTest {

    private fun clean(text: String) = cleanText(text, MESSAGE_LIMIT)

    private fun assertSame(vararg texts: String) = assertEquals(texts.toList(), texts.map(::clean))

    private fun assertMasked(vararg texts: String) = assertEquals(emptyList(), texts.filter { "***" !in clean(it) }, "прошло мимо фильтра")

    @Test
    fun `обычные слова не портим`() = assertSame(
        "хлеб", "употреблять", "страховка", "потребление", "оскорблять", "застрахуй", "рубля", "команда", "мандарин",
        "мандат от команды", "подстрахуй и не психуй", "плохую и сухую, тихую и глухую", "штрихую", "учебный", "лечебный",
        "требует себе небо", "тебе ребёнок", "лебедь колебался", "волшебник", "погреб", "мебель", "стебель", "дебаты",
        "двоеборье и двоебрачие", "Ебург", "корабля", "сабля", "ансамбля", "дубляж", "гребля", "бляшка", "бляха", "лапидарный",
        "педикюр", "педикулёз", "спидометр", "барсука", "барсуки", "сукно", "мудрый", "изумруд", "мудрец", "поездка", "наездник",
        "Лондон", "хулиган", "художник", "хутор", "худи", "Хуан", "веб-камера", "вебинар", "своеобразно", "Нигерия", "Нигер", "трахея",
        "сучок", "рассучить", "BMW Е60", "Е61 и Е60", "6 лямов", "6лям", "пижама", "Е.Баженов", "Е.Б. Иванов", "мотив плох.Уйду",
        "ей-богу", "по-братски", "бульба", "бляск", "хутка", "треба", "сукня", "по оси x.y, и дальше",
    )

    @Test
    fun `английские слова тоже`() = assertSame(
        "Scunthorpe", "class", "assassin", "bass", "shiitake", "Matsushita", "cocktail", "peacock", "Hancock", "dictionary", "Dickens",
        "snigger", "niggardly", "huh", "ebay", "debate", "Sussex", "push it", "as.soon as", "document", "count", "country", "hui",
    )

    @Test
    fun `мат закрываем а остальное слово и приставку оставляем`() {
        assertEquals("***", clean("хуй"))
        assertEquals("на***", clean("нахуй"))
        assertEquals("вот *** какая", clean("вот блядь какая"))
        assertEquals("***ный", clean("ебаный").replace("***а", "***"))
        assertMasked(
            "хуйня", "похуй", "охуенно", "ни хуя", "дохуя", "пизда", "спиздил", "пиздец", "ебать", "ёбаный", "заебись", "наебал", "уебок",
            "съебался", "долбоеб", "проёб", "бля", "блять", "бляди", "выблядок", "мудак", "мудила", "пидор", "пидарас", "гандон", "залупа",
            "манда", "сука", "суки", "шлюха", "дрочить", "ниггер", "ХУЙ", "Пиздец",
        )
        assertMasked("fuck", "motherfucker", "FUCKING", "shit", "bullshit", "shitty", "bitch", "asshole", "cunt", "nigger", "nigga", "faggot", "dickhead")
        assertMasked("blyat", "cyka", "pizdec", "nahuy", "mudak", "pidor")
    }

    @Test
    fun `похожие буквы и цифры не прячут`() = assertMasked(
        "xyй", "хyй", "xуйня", "пи3да", "пиzда", "бл9 6ля", "6лядь", "e6ать", "eбaть", "муд@к", "cyка", "3.14здец", "п1зда",
        "sh1t", "\$hit", "b1tch", "fuсk", "ｆｕｃｋ", "fück", "n1gger", "xуеta",
    )

    @Test
    fun `растянутые и разбитые буквы не прячут`() {
        assertMasked("хуууууй", "ппииззддаа", "бляяяяяять", "ссууккаа", "fuuuuck", "shiiiit")
        assertMasked("х.у.й", "х-у-й", "х у й", "х_у_й", "п*и*з*д*а", "пи.зда", "ху-й", "б л я", "f u c k", "f.u.c.k", "f-u-c-k", "с-у-к-а", "s.h.i.t")
        assertEquals("иди на *** отсюда", clean("иди на х у й отсюда"))
        assertEquals("***, привет", clean("б.л.я, привет"))
        // невидимые знаки и чёрточки поверх букв
        assertMasked("х\u200Bу\u200Bй", "х\u0336у\u0336й\u0336", "хуи\u0306")
    }

    @Test
    fun `ссылки и адреса убираем`() {
        assertEquals("смотри тут", clean("смотри https://evil.com/a?b=1 тут"))
        assertEquals("зайди на, там круто", clean("зайди на www.site.ru, там круто"))
        listOf(
            "casino.xyz", "twitch.tv/someone", "t.me/channel", "discord.gg/abc", "youtu.be/dQw4", "http://1.2.3.4:80/x", "192.168.0.1", "me@mail.ru",
            "сайт.рф", "САЙТ.РФ", "sub.domain.co.uk", "site точка ru", "site (dot) com", "site . com", "bit.ly/x", "tg://join", "казино.com",
        ).forEach { assertEquals("", clean(it), it) }
        assertSame("привет.как дела", "ну да.в общем", "5.5 балла", "счёт 3.2.1", "love you.to the moon", "т.е. так", "Node.js", "в 12.30")
    }

    @Test
    fun `растянутое укорачиваем до трёх`() {
        assertEquals("ааа", clean("ааааааааа"))
        assertEquals("Ооо да!!!", clean("Ооооооо да!!!!!!!"))
        assertEquals("😂😂😂", clean("😂😂😂😂😂😂"))
        assertEquals("👍🏽👍🏽👍🏽", clean("👍🏽👍🏽👍🏽👍🏽👍🏽"))
        assertEquals("a b", clean("a \n\n\t  b"))
    }

    @Test
    fun `эмодзи целы`() = assertSame("👨‍👩‍👧‍👦 семья", "❤️ и 1️⃣", "🇧🇾🇺🇦", "🏴󠁧󠁢󠁥󠁮󠁧󠁿 гол", "🏳️‍🌈")

    @Test
    fun `невидимое и управляющее убираем`() {
        assertEquals("abc", clean("a\u202Eb\u200Bc\u2066\u0000\uFEFF"))
        assertEquals("слово", clean("сло\u00ADво"))
        assertEquals("", clean("\u3164\u2800\u200D\uFE0F"))
        // башня значков над буквой
        assertEquals("a\u0301\u0302", clean("a" + "\u0301\u0302".repeat(20)))
        assertEquals("й", clean("й"))
        assertEquals("", clean("\uD83D"))
    }

    @Test
    fun `корни на еб закрываем со всеми окончаниями`() = assertMasked(
        "долбоёбы", "долбоебы", "долбоебов", "долбоёбом", "мозгоёбы", "долбаёб", "долбаеб", "далбаёб", "долбаёбы", "еб твою мать",
        "ебтвоюмать", "ёб твою мать", "мудло", "мудлом",
    )

    @Test
    fun `корни на еб закрываем и по буквам`() {
        assertMasked("е б а т ь", "е.б.а.т.ь", "е-б-а-н-ы-й", "ё.б.а.н.ы.й", "е б а л", "еб-ать", "за-е-бал")
        assertEquals("***.у", clean("е.б.у"))
        assertSame("е-бизнес", "е-банк и е-билет", "Е.Б. Иванов", "Е.Б.Иванов", "Е 6 и 7", "вариант е, б, а", "Мудл")
    }

    @Test
    fun `имена и города на фук не мат`() {
        assertSame("Fukuoka", "Fukushima", "Fukuda", "Fukui")
        assertMasked("fuk", "fuk you", "fuking", "fcuk", "fcuking", "phuck")
    }

    @Test
    fun `восклицательный знак в конце слова не буква`() {
        assertSame("Hi Xu!", "Привет, Ху!", "какой сук!", "Ху!! привет")
        assertMasked("sh!t", "п!зда", "хуй!")
    }

    @Test
    fun `числа не меняем`() {
        assertSame("10000 рублей", "1000000", "+7 999 0000000", "собрали уже 10000!!!")
        assertEquals("1000 ааа", clean("1000 ааааа"))
    }

    @Test
    fun `слово после точки без пробела не адрес`() {
        assertSame("Love it. Net result", "Привет.Top стрим", "смотрю.Live лучше", "Готово.Link", "Готово.Net result")
        listOf("казино.top", "kick.live", "evil.Top", "site. net", "site. com", "site . net", "Казино.Top/x").forEach { assertEquals("", clean(it), it) }
    }

    @Test
    fun `один знак не бывает шириной во всю карточку`() {
        val texts = listOf(
            "😀\u200D".repeat(60) + "😀", "a" + "\u093E".repeat(198), "👍" + "🏽".repeat(60), "🏴" + "\uDB40\uDC67".repeat(60),
        )
        texts.forEach { text ->
            val longest = clean(text).graphemes().maxOf { it.length }
            assertTrue(longest <= 16, "$longest: $text")
        }
        assertSame("👩‍❤️‍💋‍👨", "👩🏽‍❤️‍💋‍👨🏻", "किताब कॉफ़ी")
    }

    @Test
    fun `быстрый поиск корней находит то же что и сам образец`() {
        val random = Random(1)
        val signs = "хуyxйеёe6бпpnрrиi1з3дdжюяаa@оo0лтцкчгнмсcуuшщsхhfkwbtl.!, -ъь"
        val roots = listOf("хуй", "похуй", "ебать", "заеб", "пизд", "3.14зд", "мудак", "пидор", "сука", "дроч", "fuck", "shit", "bitch", "xyi", "eba", "hui")
        repeat(4_000) {
            val text = List(random.nextInt(1, 14)) { if (random.nextInt(4) == 0) roots.random(random) else signs.random(random).toString() }.joinToString("")
            for (root in ROOTS) assertEquals(root.pattern.findAll(text).map { it.range }.toList(), root.findAll(text).map { it.range }, "$text: ${root.pattern}")
        }
    }

    @Test
    fun `злой текст не вешает очередь`() {
        val size = 2_000
        val texts = listOf("p", "pρ", "pn", "пp", "p.", "p ", "е.", "u!", "y", "i1", "a-", "a_", "a.", "3", "@", "😀\u200D", "ху ", "у", "(", " dot ")
            .map { it.repeat(size / it.length) }
        for (text in texts) {
            val spent = measureTime { clean(text) }
            // отладочная сборка на занятом Маке — до 4 с, а настоящее зависание — это минуты
            assertTrue(spent < 15.seconds, "$spent: ${text.take(4)}")
        }
    }

    @Test
    fun `длинное режем по слову`() {
        val long = clean("слово ".repeat(60))
        assertTrue(long.length <= MESSAGE_LIMIT, "${long.length}")
        assertTrue(long.endsWith("слово…"), long)
        assertEquals("Александр Македонский…", cleanText("Александр Македонский Великий", NAME_LIMIT))
        assertEquals("а".repeat(3), cleanText("а".repeat(500), NAME_LIMIT))
        val solid = cleanText("абвгд".repeat(20), NAME_LIMIT)
        assertEquals(NAME_LIMIT, solid.length)
        assertTrue(solid.endsWith("…"))
        // пара половинок эмодзи не разрывается
        val emoji = cleanText("😀😁😂".repeat(20), NAME_LIMIT)
        assertFalse(emoji.dropLast(1).last().isHighSurrogate(), emoji)
        val exact = "слово ".repeat(40).take(MESSAGE_LIMIT - 1) + "я"
        assertEquals(exact, clean(exact))
    }

    @Test
    fun `имя подчиняется тем же правилам`() {
        assertEquals("", cleanText("twitch.tv/vasya", NAME_LIMIT))
        assertEquals("", cleanText("   ", NAME_LIMIT))
        assertEquals("***", cleanText("xyй", NAME_LIMIT))
        assertEquals("Вася_2000", cleanText("Вася_2000", NAME_LIMIT))
    }
}
