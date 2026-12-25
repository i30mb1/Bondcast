package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.memes.ViewerMessage
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.settings.CardPlace
import n7.bondcast.settings.StreamSettings
import n7.bondcast.voice.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Сообщение за баллы: карточка без суммы и тот же голос, что у донатов. */
class ViewerMessagesTest {

    private class Rig(private val test: TestScope) {
        val scope = test.ownScope()
        val overlays = overlayCompositor()
        val painter = FakePainter()
        val log = ArrayList<String>()
        val asked = ArrayList<String>()
        var dropped = 0
        var isMute = false

        /** Две секунды речи. */
        var speech: suspend () -> ByteArray? = { ByteArray(2_000 * 96) }
        private val voice = object : Voice {
            override suspend fun say(name: String, text: String): ByteArray? {
                asked += "$name: $text"
                return try {
                    speech()
                } catch (e: CancellationException) {
                    dropped++
                    throw e
                }
            }
        }
        private val words = DonationWords("Аноним", "Голосовое сообщение")
        private val speeches = DonationSpeeches(scope, voice, { words }, MutableStateFlow(StreamSettings(donationsVoice = true)))
        private val player = DonationPlayer(
            overlays, painter, speeches,
            sound = { samples, volume ->
                if (isMute) error("динамик занят")
                val ms = samples.size / 96L
                log += "${if (ms == CHIME_MS) "звук" else "голос"}@${test.currentTime} $volume"
                delay(ms)
            },
            words = { words }, shortSide = { 1080 }, place = { CardPlace() }, test.testScheduler.timeSource, drawing = StandardTestDispatcher(test.testScheduler),
        )
        val messages = ViewerMessagesImpl(player, speeches) { MessageSample("Лена", "Так звучит сообщение") }
        val problems = ArrayList<String?>()

        fun play(message: ViewerMessage, withCard: Boolean = true, withChime: Boolean = true): Job = scope.launch {
            try {
                message.play(0.4f, withCard, withChime)
            } catch (e: IllegalStateException) {
                if (e is CancellationException) throw e
                problems += e.message
            }
        }

        fun after(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        fun onFrame(): List<String> =
            FakeCanvas().also { overlays.drawAll(OverlayFrame(it, OverlaySize(1920, 1080), rotationDegrees = 0, isMirror = false)) }.texts
    }

    private fun messagesTest(block: suspend Rig.() -> Unit) = runTest {
        val rig = Rig(this)
        rig.block()
        rig.scope.cancel()
    }

    @Test
    fun `карточка без суммы и голос имя и текст`() = messagesTest {
        val message = assertNotNull(messages.of("Лена", "Привет"))
        message.prepare()
        after(0)
        play(message)
        after(300)
        assertEquals(listOf("Лена", "Привет"), onFrame())
        after(20_000)
        assertEquals(listOf("Лена: Привет"), asked)
        assertEquals(listOf("звук@0 0.4", "голос@$CHIME_MS 0.4"), log)
        assertTrue(message.isDelivered)
        assertFalse(overlays.hasOverlays())
    }

    @Test
    fun `после мема перезвона нет`() = messagesTest {
        val message = assertNotNull(messages.of("", "Привет"))
        play(message, withChime = false)
        after(20_000)
        assertEquals(listOf("голос@0 0.4"), log)
        assertEquals(listOf("Аноним: Привет"), asked)
    }

    @Test
    fun `чистка та же что у донатов`() = messagesTest {
        for (text in listOf("", "   ", "\n", "сука", "сука, блядь!")) assertNull(messages.of("Лена", text), text)
        assertNotNull(messages.of("Лена", "!!!"))
        val message = assertNotNull(messages.of("Очень длинное имя зрителя, больше некуда", "смотри https://zlo.example/x " + "а ".repeat(300)))
        message.prepare()
        after(0)
        val (name, text) = asked.single().split(": ", limit = 2)
        assertTrue(name.length <= NAME_LIMIT && text.length <= MESSAGE_LIMIT && "zlo.example" !in text, asked.single())
    }

    @Test
    fun `голос опоздал — карточка кончается сама`() = messagesTest {
        speech = { CompletableDeferred<ByteArray?>().await() }
        val message = assertNotNull(messages.of("Лена", "Привет"))
        val playing = play(message)
        after(9_000)
        assertTrue(playing.isCompleted)
        assertTrue(message.isDelivered)
        message.close()
        after(0)
        assertEquals(1, dropped)
    }

    @Test
    fun `длительность известна заранее и уточняется по ходу`() = messagesTest {
        val message = assertNotNull(messages.of("Лена", "Привет"))
        assertTrue(message.durationMs in readingMs("Привет")..20_000)
        // голос не просят, пока очередь не дошла
        assertEquals(emptyList(), asked)
        speech = { ByteArray(10_000 * 96) }
        play(message, withCard = false, withChime = false)
        after(1_000)
        assertEquals(10_800, message.durationMs)
    }

    @Test
    fun `ни голоса ни карточки — заказ не показан`() = messagesTest {
        speech = { null }
        val silent = assertNotNull(messages.of("Лена", "Привет"))
        play(silent, withCard = false)
        after(20_000)
        assertFalse(silent.isDelivered)
        isMute = true
        painter.breaks = true
        play(assertNotNull(messages.of("Лена", "Привет")))
        after(20_000)
        assertEquals(2, problems.size)
        isMute = false
        painter.breaks = false
        // карточка есть, голоса нет — прочтёт глазами
        val card = assertNotNull(messages.of("Лена", "Привет"))
        play(card)
        after(20_000)
        assertTrue(card.isDelivered)
        assertEquals(2, problems.size)
    }

    @Test
    fun `отмена обрывает голос и убирает карточку`() = messagesTest {
        val playing = play(messages.sample())
        after(CHIME_MS + 500)
        assertTrue(overlays.hasOverlays())
        playing.cancel()
        after(0)
        assertFalse(overlays.hasOverlays())
        assertEquals(listOf("Лена: Так звучит сообщение"), asked)
    }
}
