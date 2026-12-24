package n7.bondcast.alerts

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.memes.Stage
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.overlayPainter
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import n7.bondcast.voice.Voice
import okio.FileSystem
import okio.Path
import kotlin.time.Clock
import kotlin.time.TimeSource

/** Общая сборка для обеих платформ. @param dir где лежит список донатов. */
internal fun donationDesk(
    stage: Stage,
    overlays: OverlayCompositor,
    settings: SettingsRepository,
    alerts: DonationAlerts?,
    voice: Voice,
    dir: Path,
    io: CoroutineDispatcher,
    words: suspend () -> DonationWords,
): DonationDesk {
    val shortSide = settings.settings.map { it.shortSide }
        .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, StreamSettings().shortSide)
    val list = DonationList { Clock.System.now().toEpochMilliseconds() }
    return DonationDeskWithLogging(
        DonationDeskImpl(
            scope = stage.scope,
            line = stage.line,
            alerts = alerts,
            settings = settings.settings,
            files = DonationFiles(FileSystem.SYSTEM, dir, io),
            list = list,
            queue = { known ->
                val speeches = DonationSpeeches(stage.scope, voice, words, isOn = { known().donationsVoice })
                val player = DonationPlayer(
                    overlays = overlays,
                    painter = overlayPainter(),
                    speeches = speeches,
                    sound = stage::play,
                    words = words,
                    shortSide = shortSide::value,
                    time = TimeSource.Monotonic,
                    drawing = Dispatchers.Default.limitedParallelism(1),
                )
                DonationQueue(stage.line, list, player::show, speeches, volume = { known().memesVolume }, TimeSource.Monotonic)
            },
        ),
    )
}

/** Настройки могли прийти от сервера, а от этого числа зависит, сколько памяти займёт карточка. */
private val StreamSettings.shortSide: Int get() = minOf(width, height).coerceIn(240, 2160)
