package n7.bondcast.telemetry

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import n7.bondcast.settings.StreamSettings
import n7.bondcast.stream.StreamLimits
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.StreamSecond
import n7.bondcast.stream.VideoSize
import n7.bondcast.thermal.ThermalState
import n7.srtla.scheduler.Transport
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.roundToInt

/* Строки файла эфира — ровно то, что описано в docs/telemetry.md. */

internal fun metaLine(t: Long, app: AppInfo, settings: StreamSettings): String = line("meta", t) {
    put("v", 1)
    put("app", app.version)
    put("code", app.code)
    put("debug", app.debug)
    put("os", app.os)
    put("osv", app.osVersion)
    put("model", app.model)
    put("stream", streamHash(settings.streamName))
    put("bonding", settings.bondingEnabled)
    put("direct", settings.twitchDirectEnabled)
    put("abr", settings.abrEnabled)
    put("max", settings.videoBitrateKbps)
    put("min", settings.minVideoBitrateKbps)
    put("latency", settings.latencyMs)
    put("w", settings.width)
    put("h", settings.height)
    put("fps", settings.fps)
    put("codec", settings.videoCodec.name)
}

internal fun secondLine(
    t: Long,
    phase: StreamPhase,
    second: StreamSecond,
    heat: ThermalState?,
    power: PowerState?,
    cellular: CellularGeneration? = null,
): String = line("s", t) {
    put("ph", phase.code())
    if (second.bitrateKbps > 0) put("br", second.bitrateKbps)
    second.stats?.let { stats ->
        put("snd", stats.sendRateKbps)
        put("rtt", stats.rttMs)
        put("rttx", second.rttMaxMs)
        put("buf", stats.sndBufferMs)
        put("bufx", second.sndBufferMaxMs)
        put("bw", stats.bandwidthKbps)
        put("dl", stats.confirmedBytesTotal)
        put("lost", stats.pktLossTotal)
        put("ret", stats.pktRetransTotal)
        put("drop", stats.pktDropTotal)
        put("enc", stats.encoderLagMs)
        put("q", second.linkQueueMs)
        put("qx", second.linkQueueMaxMs)
        stats.inputKbps?.let { put("in", it) }
        stats.audioKbps?.let { put("au", it) }
        if (second.stillPercent > 0) put("st", second.stillPercent)
        stats.videoFps?.let { put("fps", it) }
        stats.videoSize?.let {
            put("w", it.width)
            put("h", it.height)
        }
    }
    heat?.let {
        put("th", it.status)
        it.headroom?.let { value -> put("hr", (value * 100).roundToInt() / 100.0) }
        it.batteryTempC?.let { value -> put("bt", (value * 10).roundToInt() / 10.0) }
    }
    power?.let {
        put("ba", it.percent)
        put("ch", it.charging)
    }
    if (second.links.isNotEmpty()) {
        putJsonArray("links") {
            for (link in second.links) {
                addJsonObject {
                    put("id", link.id)
                    put("n", link.transport.name)
                    put("r", link.reg.name)
                    put("a", link.alive)
                    put("kb", link.sendRateKbps)
                    put("q", link.queueMs)
                    put("fl", link.inFlight)
                    put("w", link.window)
                    if (link.spare) put("sp", true)
                    if (link.home) put("hm", true)
                    if (link.transport == Transport.CELLULAR) cellular?.let { put("g", it.code) }
                }
            }
        }
    }
}

internal fun phaseLine(t: Long, phase: StreamPhase, cleaner: TextCleaner): String = event("phase", t) {
    put("ph", phase.code())
    if (phase is StreamPhase.Retrying) {
        put("attempt", phase.attempt)
        phase.cause?.let { put("m", cleaner.clean(it)) }
    }
}

internal fun bitrateLine(t: Long, from: Int, to: Int, reason: String): String = event("abr", t) {
    put("from", from)
    put("to", to)
    put("m", reason)
}

/** Лестница разрешений сменила кадр: `down`, `up` или `failed` (кадр остался прежним). */
internal fun resizeLine(t: Long, from: VideoSize, to: VideoSize, reason: String): String = event("res", t) {
    put("from", from.short)
    put("to", to.short)
    put("w", to.width)
    put("h", to.height)
    put("m", reason)
}

internal fun linkLine(t: Long, change: LinkChange): String = event(change.event, t) {
    put("id", change.link.id)
    put("n", change.link.transport.name)
}

internal fun heatLine(t: Long, status: Int): String = event("thermal", t) { put("th", status) }

internal fun limitsLine(t: Long, limits: StreamLimits): String = event("limits", t) {
    put("max", limits.maxKbps)
    put("min", limits.minKbps)
    put("latency", limits.latencyMs)
    put("abr", limits.abrEnabled)
}

internal fun endLine(t: Long): String = event("end", t) {}

/** По отпечатку сервер находит свой поток, самого имени в файле нет. */
internal fun streamHash(name: String): String = name.encodeUtf8().sha256().hex().take(8)

private fun StreamPhase.code() = when (this) {
    is StreamPhase.Live -> "live"
    is StreamPhase.Retrying -> "retry"
    StreamPhase.Connecting, StreamPhase.Idle -> "connecting"
}

private fun event(name: String, t: Long, fill: JsonObjectBuilder.() -> Unit) = line("e", t) {
    put("e", name)
    fill()
}

private fun line(kind: String, t: Long, fill: JsonObjectBuilder.() -> Unit): String = buildJsonObject {
    put("k", kind)
    put("t", t)
    fill()
}.toString()
