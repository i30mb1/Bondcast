package n7.bondcast.alerts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.memes.Stage
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.voice.Voice
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * @param alerts null — донатов в этой сборке нет. @param words слова карточки на языке телефона.
 * @param folder своя папка списка: у подставных донатов она другая.
 */
public fun donationDesk(
    context: Context,
    settings: SettingsRepository,
    overlays: OverlayCompositor,
    stage: Stage,
    alerts: DonationAlerts?,
    voice: Voice,
    words: suspend () -> DonationWords,
    folder: String = "donations",
): DonationDesk {
    // мимо резервных копий: там имена и сообщения зрителей
    val dir = File(context.applicationContext.noBackupFilesDir, folder).toOkioPath()
    return donationDesk(stage, overlays, settings, alerts, voice, dir, Dispatchers.IO, words)
}
