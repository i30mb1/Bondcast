package n7.srtla.model

import n7.srtla.TestPackets
import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.InputRate
import n7.srtla.abr.LinkLoad
import n7.srtla.abr.LinksSignal
import n7.srtla.abr.SendPace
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

internal class ModelResult(
    /** Что зритель получил вовремя, кбит/с в среднем. */
    val watchedKbps: Double,
    val targetKbps: Double,
    /** Пакеты, которых зритель не дождался. */
    val missed: Int,
    /** Секунды с битой картинкой: от потери до следующего ключевого кадра. */
    val brokenSec: Double,
    /** Наибольшее отставание буфера отправки, мс. */
    val maxBufferMs: Int,
    val repeats: Int,
    val cuts: Int,
    /** Сколько времени линк был в запасе, %. */
    val sparePercent: List<Int>,
    val linkKbps: List<Int>,
    /** Сколько звука дошло вовремя, %. */
    val audioPercent: Double = 100.0,
    /** Сколько видео дошло вовремя, кбит/с в среднем. */
    val videoKbps: Double = 0.0,
    /** Сколько видео из снятого дошло вовремя, %. */
    val videoPercent: Double = 100.0,
    /** Дольше всего пакет пролежал в очереди сети, мс. */
    val maxQueueMs: Int = 0,
    /** Дольше всего подряд битрейт простоял на дне, с. */
    val stuckSec: Double = 0.0,
) {
    fun street() = "видео %4.0f кбит/с (%3.0f %%) звук %5.1f %% битых %5.1f с очередь %5d мс задано %4.0f снижений %3d".format(
        videoKbps, videoPercent, audioPercent, brokenSec, maxQueueMs, targetKbps, cuts,
    )

    override fun toString() = "смотрят %4.0f задано %4.0f не дошло %5d битых %5.1f с буфер %4d повторов %5d снижений %3d запас %s кбит/с %s".format(
        watchedKbps, targetKbps, missed, brokenSec, maxBufferMs, repeats, cuts, sparePercent, linkKbps,
    )
}

/**
 * Бондинг в виртуальном времени с шагом 1 мс: планировщик и автобитрейт настоящие, а сети, srtla-приёмник
 * и SRT с обеих сторон — упрощённые. Повторы, допуск перестановки и выброс опоздавшего — как на сервере.
 */
internal class BondModel(
    private val specs: List<LinkSpec>,
    params: WindowParams,
    seed: Int,
    private val seconds: Int = 90,
    /** Камера со звуком и неровным кодером. null — ровно столько видео, сколько задано, и без звука. */
    private val camera: Camera? = null,
    private val config: AbrConfig = AbrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000),
    /** false — обычный SRT по одной сети: про очередь в линках автобитрейт ничего не знает. */
    private val bonding: Boolean = true,
    /** false — темп отправки верит заданному битрейту, как до 20.12.2026. */
    private val measuredInput: Boolean = true,
    /** Ход прогона, строка на замер автобитрейта: разобраться, почему вышло так. */
    private val trace: ((String) -> Unit)? = null,
    /** Каждое решение автобитрейта: секунда эфира, заданный битрейт и очередь линков — для того, кто решает рядом с ним. */
    private val onDecision: ((seconds: Double, targetKbps: Int, queueMs: Int) -> Unit)? = null,
) : SchedulerActionSink {
    private val random = Random(seed)
    private val up = specs.map { ModelPipe(it, limited = true, random) }
    private val down = specs.map { ModelPipe(it, limited = false, random) }
    private val scheduler = SrtlaScheduler(ByteArray(PacketType.SRTLA_ID_LEN) { it.toByte() }, params)
    private var nowMs = 0.0

    /** Эфир идёт с первой секунды, а если сеть далёкая — когда она зарегистрируется: раньше приложение не подключается. */
    private var startMs = Int.MAX_VALUE

    /** Сколько ждёт приёмник: сервер держит своих 1500 мс, а настройка телефона может только прибавить. */
    private val serverMs = maxOf(SERVER_LATENCY_MS, config.latencyMs)
    private val nanos get() = (nowMs * 1e6).toLong() + 1_000_000_000L

    private val maxPackets = seconds * maxOf(MAX_KBPS, config.maxKbps) / 8 * 1000 / PAYLOAD * 3
    private val bytesOf = IntArray(maxPackets)
    private val sound = BooleanArray(maxPackets)
    private val bornAt = DoubleArray(maxPackets)
    private val gopOf = IntArray(maxPackets)

    private var encoded = 0
    private var encodedBytes = 0L
    private var sent = 0
    private var acked = 0
    private val repeatQueue = ArrayDeque<Int>()
    private val repeatQueued = BooleanArray(maxPackets)
    private var losses = 0
    private var repeats = 0
    private var senderDrops = 0
    private var rttMs = 100.0
    private val packet = ByteArray(PAYLOAD + 16)

    /** Что сервер подтвердил вовремя; выброшенное сюда не входит — как в ConfirmedBytes приложения. */
    private var confirmedBytes = 0L
    private var maxQueueMs = 0.0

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
                while (acked < upTo) confirmedBytes += bytesOf[acked++]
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

    fun run(): ModelResult {
        specs.indices.forEach { scheduler.onEvent(SchedulerEvent.LinkUp(it, Transport.CELLULAR), nanos, this) }
        val abr = abrController(config) {}.apply { reset(config.startKbps) }
        val signal = LinksSignal()
        val pace = SendPace().apply { onBitrate(config.startKbps, nanos) }
        val input = InputRate()
        var target = config.startKbps
        var extra = 0.0
        var credit = 0.0
        var encoderCredit = 0.0
        var frame = 0
        var soundFrame = 0
        val rateBytes = LongArray(specs.size)
        val rateKbps = IntArray(specs.size)
        val spareTicks = IntArray(specs.size)
        var targetSum = 0.0
        var samples = 0
        var cuts = 0
        var maxBuffer = 0
        var low = 0
        var longestLow = 0

        while (nowMs < seconds * 1000.0) {
            nowMs += 1.0
            val ms = nowMs.toInt()
            for (id in specs.indices) {
                up[id].step(nowMs) { onServerPacket(id, it) }
                down[id].step(nowMs) { scheduler.onEvent(SchedulerEvent.LinkPacket(id, it, it.size), nanos, this) }
            }
            serverTimers(ms)
            if (startMs == Int.MAX_VALUE && ms >= 1_000 && (ms >= 10_000 || specs.indices.any(scheduler::isActive))) startMs = ms
            if (ms > startMs) {
                if (camera != null && ms >= startMs + soundFrame * SOUND_FRAME_MS) {
                    soundFrame++
                    encode(SOUND_BYTES, isSound = true, gop = frame / GOP)
                }
                if (ms >= startMs + frame * 1000.0 / FPS) {
                    // ключевой кадр впятеро больше обычного, средний поток равен заданному
                    val key = frame % GOP == 0
                    encoderCredit += (camera?.videoKbps(nowMs / 1000, target, extra) ?: target.toDouble()) * 125.0 / FPS * GOP / (GOP + KEY_WEIGHT - 1) * (if (key) KEY_WEIGHT else 1)
                    while (encoderCredit > 0 && encoded < maxPackets) {
                        encoderCredit -= PAYLOAD
                        encode(PAYLOAD, isSound = false, gop = frame / GOP)
                    }
                    frame++
                }
                credit = minOf(credit + (if (camera == null) pace.kbps * PACE_HEADROOM else (pace.kbps + AUDIO_KBPS) * APP_PACE_HEADROOM) / 8, 3.0 * PAYLOAD)
                while (credit > 0) {
                    val seq = repeatQueue.removeFirstOrNull()
                    if (seq != null) {
                        repeatQueued[seq] = false
                        if (seq < acked) continue
                        repeats++
                        send(seq, repeat = true)
                        credit -= bytesOf[seq]
                    } else if (sent < encoded) {
                        credit -= bytesOf[sent]
                        send(sent++, repeat = false)
                    } else {
                        break
                    }
                }
                while (acked < encoded && nowMs - bornAt[acked] > serverMs + 20) {
                    // libsrt выбрасывает и то, что ещё не отправлял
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
                    specs.indices.forEach { if (scheduler.isSpare(it)) spareTicks[it]++ }
                    signal.update(specs.indices.map { LinkLoad(it, scheduler.isAlive(it, nanos), rateKbps[it], scheduler.queueMsOf(it, nanos), scheduler.isSpare(it)) })
                    val buffer = if (acked < encoded) (nowMs - bornAt[acked]).toInt() else 0
                    maxBuffer = maxOf(maxBuffer, buffer)
                    val decision = abr.onSample(
                        AbrSample(
                            nanos, rttMs.toInt().coerceAtLeast(1), buffer, confirmedBytes, losses, senderDrops,
                            linkQueueMs = if (bonding) signal.queueMs else 0,
                            lostShare = if (bonding) signal.lostShare else 0.0,
                            freeLink = bonding && signal.freeLink,
                        ),
                    )
                    trace?.invoke(
                        "%6.1f с сеть %s задано %4d → %4d %-28s кодер %4d темп %5d rtt %5.0f буфер %4d очередь %5d повторов %d".format(
                            nowMs / 1000, specs.map { it.kbps(nowMs / 1000).toInt() }, target, decision.targetKbps, decision.reason,
                            input.kbps, pace.kbps, rttMs, buffer, signal.queueMs, repeats,
                        ),
                    )
                    if (decision.targetKbps < target) cuts++
                    target = decision.targetKbps
                    onDecision?.invoke(nowMs / 1000, target, if (bonding) signal.queueMs else 0)
                    extra = decision.qualityExtra
                    input.onTotal(encodedBytes, nanos)
                    pace.onStats(buffer, rttMs.toInt(), nanos, if (camera == null || !measuredInput) 0 else input.kbps)
                    if (decision.changed) pace.onBitrate(target, nanos)
                    targetSum += target
                    low = if (target <= config.floorKbps) low + 1 else 0
                    longestLow = maxOf(longestLow, low)
                    samples++
                }
            }
        }
        // последние две секунды ещё в пути, по ним судить рано
        val end = (0 until encoded).indexOfFirst { bornAt[it] > (seconds - 2) * 1000.0 }.let { if (it < 0) encoded else it }
        val lost = (0 until end).filter { !got[it] || missed[it] }
        return ModelResult(
            watchedKbps = (end - lost.size) * PAYLOAD * 8.0 / ((seconds - 2) * 1000.0 - startMs),
            targetKbps = targetSum / samples,
            missed = lost.size,
            brokenSec = lost.filter { !sound[it] }.groupBy { gopOf[it] }.values.sumOf { seqs ->
                val first = seqs.first()
                val gopStart = startMs + gopOf[first] * GOP * 1000.0 / FPS
                (GOP * 1000.0 / FPS - (bornAt[first] - gopStart)).coerceAtLeast(0.0) / 1000
            },
            maxBufferMs = maxBuffer,
            repeats = repeats,
            cuts = cuts,
            sparePercent = spareTicks.map { it * 100 / samples },
            linkKbps = linkBytes.map { (it * 8 / 1000 / seconds).toInt() },
            audioPercent = percent(end, lost, isSound = true),
            videoPercent = percent(end, lost, isSound = false),
            videoKbps = ((0 until end).sumOf { if (sound[it]) 0 else bytesOf[it] } - lost.sumOf { if (sound[it]) 0 else bytesOf[it] }) *
                8.0 / ((seconds - 2) * 1000.0 - startMs),
            maxQueueMs = maxQueueMs.toInt(),
            stuckSec = longestLow / 5.0,
        )
    }

    private fun percent(end: Int, lost: List<Int>, isSound: Boolean): Double {
        val all = (0 until end).count { sound[it] == isSound }
        return if (all == 0) 100.0 else 100.0 - lost.count { sound[it] == isSound } * 100.0 / all
    }

    private fun encode(bytes: Int, isSound: Boolean, gop: Int) {
        if (encoded >= maxPackets) return
        bornAt[encoded] = nowMs
        bytesOf[encoded] = bytes
        encodedBytes += bytes + HEADER
        sound[encoded] = isSound
        gopOf[encoded++] = gop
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
                maxQueueMs = maxOf(maxQueueMs, up[link].lastWaitMs)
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
        if (camera != null && nowMs > bornAt[seq] + clockOffset + serverMs) missed[seq] = true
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
        const val PAYLOAD = 1_316
        const val HEADER = 44
        const val MAX_KBPS = 4_500

        /** Кадр AAC в трёх TS-пакетах: короткий пакет 47 раз в секунду. */
        const val SOUND_BYTES = 564
        const val SOUND_FRAME_MS = 1024 / 48.0
        const val AUDIO_KBPS = 128

        /** Запас темпа как в приложении: 15 % поверх битрейта и четверть OHEADBW. */
        const val APP_PACE_HEADROOM = 1.15 * 1.25
        const val SERVER_LATENCY_MS = 1_500
        const val REORDER_MS = 250
        const val NAK_REPEAT_MS = 150.0
        const val PACE_HEADROOM = 1.25
        const val FPS = 24
        const val GOP = 48
        const val KEY_WEIGHT = 5
    }
}
