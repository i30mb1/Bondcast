package n7.bondcast.telemetry

import n7.bondcast.bonding.LinkInfo
import n7.bondcast.settings.StreamSettings
import n7.bondcast.stream.StreamSecond
import n7.bondcast.stream.StreamStats
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport

internal val testApp = AppInfo("1.0.6", 12, debug = true, os = "android", osVersion = "16", model = "A024")

internal val testSettings = StreamSettings(
    host = "192.168.1.5",
    streamName = "test",
    bondingEnabled = true,
    srtlaHost = "stream.example.org",
    srtlaPort = 5001,
    telemetryEnabled = true,
    telemetryPassword = "k7m2pqrs",
)

internal fun testStats(rtt: Int = 48, buffer: Int = 110) = StreamStats(
    sendRateKbps = 3710,
    rttMs = rtt,
    pktLossTotal = 10,
    pktRetransTotal = 12,
    pktDropTotal = 0,
    sndBufferMs = buffer,
    bandwidthKbps = 9000,
    confirmedBytesTotal = 123456,
    encoderLagMs = 35,
    inputKbps = 3820,
)

internal fun testSecond(rtt: Int = 48, buffer: Int = 110, links: List<LinkInfo> = emptyList()) = StreamSecond(
    stats = testStats(rtt, buffer),
    rttMaxMs = 80,
    sndBufferMaxMs = 300,
    linkQueueMs = 12,
    linkQueueMaxMs = 40,
    bitrateKbps = 3600,
    links = links,
)

/** Секунда без соединения: идёт переподключение. */
internal val emptySecond = StreamSecond(null, 0, 0, 0, 0, 0, emptyList())

internal fun testLink(id: Int, alive: Boolean = true, spare: Boolean = false) =
    LinkInfo(id, Transport.WIFI, RegState.ACTIVE, alive, sendRateKbps = 2100, queueMs = 8, inFlight = 14, window = 20000, spare = spare)
