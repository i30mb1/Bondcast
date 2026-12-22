package n7.srtla.model

import n7.srtla.TestPackets
import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.InputRate
import n7.srtla.abr.LinkLoad
import n7.srtla.abr.LinksSignal
import n7.srtla.abr.SendPace
import n7.srtla.abr.Sparing
import n7.srtla.abr.abrController
import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.protocol.SrtlaCodec
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import n7.srtla.scheduler.WindowParams
import kotlin.random.Random

/** Сколько байт TS несёт один SRT-пакет звука и сколько звука в нём. */
internal class Sound(val name: String, val bytes: Int, frames: Double) {
    val everyMs = frames * 1024 / 44.1

    companion object {
        val NORMAL = Sound("128", 564, 1.0)

        /** Кадр вместе с заголовками влезает в один TS-пакет. */
        val THIN = Sound("48", 188, 1.0)
    }
}

/** Чем телефон может отличаться от ожидаемого: проверка, держится ли правило. */
internal data class VoiceRig(
    val thin: Sound = Sound.THIN,
    /** Как кодер видео слушается битрейта; null — только перебирает, см. [Camera]. */
    val encoder: PhoneEncoder? = PhoneEncoder.obedient,
    /** Кадр замершей картинки: почти все блоки пропущены. */
    val stillBytes: Double = 120.0,
    /** Как часто libsrt обновляет счётчики. На iPhone — раз в секунду, а очереди линков приложение и там видит каждые 200 мс. */
    val statsEveryMs: Int = 200,
    /** Темп отправки ограничиваем мы (INPUTBW). На iPhone до него не дотянуться: всё, что дал кодер, сразу уходит. */
    val paced: Boolean = true,
)

internal class VoiceResult(
    /** Доля звука, дошедшего вовремя, %. */
    val audio: Double, val gaps: Double, val longGaps: Double, val gapMean: Double, val gapMax: Double, val broken: Double, val cleanFps: Double,
    val frozen: Double, val freezeMax: Double, val video: Double, val target: Double, val thin: Double, val switches: Double, val queue: Double,
    val late: Double,
    /** Доля снятого видео, дошедшего вовремя, %. */
    val videoPercent: Double = 100.0,
    /** Сколько раз в минуту снижали битрейт. */
    val cuts: Double = 0.0,
    /** Средняя очередь в сети, мс. */
    val queueMs: Double = 0.0,
    /** Средний RTT, мс. */
    val rttMs: Double = 0.0,
    /** Сколько раз полный звук вернулся меньше чем на [SHORT_SOUND_SECONDS] секунд: такое переключение слышно зря. */
    val shortSound: Double = 0.0,
)

private const val SHORT_SOUND_SECONDS = 30

/**
 * Бондинг в виртуальном времени с шагом 1 мс: планировщик и автобитрейт настоящие, а сети, srtla-приёмник
 * и SRT с обеих сторон — упрощённые. Повторы, допуск перестановки и выброс опоздавшего — как на сервере.
 */
internal class VoiceModel(
    private val specs: List<LinkSpec>,
    params: WindowParams,
    seed: Int,
    private val seconds: Int,
    private val camera: Camera,
    private val config: AbrConfig,
    private val voiceFirst: Boolean,
    private val rig: VoiceRig = VoiceRig(),
    /** Ход прогона, строка на замер автобитрейта: разобраться, почему вышло так. */
    private val trace: ((String) -> Unit)? = null,
    private val startKbps: Int = config.startKbps,
) : SchedulerActionSink {
    private val random = Random(seed)
    private val up = specs.map { ModelPipe(it, limited = true, random, UDP_IP) }
    private val down = specs.map { ModelPipe(it, limited = false, random, UDP_IP) }
    private val scheduler = SrtlaScheduler(ByteArray(PacketType.SRTLA_ID_LEN) { it.toByte() }, params)
    private var nowMs = 0.0

    /** Эфир идёт с первой секунды, а если сеть далёкая — когда она зарегистрируется: раньше приложение не подключается. */
    private var startMs = Int.MAX_VALUE

    /** Сколько ждёт приёмник: сервер держит своих 1500 мс, а настройка телефона может только прибавить. */
    private val serverMs = maxOf(SERVER_LATENCY_MS, config.latencyMs)
    private val nanos get() = (nowMs * 1e6).toLong() + 1_000_000_000L

    private val maxPackets = seconds * (maxOf(MAX_KBPS, config.maxKbps) / 8 * 1000 / PAYLOAD * 3 + 200)
    private val bytesOf = IntArray(maxPackets)
    private val isSoundOf = BooleanArray(maxPackets)
    private val bornAt = DoubleArray(maxPackets)
    private val frameOf = IntArray(maxPackets)

    /** Картинка стоит, и этот кадр в кодер не подавали. */
    private val frameSkipped = ArrayList<Boolean>()
    private val frameFirst = ArrayList<Int>()
    private val soundMsOf = DoubleArray(maxPackets)

    private var encoded = 0

    /** Сколько кодеры отдали с начала эфира. */
    private var inputBytes = 0L
    private var sent = 0
    private var acked = 0
    private val repeatQueue = ArrayDeque<Int>()
    private val repeatQueued = BooleanArray(maxPackets)
    private var losses = 0
    private var senderDrops = 0
    private var rttMs = 100.0
    private val packet = ByteArray(PAYLOAD + 16)
    private var stats = Stats(0, 0, 0, 0, 0)

    private class Stats(val rttMs: Int, val bufferMs: Int, val bytes: Long, val losses: Int, val drops: Int)

    /** Что сервер подтвердил вовремя; выброшенное сюда не входит — как в ConfirmedBytes приложения. */
    private var confirmedBytes = 0L

    private val got = BooleanArray(maxPackets)
    private val missed = BooleanArray(maxPackets)
    private val lostSince = DoubleArray(maxPackets) { -1.0 }
    private val nakAt = DoubleArray(maxPackets) { -1e9 }
    private var received = 0
    private var highest = -1
    private var clockOffset = Double.MAX_VALUE
    private val batches = Array(specs.size) { IntArray(10) }
    private val batchSizes = IntArray(specs.size)
    private val ackSentAt = DoubleArray(1 shl 12)
    private var ackSerial = 0
    private var nakSerial = 1

    private val linkBytes = LongArray(specs.size)

    override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
        linkBytes[linkId] += length.toLong()
        up[linkId].offer(data, length, nowMs)
        return true
    }

    override fun sendToLocal(data: ByteArray, length: Int) {
        when (SrtInspector.srtType(data, length)) {
            PacketType.SRT_ACK -> {
                val upTo = SrtInspector.srtAckLastAck(data, length)
                while (acked < upTo) confirmedBytes += bytesOf[acked++] + HEADERS
                rttMs = readU32(data, 20) / 1000.0
                val reply = ByteArray(16)
                TestPackets.putU16(reply, 0, SRT_ACKACK)
                data.copyInto(reply, 4, 4, 8)
                scheduler.onEvent(SchedulerEvent.LocalSrtPacket(reply, reply.size), nanos, this)
            }

            PacketType.SRT_NAK -> for (seq in SrtInspector.nakLostSeqnums(data, length)) {
                if (seq < acked) continue
                losses++
                if (!repeatQueued[seq]) {
                    repeatQueued[seq] = true
                    repeatQueue.add(seq)
                }
            }
        }
    }

    fun run(): VoiceResult {
        specs.indices.forEach { scheduler.onEvent(SchedulerEvent.LinkUp(it, Transport.CELLULAR), nanos, this) }
        val abr = abrController(config, voiceFirst)
        abr.reset(startKbps)
        var sparing = Sparing.None
        var sound = Sound.NORMAL
        val signal = LinksSignal()
        val input = InputRate()
        val pace = SendPace().apply { onBitrate(startKbps, nanos) }
        var target = startKbps
        var extra = 0.0
        var credit = 0.0
        var encoderCredit = 0.0
        var frame = 0
        var sinceKey = GOP
        val frameKey = ArrayList<Boolean>()
        val frameStill = ArrayList<Boolean>()
        var soundAt = 0.0
        var soundSec = 0.0
        val rateBytes = LongArray(specs.size)
        val rateKbps = IntArray(specs.size)
        var targetSum = 0.0
        var samples = 0
        var thinTicks = 0
        var switches = 0
        var fullSinceMs = -1
        var shortSound = 0
        var cuts = 0
        var queueSum = 0.0
        var rttSum = 0.0
        var writes = 0

        while (nowMs < seconds * 1000.0) {
            nowMs += 1.0
            val ms = nowMs.toInt()
            for (id in specs.indices) {
                up[id].step(nowMs) { onServerPacket(id, it) }
                down[id].step(nowMs) { scheduler.onEvent(SchedulerEvent.LinkPacket(id, it, it.size), nanos, this) }
            }
            serverTimers(ms)
            if (startMs == Int.MAX_VALUE && ms >= 1_000 && (ms >= 10_000 || specs.indices.any(scheduler::isActive))) {
                startMs = ms
                soundAt = ms.toDouble()
            }
            if (ms > startMs) {
                while (ms >= soundAt + sound.everyMs) {
                    soundAt += sound.everyMs
                    soundMsOf[encoded.coerceAtMost(maxPackets - 1)] = sound.everyMs
                    encode(sound.bytes, isSound = true, frame = frame)
                    if (++writes % PAT_PERIOD == 0) repeat(2) { encode(TS, isSound = false, frame = -1) }
                }
                if (ms >= startMs + frame * 1000.0 / FPS) {
                    // ключевой кадр впятеро больше обычного, средний поток равен заданному
                    val still = sparing.stillPicture
                    val idle = still && frame % STILL_EVERY != 0
                    val key = !idle && sinceKey >= GOP
                    // кодер считает ключевые по поданным кадрам, а не по часам
                    if (!idle) sinceKey = if (key) 1 else sinceKey + 1
                    frameStill.add(still)
                    frameKey.add(key)
                    encoderCredit = camera.videoKbps(nowMs / 1000, target, extra) * 125.0 / FPS * GOP / (GOP + KEY_WEIGHT - 1) * (if (key) KEY_WEIGHT else 1)
                    if (still && !key) encoderCredit = rig.stillBytes
                    frameSkipped.add(idle)
                    frameFirst.add(encoded)
                    if (!idle) {
                        if (key) repeat(2) { encode(TS, isSound = false, frame = frame) }
                        // кадр режется на TS-пакеты целиком, и последний SRT-пакет кадра короткий
                        var ts = kotlin.math.ceil((encoderCredit + 22) / 184).toInt()
                        while (ts > 0) {
                            val n = minOf(7, ts)
                            encode(n * TS, isSound = false, frame = frame)
                            ts -= n
                        }
                        writes++
                    }
                    frame++
                }
                credit = if (rig.paced) minOf(credit + (pace.kbps + AUDIO_KBPS) * APP_PACE_HEADROOM / 8, 3.0 * PAYLOAD) else 1e9
                while (credit > 0) {
                    val seq = repeatQueue.removeFirstOrNull()
                    if (seq != null) {
                        repeatQueued[seq] = false
                        if (seq < acked) continue
                        send(seq, repeat = true)
                        credit -= bytesOf[seq] + HEADERS
                    } else if (sent < encoded) {
                        credit -= bytesOf[sent] + HEADERS
                        send(sent++, repeat = false)
                    } else {
                        break
                    }
                }
                while (acked < encoded && nowMs - bornAt[acked] > serverMs + 20) {
                    if (acked == sent) sent++
                    acked++
                    senderDrops++
                }
            }
            if (ms % 200 == 0) {
                scheduler.onEvent(SchedulerEvent.Tick(nanos), nanos, this)
                if (ms % 1000 == 0) for (id in specs.indices) {
                    rateKbps[id] = ((linkBytes[id] - rateBytes[id]) * 8 / 1000).toInt()
                    rateBytes[id] = linkBytes[id]
                }
                if (startMs != Int.MAX_VALUE && ms > startMs + 400) {
                    signal.update(specs.indices.map { LinkLoad(it, scheduler.isAlive(it, nanos), rateKbps[it], scheduler.queueMsOf(it, nanos), scheduler.isSpare(it)) })
                    if (ms % rig.statsEveryMs == 0) stats = Stats(rttMs.toInt().coerceAtLeast(1), if (acked < encoded) (nowMs - bornAt[acked]).toInt() else 0, confirmedBytes, losses, senderDrops)
                    val buffer = stats.bufferMs
                    val sample = AbrSample(
                        nanos, stats.rttMs, buffer, stats.bytes, stats.losses, stats.drops,
                        linkQueueMs = signal.queueMs, lostShare = signal.lostShare, freeLink = signal.freeLink,
                        thinAudio = sound !== Sound.NORMAL,
                    )
                    val was = sound
                    val decision = abr.onSample(sample)
                    sparing = decision.sparing
                    sound = if (sparing.thinAudio) rig.thin else Sound.NORMAL
                    if (sound !== was) {
                        switches++
                        if (sound === Sound.NORMAL) fullSinceMs = ms else if (fullSinceMs >= 0 && ms - fullSinceMs < SHORT_SOUND_SECONDS * 1000) shortSound++
                    }
                    trace?.invoke(
                        "%6.1f с сеть %s задано %4d → %4d %-28s rtt %5.0f буфер %4d очередь %5d %s%s отдано %d надбавка %.2f".format(
                            nowMs / 1000, specs.map { it.kbps(nowMs / 1000).toInt() }, target, decision.targetKbps, decision.reason,
                            rttMs, buffer, signal.queueMs, sound.name, if (sparing.stillPicture) " стоит" else "", input.kbps, decision.qualityExtra,
                        ),
                    )
                    target = decision.targetKbps
                    extra = decision.qualityExtra
                    input.onTotal(inputBytes, nanos)
                    pace.onStats(buffer, stats.rttMs, nanos, input.kbps)
                    if (decision.changed) pace.onBitrate(target, nanos)
                    targetSum += target
                    samples++
                    if (sound !== Sound.NORMAL) thinTicks++
                    if (decision.changed && decision.reason.startsWith("down")) cuts++
                    queueSum += signal.queueMs
                    rttSum += stats.rttMs
                }
            }
        }
        // последние две секунды ещё в пути, по ним судить рано
        val until = (seconds - 2) * 1000.0
        val end = (0 until encoded).indexOfFirst { bornAt[it] > until }.let { if (it < 0) encoded else it }
        fun ok(i: Int) = got[i] && !missed[i]
        var soundAll = 0.0
        var soundOk = 0.0
        val gaps = ArrayList<Double>()
        var gap = 0.0
        val soundBySecond = DoubleArray(seconds + 1)
        for (i in 0 until end) if (isSoundOf[i]) {
            val len = soundMsOf[i]
            soundAll += len
            if (ok(i)) {
                soundOk += len
                soundBySecond[(bornAt[i] / 1000).toInt()] += len
                if (gap > 0) gaps.add(gap)
                gap = 0.0
            } else {
                gap += len
            }
        }
        if (gap > 0) gaps.add(gap)
        // кадры: чистый, битый (что-то показали, но не то) и пропущенный (стоит прежний)
        var clean = 0
        var broken = 0
        var frames = 0
        var lastClean = startMs.toDouble()
        var freeze = 0.0
        var frozen = 0.0
        var chain = false
        var lastSeen = startMs.toDouble()
        var silent = 0.0
        var videoBits = 0.0
        var shotBytes = 0.0
        var arrivedBytes = 0.0
        for (f in 0 until frameFirst.size) {
            val at = startMs + f * 1000.0 / FPS
            if (at > until) break
            frames++
            if (frameKey[f]) chain = true
            if (frameSkipped[f]) continue
            val range = (frameFirst[f] until (if (f + 1 < frameFirst.size) frameFirst[f + 1] else encoded)).filter { !isSoundOf[it] && frameOf[it] == f }
            val good = range.count(::ok)
            shotBytes += range.sumOf { bytesOf[it] }
            arrivedBytes += range.sumOf { if (ok(it)) bytesOf[it] else 0 }
            if (good == range.size) {
                if (at - lastSeen > 400) silent += at - lastSeen
                lastSeen = at
            }
            if (frameStill[f]) {
                if (good < range.size) chain = false
                continue
            }
            if (chain && good == range.size) {
                clean++
                videoBits += range.sumOf { bytesOf[it] } * 8.0
                if (at - lastClean > 500) frozen += at - lastClean
                freeze = maxOf(freeze, at - lastClean)
                lastClean = at
            } else {
                chain = false
                if (good > 0) broken++
            }
        }
        if (until - lastClean > 500) frozen += until - lastClean
        freeze = maxOf(freeze, until - lastClean)
        if (until - lastSeen > 400) silent += until - lastSeen
        val total = until - startMs
        return VoiceResult(
            audio = soundOk * 100 / soundAll,
            gaps = gaps.size * 60_000.0 / total,
            longGaps = gaps.count { it >= 200 } * 60_000.0 / total,
            gapMean = if (gaps.isEmpty()) 0.0 else gaps.average(),
            gapMax = gaps.maxOrNull() ?: 0.0,
            broken = broken * 100.0 / FPS * 1000 / total,
            cleanFps = clean * 1000.0 / total,
            frozen = frozen * 100 / total,
            freezeMax = freeze / 1000,
            video = videoBits / total,
            target = targetSum / samples,
            thin = thinTicks * 100.0 / samples,
            switches = switches.toDouble(),
            queue = silent * 100 / total,
            late = soundBySecond.copyOfRange(maxOf(0, seconds - 32), seconds - 2).sum() / 300,
            videoPercent = if (shotBytes == 0.0) 100.0 else arrivedBytes * 100 / shotBytes,
            cuts = cuts * 300.0 / samples,
            queueMs = queueSum / samples,
            rttMs = rttSum / samples,
            shortSound = shortSound.toDouble(),
        )
    }

    private fun encode(bytes: Int, isSound: Boolean, frame: Int) {
        if (encoded >= maxPackets) return
        bornAt[encoded] = nowMs
        bytesOf[encoded] = bytes
        inputBytes += bytes
        isSoundOf[encoded] = isSound
        frameOf[encoded++] = frame
    }

    private fun send(seq: Int, repeat: Boolean) {
        TestPackets.putU32(packet, 0, seq)
        TestPackets.putU32(packet, 8, (bornAt[seq] * 1000).toInt())
        packet[4] = if (repeat) 0x04 else 0
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(packet, bytesOf[seq] + 16), nanos, this)
    }

    private fun onServerPacket(link: Int, data: ByteArray) {
        fun reply(answer: ByteArray) = down[link].offer(answer, answer.size, nowMs)
        val type = SrtInspector.srtType(data, data.size)
        when {
            type == PacketType.SRTLA_REG1 -> {
                val id = TestPackets.receiverId(data.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN))
                groups.add(id)
                reply(TestPackets.reg2(id))
            }
            type == PacketType.SRTLA_REG2 -> {
                val id = data.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN)
                reply(if (groups.any(id::contentEquals)) TestPackets.reg3() else TestPackets.regNgp())
            }
            type == PacketType.SRTLA_KEEPALIVE -> reply(data)
            type == SRT_ACKACK -> {
                val measured = nowMs - ackSentAt[readU32(data, 4) % ackSentAt.size]
                serverRtt = if (serverRtt == 0.0) measured else serverRtt * 7 / 8 + measured / 8
            }

            SrtInspector.srtDataSeqnum(data, data.size) >= 0 -> {
                val seq = SrtInspector.srtDataSeqnum(data, data.size)
                batches[link][batchSizes[link]++] = seq
                if (batchSizes[link] == 10) {
                    batchSizes[link] = 0
                    reply(TestPackets.srtlaAck(*batches[link]))
                }
                onData(seq)
            }
        }
    }

    private var serverRtt = 0.0
    private val groups = ArrayList<ByteArray>()

    private fun onData(seq: Int) {
        clockOffset = minOf(clockOffset, nowMs - bornAt[seq])
        if (seq < received) return
        got[seq] = true
        // без дыр SRT отдаст и пакет, опоздавший на полминуты, но показывать его уже поздно
        if (nowMs > bornAt[seq] + clockOffset + serverMs) missed[seq] = true
        if (seq > highest) {
            for (hole in highest + 1 until seq) if (!got[hole]) lostSince[hole] = nowMs
            highest = seq
        }
    }

    private fun serverTimers(ms: Int) {
        while (true) {
            while (received <= highest && got[received]) received++
            if (received > highest) break
            // показать пора следующий дошедший пакет, а дыра так и не закрылась
            val next = (received..highest).first { got[it] }
            if (nowMs < bornAt[next] + clockOffset + serverMs) break
            for (hole in received until next) missed[hole] = true
            received = next
        }
        if (highest < 0) return
        if (ms % 10 == 0) {
            val ack = ByteArray(44)
            TestPackets.putU16(ack, 0, PacketType.SRT_ACK)
            ackSerial++
            ackSentAt[ackSerial % ackSentAt.size] = nowMs
            TestPackets.putU32(ack, 4, ackSerial)
            TestPackets.putU32(ack, 16, received)
            TestPackets.putU32(ack, 20, ((if (serverRtt == 0.0) 100.0 else serverRtt) * 1000).toInt())
            for (pipe in down) pipe.offer(ack, ack.size, nowMs)
        }
        if (ms % 10 == 5) {
            val lost = (received..highest)
                .filter { !got[it] && nowMs - lostSince[it] >= REORDER_MS && nowMs - nakAt[it] >= maxOf(NAK_REPEAT_MS, serverRtt * 1.5) }
                .take(300)
            if (lost.isEmpty()) return
            val nak = TestPackets.srtNakSingle(*lost.toIntArray())
            TestPackets.putU32(nak, 8, nakSerial++)
            for (seq in lost) nakAt[seq] = nowMs
            for (pipe in down) pipe.offer(nak, nak.size, nowMs)
        }
    }

    private fun readU32(data: ByteArray, at: Int): Int =
        (0..3).fold(0) { value, i -> (value shl 8) or (data[at + i].toInt() and 0xFF) }

    private companion object {
        const val SRT_ACKACK = 0x8006
        const val TS = 188
        const val HEADERS = 44

        /** Сеть везёт и их: у коротких пакетов звука это заметная доля. */
        const val UDP_IP = 28
        const val PAT_PERIOD = 40
        const val PAYLOAD = 1_316
        const val MAX_KBPS = 4_500
        const val AUDIO_KBPS = 128

        /** Запас темпа как в приложении: 15 % поверх битрейта и четверть OHEADBW. */
        const val APP_PACE_HEADROOM = 1.15 * 1.25
        const val SERVER_LATENCY_MS = 1_500
        const val REORDER_MS = 250
        const val NAK_REPEAT_MS = 150.0
        const val FPS = 24
        const val GOP = 48
        const val KEY_WEIGHT = 5

        /** Замершую картинку кодер получает 8 раз в секунду. */
        const val STILL_EVERY = 3
    }
}
