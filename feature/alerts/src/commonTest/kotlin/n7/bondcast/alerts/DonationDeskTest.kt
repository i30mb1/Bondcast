package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.donations.Donation
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.donations.DonationsLogin
import n7.bondcast.donations.DonationsState
import n7.bondcast.memes.AirState
import n7.bondcast.memes.StageLine
import n7.bondcast.memes.StageSource
import n7.bondcast.memes.StageTurn
import n7.bondcast.memes.TurnEnd
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.settings.StreamSettings
import n7.bondcast.voice.Voice
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.SYSTEM
import okio.Sink
import okio.Source
import kotlin.random.Random
import kotlin.random.nextULong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Путь доната целиком: пришёл, встал в общую с мемами очередь, показан и записан. */
class DonationDeskTest {

    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "donations-${Random.nextULong()}"

    @AfterTest
    fun clean() = FileSystem.SYSTEM.deleteRecursively(dir)

    private class FakeAlerts : DonationAlerts {
        override val state = MutableStateFlow(DonationsState.LIVE)
        override val donations = MutableSharedFlow<Donation>(extraBufferCapacity = Int.MAX_VALUE)
        var hadListener = false

        override fun start() {
            hadListener = donations.subscriptionCount.value > 0
        }

        override suspend fun login(open: (url: String) -> Unit) = DonationsLogin.DONE
        override fun logout() = Unit
    }

    /** Мемы: каждый по секунде. */
    private class Memes(private val test: TestScope, private val line: StageLine, private val log: MutableList<String>) : StageSource {
        private val waiting = ArrayList<String>()

        init {
            line.join(this)
        }

        fun add(name: String) {
            waiting += name
            line.next()
        }

        override fun take(): StageTurn? = waiting.removeFirstOrNull()?.let { name ->
            object : StageTurn {
                override val durationMs = 1_000L
                override fun started() {
                    log += "$name@${test.currentTime}"
                }

                override suspend fun play() = delay(durationMs)
                override fun ended(end: TurnEnd) {
                    if (end != TurnEnd.Done) log += "$name оборван"
                }
            }
        }

        override fun clear() = waiting.clear()
    }

    /** Диск, который можно сломать. */
    private class FakeDisk : ForwardingFileSystem(FileSystem.SYSTEM) {
        var isFull = false
        var isUnreadable = false

        override fun sink(file: Path, mustCreate: Boolean): Sink = if (isFull) throw IOException("нет места") else super.sink(file, mustCreate)
        override fun source(file: Path): Source = if (isUnreadable) throw IOException("не читается") else super.source(file)
    }

    private val disk = FakeDisk()

    /** Одна жизнь приложения. */
    private inner class App(val test: TestScope, val settings: MutableStateFlow<StreamSettings>) {
        val scope: CoroutineScope = test.ownScope()
        val alerts = FakeAlerts()
        val overlays = overlayCompositor()
        val painter = FakePainter()

        /** Мемы и звуки донатов: когда начались. */
        val log = ArrayList<String>()
        val volumes = ArrayList<Float>()
        var sound: suspend (ms: Long) -> Unit = { delay(it) }

        /** О чём просили голос. Отменённые — ещё и в [dropped]. */
        val asked = ArrayList<String>()
        val dropped = ArrayList<String>()
        var speech: suspend () -> ByteArray? = { null }
        private val voice = object : Voice {
            override suspend fun say(name: String, text: String): ByteArray? {
                asked += "$name: $text"
                return try {
                    speech()
                } catch (e: CancellationException) {
                    dropped += "$name: $text"
                    throw e
                }
            }
        }
        val line = StageLine(scope)
        val memes = Memes(test, line, log)
        val desk: DonationDesk = StandardTestDispatcher(test.testScheduler).let { io ->
            val list = DonationList { 1_000 + test.currentTime }
            val time = test.testScheduler.timeSource
            val words = DonationWords("Аноним", "Голосовое сообщение")
            DonationDeskImpl(
                scope, line, alerts, settings, DonationFiles(disk, dir, io), list,
                queue = { known ->
                    val speeches = DonationSpeeches(scope, voice, { words }, known)
                    val player = DonationPlayer(
                        overlays, painter, speeches,
                        sound = { samples, volume ->
                            val ms = samples.size / 96L
                            log += "${if (ms == CHIME_MS) "звук" else "голос"}@${test.currentTime}"
                            volumes += volume
                            sound(ms)
                        },
                        words = { words }, shortSide = { 1080 }, place = { known.value.cardPlace }, time, drawing = io,
                    )
                    DonationQueue(line, list, player::show, speeches, { known.value.memesVolume }, time)
                },
            )
        }

        val state get() = desk.state.value

        /** Кто в списке и что с ним, старые первыми. */
        val marks get() = state.recent.reversed().associate { it.id to it.status }

        fun start(air: AirState = AirState.LIVE) {
            desk.start()
            air(air)
        }

        fun give(id: Long, text: String = "", name: String = "Лена") {
            alerts.donations.tryEmit(Donation(id, name, text, 500.0, "RUB"))
            after(0)
        }

        /** Как в приложении: на потоке очереди и сразу всем. */
        fun air(state: AirState, unseenMs: Long = 0) {
            scope.launch { line.air(state, unseenMs) }
            after(0)
        }

        fun after(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        /** Что сейчас написано в кадре. */
        fun onFrame(): List<String> =
            FakeCanvas().also { overlays.drawAll(OverlayFrame(it, OverlaySize(1920, 1080), rotationDegrees = 0, isMirror = false)) }.texts
    }

    private val settings = MutableStateFlow(StreamSettings(memesVolume = 0.4f))

    private fun deskTest(air: AirState = AirState.LIVE, block: App.() -> Unit) = runTest {
        val app = App(this, settings)
        app.start(air)
        app.block()
        app.scope.cancel()
    }

    private val S = DonationStatus.SHOWN
    private val N = DonationStatus.NOT_SHOWN
    private val W = DonationStatus.WAITING
    private val P = DonationStatus.PLAYING

    @Test
    fun `донат показан целиком и записан`() = deskTest {
        assertTrue(alerts.hadListener)
        alerts.donations.tryEmit(Donation(1, "Лена", "Привет", 1500.0, "RUB"))
        after(300)
        assertEquals(listOf("Лена", "1\u2009500\u2009₽", "Привет"), onFrame())
        assertEquals(DonationItem(1, "Лена", "1\u2009500\u2009₽", "Привет", false, 1_000, P), state.playing)
        assertEquals(listOf(0.4f), volumes)
        after(4_990)
        assertTrue(overlays.hasOverlays())
        after(20)
        assertFalse(overlays.hasOverlays())
        assertNull(state.playing)
        assertEquals(mapOf(1L to S), marks)
        assertEquals(1, painter.painted)
    }

    @Test
    fun `без имени и голосом`() = deskTest {
        alerts.donations.tryEmit(Donation(1, "", "", 5.0, "USD", voiceUrl = "https://x/1.mp3"))
        after(500)
        assertEquals(listOf("Аноним", "5\u2009$", "Голосовое сообщение"), onFrame())
        assertEquals("" to true, state.playing?.let { it.name to it.isVoice })
    }

    @Test
    fun `мат и ссылки не попадают ни в кадр ни в список`() = deskTest {
        give(1, "зайди на evil.com, пиздец", name = "хуй.рф")
        after(500)
        assertEquals(listOf("Аноним", "500\u2009₽", "зайди на, ***ец"), onFrame())
        assertEquals("зайди на, ***ец", state.recent.single().text)
    }

    @Test
    fun `донат ждёт конца мема и идёт вперёд остальных`() = deskTest {
        memes.add("a")
        memes.add("b")
        after(500)
        give(1)
        give(2)
        assertEquals(mapOf(1L to W, 2L to W), marks)
        assertEquals(2, state.waiting)
        after(20_000)
        assertEquals(listOf("a@0", "звук@1300", "звук@6600", "b@11900"), log)
        assertEquals(mapOf(1L to S, 2L to S), marks)
    }

    @Test
    fun `связи нет - донат ждёт сколько надо`() = deskTest(AirState.WAITING) {
        give(1)
        after(3_600_000)
        assertEquals(mapOf(1L to W), marks)
        air(AirState.LIVE)
        after(6_000)
        assertEquals(mapOf(1L to S), marks)
    }

    @Test
    fun `эфира ещё нет - донат ждёт его`() = deskTest(AirState.OFF) {
        repeat(30) { give(it.toLong()) }
        after(600_000)
        assertEquals(emptyList(), log)
        assertEquals(0, state.waiting)
        air(AirState.WAITING)
        assertEquals(30, state.waiting)
        air(AirState.LIVE)
        after(30 * 5_300)
        assertEquals(30, marks.values.count { it == S })
    }

    @Test
    fun `связь оборвалась в начале показа - сыграет заново первым`() = deskTest {
        give(1)
        give(2)
        after(1_000)
        air(AirState.WAITING)
        after(1_000)
        assertFalse(overlays.hasOverlays())
        assertEquals(mapOf(1L to W, 2L to W), marks)
        air(AirState.LIVE)
        after(6_000)
        assertEquals(mapOf(1L to S, 2L to P), marks)
        assertEquals(listOf("звук@0", "звук@2000", "звук@7300"), log)
    }

    @Test
    fun `связь оборвалась в конце показа - не повторяем`() = deskTest {
        give(1)
        after(3_000)
        air(AirState.WAITING)
        after(1_000)
        assertTrue(overlays.hasOverlays())
        after(5_000)
        assertEquals(mapOf(1L to S), marks)
        air(AirState.LIVE)
        after(10_000)
        assertEquals(1, log.size)
    }

    @Test
    fun `обрыв заметили поздно - доигравший впустую сыграет ещё раз`() = deskTest {
        give(1)
        after(8_000)
        give(2)
        give(3)
        after(9_000)
        assertEquals(mapOf(1L to S, 2L to S, 3L to P), marks)
        // последнее подтверждение пришло на первой секунде второго
        air(AirState.WAITING, unseenMs = 8_000)
        after(1_000)
        assertFalse(overlays.hasOverlays())
        assertEquals(mapOf(1L to S, 2L to W, 3L to W), marks)
        air(AirState.LIVE)
        after(11_000)
        assertEquals(mapOf(1L to S, 2L to S, 3L to S), marks)
        assertEquals(listOf("звук@0", "звук@8000", "звук@13300", "звук@18000", "звук@23300"), log)
    }

    @Test
    fun `картинка замерла раньше чем заметили обрыв - донат всё равно вернётся`() = deskTest {
        give(1)
        after(4_000)
        air(AirState.WAITING)
        after(4_000)
        assertEquals(mapOf(1L to S), marks)
        air(AirState.WAITING, unseenMs = 7_500)
        assertEquals(mapOf(1L to W), marks)
        air(AirState.WAITING, unseenMs = 0)
        air(AirState.LIVE)
        after(6_000)
        assertEquals(mapOf(1L to S), marks)
        assertEquals(2, log.size)
    }

    @Test
    fun `обрыв не возвращает увиденных и прерванных`() = deskTest {
        give(1)
        after(6_000)
        // повтор: отметку показанного обрыв не отнимает
        desk.replay(1)
        after(6_000)
        give(2)
        after(3_000)
        desk.skip()
        after(1_000)
        air(AirState.WAITING, unseenMs = 9_500)
        assertEquals(mapOf(1L to W, 2L to N), marks)
        air(AirState.OFF)
        assertEquals(mapOf(1L to S, 2L to N), marks)
        air(AirState.LIVE)
        after(6_000)
        assertEquals(3, log.size)
    }

    @Test
    fun `пропущенный за миг до обрыва не возвращается`() = deskTest {
        give(1)
        after(1_000)
        scope.launch {
            line.air(AirState.LIVE)
            desk.skip()
        }
        scope.launch { line.air(AirState.WAITING) }
        after(100)
        air(AirState.LIVE)
        after(10_000)
        assertEquals(mapOf(1L to N), marks)
        assertEquals(1, log.size)
    }

    @Test
    fun `конец эфира - остальные в списке как не показанные`() = deskTest {
        give(1)
        give(2)
        after(1_000)
        air(AirState.OFF)
        after(100)
        assertEquals(mapOf(1L to N, 2L to N), marks)
        assertEquals(0, state.waiting)
        assertFalse(overlays.hasOverlays())
        // и в следующий эфир сами не лезут
        air(AirState.LIVE)
        after(10_000)
        assertEquals(1, log.size)
    }

    @Test
    fun `обрыв и сразу конец эфира - повторять уже нечего`() = deskTest {
        give(1)
        after(1_000)
        listOf(AirState.WAITING, AirState.OFF, AirState.LIVE).forEach { scope.launch { line.air(it) } }
        after(10_000)
        assertEquals(mapOf(1L to N), marks)
        assertEquals(1, log.size)
    }

    @Test
    fun `камеры в эфире нет - звук играет а карточки нет`() = deskTest(AirState.NO_PICTURE) {
        give(1)
        give(2)
        after(1_000)
        assertFalse(overlays.hasOverlays())
        // молчать положенное карточке время незачем
        after(6_000)
        assertEquals(mapOf(1L to DonationStatus.HEARD, 2L to DonationStatus.HEARD), marks)
        // с картинкой его можно показать ещё раз
        air(AirState.LIVE)
        desk.replay(1)
        after(6_000)
        assertEquals(S, marks[1])
    }

    @Test
    fun `пропуск обрывает только этот донат`() = deskTest {
        give(1)
        give(2)
        after(500)
        desk.skip()
        after(400)
        assertEquals(mapOf(1L to N, 2L to P), marks)
        after(10_000)
        assertEquals(mapOf(1L to N, 2L to S), marks)
        // мем пропуском доната не задеть
        memes.add("a")
        desk.skip()
        after(5_000)
        assertFalse("a оборван" in log)
    }

    @Test
    fun `общий стоп не теряет ждущих`() = deskTest {
        give(1)
        give(2)
        memes.add("a")
        after(500)
        desk.stop()
        after(10_000)
        assertEquals(mapOf(1L to N, 2L to N), marks)
        assertEquals(listOf("звук@0"), log)
        // «Стоп» — не выключатель
        give(3)
        after(6_000)
        assertEquals(S, marks[3])
    }

    @Test
    fun `выключенные донаты копятся в списке а мемы играют`() = deskTest {
        give(1)
        give(2)
        after(500)
        settings.value = settings.value.copy(donationsEnabled = false)
        after(100)
        give(3)
        memes.add("a")
        after(10_000)
        assertEquals(mapOf(1L to N, 2L to N, 3L to N), marks)
        assertEquals(listOf("звук@0", "a@600"), log)
        // просьба стримера важнее выключателя
        desk.replay(3)
        after(6_000)
        assertEquals(S, marks[3])
        settings.value = settings.value.copy(donationsEnabled = true, memesEnabled = false)
        after(0)
        give(4)
        after(6_000)
        assertEquals(mapOf(1L to N, 2L to N, 3L to S, 4L to S), marks)
    }

    @Test
    fun `повтор из списка`() = deskTest {
        give(1)
        after(6_000)
        repeat(5) { desk.replay(1) }
        desk.replay(77)
        after(1_000)
        assertEquals(mapOf(1L to P), marks)
        assertEquals(0, state.waiting)
        // оборванный повтор показанного не отменяет
        desk.skip()
        after(10_000)
        assertEquals(mapOf(1L to S), marks)
        assertEquals(2, log.size)
    }

    @Test
    fun `эфира нет а приложение открыто - донат играет сразу и ещё раз зрителю`() = deskTest(AirState.OFF) {
        desk.onScreen(true)
        after(0)
        give(1)
        after(500)
        assertEquals("Лена", onFrame().first())
        after(60_000)
        assertEquals(listOf("звук@0"), log)
        assertEquals(mapOf(1L to N), marks)
        air(AirState.LIVE)
        after(6_000)
        assertEquals(2, log.size)
        assertEquals(mapOf(1L to S), marks)
        after(60_000)
        assertEquals(2, log.size)
    }

    @Test
    fun `эфира нет - ждущего можно послушать и он всё равно дождётся зрителя`() = deskTest(AirState.OFF) {
        give(1)
        give(2)
        after(10_000)
        assertEquals(emptyList(), log)
        desk.replay(2)
        after(10_000)
        assertEquals(listOf("звук@10000"), log)
        air(AirState.LIVE)
        after(12_000)
        assertEquals(3, log.size)
        assertEquals(mapOf(1L to S, 2L to S), marks)
    }

    @Test
    fun `эфир начался посреди показа стримеру - зритель увидит донат целиком`() = deskTest(AirState.OFF) {
        desk.onScreen(true)
        give(1)
        after(4_000)
        air(AirState.LIVE)
        after(10_000)
        assertEquals(2, log.size)
        assertEquals(mapOf(1L to S), marks)
    }

    @Test
    fun `пропущенный вне эфира в эфир не лезет`() = deskTest(AirState.OFF) {
        desk.onScreen(true)
        give(1)
        after(1_000)
        desk.skip()
        air(AirState.LIVE)
        after(10_000)
        assertEquals(1, log.size)
    }

    @Test
    fun `открылось второе окно и закрылось первое - приложение всё ещё на экране`() = deskTest(AirState.OFF) {
        listOf(true, true, false).forEach(desk::onScreen)
        give(1)
        after(500)
        assertEquals(1, log.size)
    }

    @Test
    fun `пришедшие без нас и при свёрнутом приложении вне эфира молчат`() = deskTest(AirState.OFF) {
        desk.onScreen(true)
        after(0)
        alerts.donations.tryEmit(Donation(1, "Лена", "", 500.0, "RUB", isLate = true))
        after(0)
        desk.onScreen(false)
        after(0)
        give(2)
        after(20_000)
        assertEquals(emptyList(), log)
        assertEquals(mapOf(1L to N, 2L to N), marks)
    }

    @Test
    fun `повтор вне эфира видит только стример`() = deskTest(AirState.OFF) {
        give(1)
        air(AirState.LIVE)
        air(AirState.OFF)
        after(100)
        desk.replay(1)
        after(500)
        assertEquals("Лена", onFrame().first())
        after(6_000)
        assertEquals(mapOf(1L to N), marks)
    }

    @Test
    fun `перезапуск - список цел а начатый донат не показан`() = runTest {
        val first = App(this, settings)
        first.start()
        first.give(1, "раз")
        first.after(6_000)
        first.give(2, "два")
        first.give(3, "три")
        first.after(500)
        assertEquals(mapOf(1L to S, 2L to P, 3L to W), first.marks)
        first.scope.cancel()

        val second = App(this, settings)
        second.start()
        assertEquals(mapOf(1L to S, 2L to N, 3L to N), second.marks)
        assertEquals(listOf("три", "два", "раз"), second.state.recent.map { it.text })
        // уже известный номер второй раз не донат
        second.give(1)
        second.after(5_000)
        assertEquals(emptyList(), second.log)
        assertFalse(FileSystem.SYSTEM.exists(dir / "donations.json.part"))
        second.scope.cancel()
    }

    @Test
    fun `битый список не мешает новым донатам`() = runTest {
        FileSystem.SYSTEM.createDirectories(dir)
        FileSystem.SYSTEM.write(dir / "donations.json") { writeUtf8("[{\"id\":") }
        val app = App(this, settings)
        app.start()
        app.give(1)
        app.after(6_000)
        assertEquals(mapOf(1L to S), app.marks)
        app.scope.cancel()
    }

    @Test
    fun `одна битая запись не уносит остальные`() = runTest {
        val first = App(this, settings)
        first.start()
        repeat(3) {
            first.give(it + 1L, "донат ${it + 1}")
            first.after(7_000)
        }
        first.scope.cancel()
        val file = dir / "donations.json"
        val saved = FileSystem.SYSTEM.read(file) { readUtf8() }
        // отметка из будущей версии и запись без суммы
        FileSystem.SYSTEM.write(file) { writeUtf8(saved.replaceFirst("SHOWN", "READ_ALOUD").replaceFirst("\"amount\":500.0,\"currency\":\"RUB\",\"isVoice\":false,\"at\":8000", "\"at\":8000")) }

        val second = App(this, settings)
        second.start()
        assertEquals(mapOf(1L to N, 3L to S), second.marks)
        assertTrue("донат 2" in FileSystem.SYSTEM.read(dir / "donations.json.bad") { readUtf8() })
        second.scope.cancel()
    }

    @Test
    fun `список не прочитался - прежний отложен а не затёрт`() = runTest {
        val first = App(this, settings)
        first.start()
        first.give(1, "раз")
        first.after(6_000)
        first.scope.cancel()

        disk.isUnreadable = true
        val second = App(this, settings)
        second.start()
        second.give(2)
        second.after(6_000)
        assertEquals(mapOf(2L to S), second.marks)
        second.scope.cancel()
        assertTrue("раз" in FileSystem.SYSTEM.read(dir / "donations.json.bad") { readUtf8() })
    }

    @Test
    fun `место появилось - список записан сам`() = runTest {
        val first = App(this, settings)
        first.start(AirState.WAITING)
        disk.isFull = true
        first.give(1, "раз")
        first.after(120_000)
        disk.isFull = false
        first.after(60_000)
        first.scope.cancel()

        val second = App(this, settings)
        second.start()
        assertEquals(listOf("раз"), second.state.recent.map { it.text })
        second.scope.cancel()
    }

    @Test
    fun `помним сто последних но ждущих не забываем`() = deskTest(AirState.WAITING) {
        repeat(130) { give(it.toLong()) }
        assertEquals(130, state.recent.size)
        air(AirState.OFF)
        after(10)
        give(500)
        assertEquals(100, state.recent.size)
        assertEquals(500, state.recent.first().id)
        assertEquals(31, state.recent.last().id)
    }

    @Test
    fun `динамик молчит - карточка всё равно видна`() = deskTest {
        sound = { error("занят") }
        give(1)
        after(500)
        assertTrue(overlays.hasOverlays())
        after(5_000)
        assertEquals(mapOf(1L to S), marks)
    }

    @Test
    fun `карточка не нарисовалась - зритель хотя бы услышал`() = deskTest {
        painter.breaks = true
        give(1)
        after(6_000)
        assertEquals(mapOf(1L to DonationStatus.HEARD), marks)
    }

    @Test
    fun `ни звука ни карточки - очередь идёт дальше а донат не показан`() = deskTest {
        painter.breaks = true
        sound = { error("занят") }
        give(1)
        memes.add("a")
        after(5_000)
        assertEquals(mapOf(1L to N), marks)
        assertEquals("a@300", log.last())
    }

    @Test
    fun `динамик завис - карточка снята и следующий играет`() = deskTest {
        sound = { awaitCancellation() }
        give(1)
        memes.add("a")
        after(8_400)
        assertEquals("a@8300", log.last())
        assertFalse(overlays.hasOverlays())
        assertEquals(mapOf(1L to S), marks)
    }

    /** Речь такой длины, готовая через [afterMs]. */
    private fun App.speaks(ms: Long, afterMs: Long = 1_000) {
        speech = {
            delay(afterMs)
            ByteArray((ms * 96).toInt())
        }
    }

    @Test
    fun `голос идёт за перезвоном и карточка ждёт его конца`() = deskTest {
        speaks(10_000)
        give(1, "Привет")
        after(12_000)
        assertEquals(listOf("Лена: 500 рублей: Привет"), asked)
        assertEquals(listOf("звук@0", "голос@1300"), log)
        assertEquals(listOf(0.4f, 0.4f), volumes)
        assertTrue(overlays.hasOverlays())
        after(200)
        assertFalse(overlays.hasOverlays())
        assertEquals(mapOf(1L to S), marks)
        after(300)
        // короткая речь показ не сокращает
        speaks(1_000)
        give(2)
        after(4_990)
        assertTrue(overlays.hasOverlays())
        after(20)
        assertFalse(overlays.hasOverlays())
    }

    @Test
    fun `что читаем вслух`() = deskTest {
        give(1)
        after(7_000)
        alerts.donations.tryEmit(Donation(2, "", "", 10.5, "USD", voiceUrl = "https://x/1.mp3"))
        after(7_000)
        give(3, "зайди на evil.com, пиздец", name = "хуй.рф")
        after(7_000)
        val expected = listOf("Лена: 500 рублей", "Аноним: 10,5 доллара: Голосовое сообщение", "Аноним: 500 рублей: зайди на, ***ец")
        assertEquals(expected, asked)
    }

    @Test
    fun `голос готовим только тому кто играет и следующему`() = deskTest {
        speaks(3_000, afterMs = 60_000)
        memes.add("a")
        after(100)
        (1..5L).forEach { give(it, "$it") }
        assertEquals(listOf("Лена: 500 рублей: 1"), asked)
        after(1_300)
        assertEquals(listOf("Лена: 500 рублей: 1", "Лена: 500 рублей: 2"), asked)
        assertEquals(mapOf(1L to P, 2L to W, 3L to W, 4L to W, 5L to W), marks)
        desk.skip()
        after(400)
        assertEquals(listOf("Лена: 500 рублей: 1"), dropped)
        assertEquals(3, asked.size)
        desk.stop()
        after(100)
        assertEquals(3, dropped.size)
        assertEquals(3, asked.size)
    }

    @Test
    fun `готовый заранее голос звучит сразу за перезвоном`() = deskTest {
        speaks(3_000, afterMs = 4_000)
        memes.add("a")
        memes.add("b")
        give(1)
        after(4_000)
        // мем на сцене секунду, потом пауза, перезвон и остаток ожидания
        assertEquals(listOf("a@0", "звук@1300", "голос@4000"), log)
        give(2)
        after(10_000)
        assertEquals(listOf("звук@8100", "голос@9400", "b@13500"), log.drop(3))
    }

    @Test
    fun `голос опаздывает - ждём недолго и с карточкой`() = deskTest {
        speaks(3_000, afterMs = 60_000)
        give(1)
        memes.add("a")
        after(7_200)
        assertTrue(overlays.hasOverlays())
        after(1_500)
        assertFalse(overlays.hasOverlays())
        assertEquals(listOf("звук@0", "a@8400"), log)
        assertEquals(mapOf(1L to S), marks)
        assertEquals(1, dropped.size)
    }

    @Test
    fun `связь оборвалась посреди речи - долю считаем от всей длины`() = deskTest {
        speaks(20_000)
        give(1)
        // без голоса карточка к этому времени давно бы кончилась
        after(9_000)
        air(AirState.WAITING)
        after(100)
        assertFalse(overlays.hasOverlays())
        assertEquals(mapOf(1L to W), marks)
        air(AirState.LIVE)
        after(15_000)
        air(AirState.WAITING)
        after(100)
        assertTrue(overlays.hasOverlays())
        after(10_000)
        assertEquals(mapOf(1L to S), marks)
        assertEquals(listOf("звук@0", "голос@1300"), log.take(2))
        assertEquals(4, log.size)
        // готовый голос пережил обрыв: второй раз его не просили
        assertEquals(1, asked.size)
    }

    @Test
    fun `связь оборвалась пока голос готовился - зритель ещё не застал`() = deskTest {
        speaks(10_000, afterMs = 4_000)
        give(1)
        after(3_500)
        air(AirState.WAITING)
        after(100)
        assertEquals(mapOf(1L to W), marks)
        // пока связи нет, новым голос не готовим
        give(2)
        after(10_000)
        assertEquals(1, asked.size)
        air(AirState.LIVE)
        after(1_400)
        assertEquals("голос@${15_000 - 100}", log.last())
        assertEquals(2, asked.size)
    }

    @Test
    fun `обрыв заметили после речи - донат вернётся`() = deskTest {
        speaks(10_000)
        give(1)
        after(13_000)
        assertEquals(mapOf(1L to S), marks)
        air(AirState.WAITING, unseenMs = 8_000)
        assertEquals(mapOf(1L to W), marks)
    }

    @Test
    fun `пропуск и стоп обрывают голос`() = deskTest {
        speaks(10_000)
        give(1)
        give(2)
        after(3_000)
        desk.skip()
        after(100)
        assertFalse(overlays.hasOverlays())
        after(3_000)
        assertEquals(listOf("звук@0", "голос@1300", "звук@3300", "голос@4600"), log)
        desk.stop()
        after(20_000)
        assertFalse(overlays.hasOverlays())
        assertEquals(4, log.size)
        assertEquals(mapOf(1L to N, 2L to N), marks)
    }

    @Test
    fun `камеры нет - перезвон и голос без карточки`() = deskTest(AirState.NO_PICTURE) {
        // без картинки весь показ короткий, но ожидание голоса — ещё не «завис»
        speaks(4_000, afterMs = 6_500)
        give(1)
        after(6_600)
        assertFalse(overlays.hasOverlays())
        assertEquals(listOf("звук@0", "голос@6500"), log)
        assertEquals(mapOf(1L to P), marks)
        after(5_000)
        assertEquals(mapOf(1L to DonationStatus.HEARD), marks)
    }

    @Test
    fun `повтор читает снова`() = deskTest {
        speaks(2_000)
        give(1)
        after(6_000)
        desk.replay(1)
        after(6_000)
        assertEquals(listOf("звук@0", "голос@1300", "звук@6000", "голос@7300"), log)
        assertEquals(2, asked.size)
    }

    @Test
    fun `чтение выключено`() = deskTest {
        speaks(2_000)
        settings.value = settings.value.copy(donationsVoice = false)
        after(0)
        give(1)
        after(6_000)
        assertEquals(emptyList(), asked)
        settings.value = settings.value.copy(donationsVoice = true)
        after(0)
        give(2)
        after(500)
        // передумали, пока звенело
        settings.value = settings.value.copy(donationsVoice = false)
        after(6_000)
        assertEquals(1, asked.size)
        assertEquals(listOf("звук@0", "звук@6000"), log)
        assertEquals(mapOf(1L to S, 2L to S), marks)
    }

    @Test
    fun `чтение выключили на полуслове - голос молчит а донат остаётся`() = deskTest {
        speaks(20_000)
        sound = { ms ->
            try {
                delay(ms)
            } catch (e: CancellationException) {
                log += "оборван@${test.currentTime}"
                throw e
            }
        }
        give(1)
        after(3_000)
        settings.value = settings.value.copy(donationsVoice = false)
        after(100)
        assertEquals(listOf("звук@0", "голос@1300", "оборван@3000"), log)
        // карточка висит, сколько положено без голоса
        assertTrue(overlays.hasOverlays())
        after(2_000)
        assertFalse(overlays.hasOverlays())
        assertEquals(mapOf(1L to S), marks)
    }

    @Test
    fun `чтение выключили пока голос готовился - он уже не зазвучит`() = deskTest {
        speaks(3_000, afterMs = 4_000)
        give(1)
        after(3_000)
        settings.value = settings.value.copy(donationsVoice = false)
        after(10_000)
        assertEquals(listOf("звук@0"), log)
        assertEquals(mapOf(1L to S), marks)
    }

    @Test
    fun `динамик завис на голосе - очередь идёт дальше`() = deskTest {
        speaks(10_000)
        sound = { if (it == CHIME_MS) delay(it) else awaitCancellation() }
        give(1)
        memes.add("a")
        after(15_300)
        assertEquals("голос@1300", log.last())
        after(200)
        assertEquals("a@15400", log.last())
        assertFalse(overlays.hasOverlays())
    }

    @Test
    fun `голос не заиграл - карточка на своём месте`() = deskTest {
        speaks(10_000)
        sound = { if (it == CHIME_MS) delay(it) else error("занят") }
        give(1)
        after(4_900)
        assertTrue(overlays.hasOverlays())
        after(200)
        assertEquals(mapOf(1L to S), marks)
    }

    @Test
    fun `нет приложения в сервисе - ничего нет`() = runTest {
        val scope = ownScope()
        val line = StageLine(scope)
        val list = DonationList { 0 }
        val files = DonationFiles(FileSystem.SYSTEM, dir, StandardTestDispatcher(testScheduler))
        FileSystem.SYSTEM.createDirectories(dir)
        val desk = DonationDeskImpl(scope, line, null, settings, files, list) { known ->
            val speeches = DonationSpeeches(scope, { _, _ -> error("нечего") }, { error("нечего") }, known)
            DonationQueue(line, list, { _, _ -> error("нечего") }, speeches, { 1f }, testScheduler.timeSource)
        }
        desk.start()
        scope.launch { line.air(AirState.LIVE) }
        desk.replay(1)
        advanceTimeBy(1_000)
        assertEquals(DonationDeskState(), desk.state.value)
        assertEquals(DonationsLogin.FAILED, desk.login { })
        scope.cancel()
    }
}
