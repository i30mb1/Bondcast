package n7.bondcast.memes

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.overlay.InkBounds
import n7.bondcast.overlay.OverlayCanvas
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayPicture
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.settings.MemePlace
import okio.FileSystem
import okio.SYSTEM
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemePlayerImplTest {

    private val dir = tempDir()
    private val files = MemeFiles(FileSystem.SYSTEM, dir) { Long.MAX_VALUE }
    private val overlays = overlayCompositor()
    private val decoder = FakeDecoder()

    @BeforeTest
    fun open() = FileSystem.SYSTEM.createDirectories(dir)

    @AfterTest
    fun clean() = FileSystem.SYSTEM.deleteRecursively(dir)

    /** Звучит через 60 мс после команды. */
    private inner class FakeSpeaker(private val test: TestScope) : MemeSpeaker {
        var breaks = false
        var volume = 0f

        override fun keepOpen(on: Boolean) = Unit

        override suspend fun play(sound: WavSound, volume: Float, clock: MemeClock) {
            if (breaks) error("динамик молчит")
            this.volume = volume
            val start = test.currentTime + 60
            delay(80)
            clock.start(start * 1_000_000)
            delay(sound.frames / 48L - 20)
        }
    }

    private class FakeCanvas : OverlayCanvas {
        var drawn = ""
        var rect = OverlayRect(0f, 0f, 0f, 0f)

        override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float) {
            drawn = (picture as FakePicture).content
            rect = OverlayRect(left, top, right, bottom)
        }

        override fun save(): Int = 0
        override fun restoreToCount(count: Int) = Unit
        override fun rotate(degrees: Float, px: Float, py: Float) = Unit
        override fun scale(sx: Float, sy: Float, px: Float, py: Float) = Unit
        override fun fillRect(left: Float, top: Float, right: Float, bottom: Float, color: Int) = Unit
        override fun fillRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, color: Int) = Unit
        override fun strokeRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, strokeWidth: Float, color: Int) = Unit
        override fun fillOval(left: Float, top: Float, right: Float, bottom: Float, color: Int) = Unit
        override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = 0f
        override fun inkVerticalBounds(text: String, sizePx: Float, bold: Boolean) = InkBounds(0f, 0f)
        override fun drawTextCentered(text: String, centerX: Float, y: Float, sizePx: Float, bold: Boolean, color: Int) = Unit
    }

    private fun store(bytes: ByteArray): MemeFile = bytes.asMemeFile().also { file ->
        FileSystem.SYSTEM.write(dir / file.sha256) { write(bytes) }
    }

    private fun drawn(size: OverlaySize = OverlaySize(1080, 1920)): FakeCanvas =
        FakeCanvas().also { overlays.drawAll(OverlayFrame(it, size, rotationDegrees = 0, isMirror = false)) }

    private fun assertRect(expected: OverlayRect, actual: OverlayRect) {
        val pairs = listOf(expected.left to actual.left, expected.top to actual.top, expected.right to actual.right, expected.bottom to actual.bottom)
        assertTrue(pairs.all { (a, b) -> abs(a - b) < 0.1f }, "$expected ≠ $actual")
    }

    private fun TestScope.player(speaker: MemeSpeaker, faces: FaceStage? = null) = MemePlayerImpl(
        files, decoder, speaker, overlays, { currentTime * 1_000_000 },
        StandardTestDispatcher(testScheduler), StandardTestDispatcher(testScheduler), faces,
    )

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `картинка идёт по часам звука и снимается в конце`() = runTest {
        val speaker = FakeSpeaker(this)
        val meme = meme("a", 1_000, store(wav(48_000)), store(Pack().bytes())).copy(gainDb = -6f)
        val prepared = player(speaker).prepare(meme)
        // первые кадры распакованы ещё до начала
        after(10)
        assertEquals(listOf("k0", "k1", "k2", "k0"), decoder.decoded)
        assertFalse(overlays.hasOverlays())

        val playing = async { prepared.play(0.5f) }
        after(0)
        assertTrue(overlays.hasOverlays())
        // звука ещё нет — стоит первый кадр
        after(20)
        assertEquals("k0", drawn().drawn)
        after(130)
        assertEquals("k0", drawn().drawn)
        after(15)
        assertEquals("k1", drawn().drawn)
        after(2_000)
        playing.await()
        prepared.close()
        after(1)
        assertFalse(overlays.hasOverlays())
        assertEquals(MemeTimings(soundMs = 60, pictureMs = 20), prepared.timings)
        assertTrue(abs(speaker.volume - 0.25f) < 0.01f)
    }

    @Test
    fun `место меняется пока мем играет`() = runTest {
        val player = player(FakeSpeaker(this))
        val prepared = player.prepare(meme("a", 1_000, null, store(Pack().bytes())))
        val playing = async { prepared.play(1f) }
        after(10)
        val frame = OverlaySize(1920, 1080)
        // само — сверху по центру
        assertRect(OverlayRect(528f, 54f, 1392f, 540f), drawn(frame).rect)
        assertRect(OverlayRect(528f, 54f, 1392f, 540f), overlays.boundsAll(frame)!!)
        player.place(MemePlace(1f, 1f, 0.5f))
        assertRect(OverlayRect(960f, 540f, 1920f, 1080f), drawn(frame).rect)
        after(2_000)
        playing.await()
        prepared.close()
        after(1)
    }

    @Test
    fun `во весь кадр — мимо общего места`() = runTest {
        val player = player(FakeSpeaker(this))
        player.place(MemePlace(0f, 0f, 0.2f))
        val prepared = player.prepare(meme("a", 1_000, null, store(Pack().bytes())).copy(full = true))
        val playing = async { prepared.play(1f) }
        after(10)
        assertRect(OverlayRect(0f, 0f, 1920f, 1080f), drawn(OverlaySize(1920, 1080)).rect)
        after(2_000)
        playing.await()
        prepared.close()
        after(1)
    }

    @Test
    fun `своё место важнее общего`() = runTest {
        val player = player(FakeSpeaker(this))
        val prepared = player.prepare(meme("a", 1_000, null, store(Pack().bytes())).copy(place = MemePlace(1f, 1f, 0.5f)))
        val playing = async { prepared.play(1f) }
        after(10)
        val corner = OverlayRect(960f, 540f, 1920f, 1080f)
        assertRect(corner, drawn(OverlaySize(1920, 1080)).rect)
        // общее двигают — этот мем стоит
        player.place(MemePlace(0f, 0f, 0.2f))
        assertRect(corner, drawn(OverlaySize(1920, 1080)).rect)
        after(2_000)
        playing.await()
        prepared.close()
        after(1)
    }

    @Test
    fun `первый кадр для примера`() = runTest {
        val player = player(FakeSpeaker(this))
        assertEquals("k0", player.firstFrame(meme("a", 1_000, null, store(Pack().bytes())))?.decodeToString())
        assertEquals(null, player.firstFrame(meme("a", 1_000, null, store(ByteArray(50)))))
        assertEquals(null, player.firstFrame(meme("a")))
    }

    @Test
    fun `динамик молчит — картинка идёт по обычным часам`() = runTest {
        val speaker = FakeSpeaker(this).apply { breaks = true }
        val prepared = player(speaker).prepare(meme("a", 1_000, store(wav(48_000)), store(Pack().bytes())))
        val playing = async { prepared.play(1f) }
        after(150)
        assertEquals("k1", drawn().drawn)
        after(849)
        assertTrue(playing.isActive)
        after(1)
        assertTrue(playing.isCompleted)
        assertEquals(null, prepared.timings.soundMs)
        prepared.close()
        after(1)
    }

    @Test
    fun `битая картинка не мешает звуку`() = runTest {
        val prepared = player(FakeSpeaker(this)).prepare(meme("a", 1_000, store(wav(48_000)), store(ByteArray(50))))
        prepared.play(1f)
        assertEquals(MemeTimings(soundMs = 60, pictureMs = null), prepared.timings)
        prepared.close()
        after(1)
    }

    @Test
    fun `ни звука ни картинки — ошибка а не тишина`() = runTest {
        val player = player(FakeSpeaker(this))
        val broken = listOf(
            meme("a", 1_000, store(ByteArray(50)), store(ByteArray(60))),
            meme("a", 1_000, store(ByteArray(50)), null),
            meme("a", 1_000, null, MemeFile("d".repeat(64), 5)),
        )
        broken.forEach { meme ->
            val prepared = player.prepare(meme)
            assertFails { prepared.play(1f) }
            prepared.close()
            after(1)
        }
        assertFalse(overlays.hasOverlays())
    }

    @Test
    fun `эффект на лицах — звук начинается вместе с ним`() = runTest {
        val played = ArrayList<FaceMeme>()
        val stage = FaceStage { meme, onStarted ->
            delay(300)
            played += meme
            onStarted()
            delay(5_000)
        }
        val face = FaceMeme("vomit", everyone = true)
        val prepared = player(FakeSpeaker(this), stage).prepare(meme("a", 5_000, store(wav(48_000)), null).copy(face = face))
        prepared.play(1f)
        assertEquals(5_300, currentTime)
        assertEquals(listOf(face), played)
        assertEquals(MemeTimings(soundMs = 360, pictureMs = 300), prepared.timings)
        prepared.close()
        after(1)
    }

    @Test
    fun `лица нет — ошибка до звука`() = runTest {
        val speaker = FakeSpeaker(this)
        val meme = meme("a", 5_000, store(wav(48_000)), null).copy(face = FaceMeme("vomit", everyone = false))
        val noFace = FaceStage { _, _ -> error("лица нет") }
        for (stage in listOf(noFace, null)) {
            val prepared = player(speaker, stage).prepare(meme)
            assertFails { prepared.play(1f) }
            assertEquals(MemeTimings(), prepared.timings)
            prepared.close()
            after(1)
        }
        assertEquals(0f, speaker.volume)
    }

    @Test
    fun `в эфире память под кадры переживает мем`() = runTest {
        val player = player(FakeSpeaker(this))
        val meme = meme("a", 1_000, null, store(Pack().bytes()))
        player.keepReady(true)
        repeat(3) {
            val prepared = player.prepare(meme)
            prepared.play(1f)
            prepared.close()
            after(1)
        }
        assertEquals(4, decoder.blanks)
        player.keepReady(false)
        after(1)
        player.prepare(meme).apply {
            after(1)
            close()
        }
        after(1)
        assertEquals(8, decoder.blanks)
    }
}
