package n7.bondcast.alerts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.memes.Stage
import n7.bondcast.memes.ownDirectory
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.SettingsRepository

/** @param alerts null — донатов в этой сборке нет. @param words слова карточки на языке телефона. */
public fun donationDesk(
    settings: SettingsRepository,
    overlays: OverlayCompositor,
    stage: Stage,
    alerts: DonationAlerts?,
    words: suspend () -> DonationWords,
): DonationDesk = donationDesk(stage, overlays, settings, alerts, ownDirectory("donations"), Dispatchers.IO, words)
