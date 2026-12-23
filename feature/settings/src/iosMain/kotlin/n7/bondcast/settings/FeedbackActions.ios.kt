package n7.bondcast.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.io.files.Path
import n7.bondcast.feature.settings.generated.resources.Res
import n7.bondcast.feature.settings.generated.resources.settings_feedback_copied
import n7.bondcast.feature.settings.generated.resources.settings_feedback_subject
import n7.bondcast.ui.rememberToast
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.dataWithContentsOfFile
import platform.MessageUI.MFMailComposeResult
import platform.MessageUI.MFMailComposeViewController
import platform.MessageUI.MFMailComposeViewControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject
import platform.Foundation.NSError

@Composable
public actual fun rememberFeedbackActions(): FeedbackActions {
    val toast = rememberToast()
    val subject = stringResource(Res.string.settings_feedback_subject)
    val copied = stringResource(Res.string.settings_feedback_copied)
    return remember(subject, copied) {
        object : FeedbackActions {
            override fun diagnostics(settings: StreamSettings): String = buildString {
                appendLine(deviceSummary())
                append(settings.summaryForMail())
            }

            override suspend fun sendMail(message: String, log: Path?): FeedbackActions.Result {
                // без настроенной почты в системном «Почта» окно письма не открыть
                if (!MFMailComposeViewController.canSendMail()) return FeedbackActions.Result.NO_MAIL_APP
                val host = topViewController() ?: return FeedbackActions.Result.FAILED
                val outcome = mailDismisser.await()
                val composer = MFMailComposeViewController().apply {
                    mailComposeDelegate = mailDismisser
                    setToRecipients(listOf(FEEDBACK_EMAIL))
                    setSubject(subject)
                    setMessageBody(message, isHTML = false)
                    log?.let { file ->
                        NSData.dataWithContentsOfFile(file.toString())?.let { data ->
                            addAttachmentData(data, mimeType = "text/plain", fileName = file.name)
                        }
                    }
                }
                host.presentViewController(composer, animated = true, completion = null)
                return outcome.await()
            }

            override fun copyEmail() {
                UIPasteboard.generalPasteboard.string = FEEDBACK_EMAIL
                toast(copied)
            }
        }
    }
}

/**
 * Делегат держится слабо — экземпляр живёт в свойстве файла. Не `object`: Kotlin/Native не умеет
 * одиночек-наследников Objective-C-классов — klib собирается, а линковка фреймворка падает.
 */
private val mailDismisser = MailDismisser()

/** Закрывает окно письма и сообщает, чем оно кончилось. */
private class MailDismisser : NSObject(), MFMailComposeViewControllerDelegateProtocol {
    private var outcome = CompletableDeferred<FeedbackActions.Result>()

    fun await(): Deferred<FeedbackActions.Result> = CompletableDeferred<FeedbackActions.Result>().also { outcome = it }

    override fun mailComposeController(
        controller: MFMailComposeViewController,
        didFinishWithResult: MFMailComposeResult,
        error: NSError?,
    ) {
        controller.dismissViewControllerAnimated(true, completion = null)
        outcome.complete(
            when (didFinishWithResult) {
                MFMailComposeResult.MFMailComposeResultCancelled -> FeedbackActions.Result.CANCELLED
                MFMailComposeResult.MFMailComposeResultFailed -> FeedbackActions.Result.FAILED
                // черновик текст тоже сохранил
                else -> FeedbackActions.Result.SENT
            },
        )
    }
}

private fun deviceSummary(): String {
    val info = NSBundle.mainBundle.infoDictionary
    val version = info?.get("CFBundleShortVersionString") as? String ?: "?"
    val build = info?.get("CFBundleVersion") as? String ?: "?"
    val device = UIDevice.currentDevice
    return buildString {
        appendLine("Bondcast $version ($build)")
        appendLine("устройство: ${device.model}")
        append("${device.systemName} ${device.systemVersion}")
    }
}

private fun topViewController(): UIViewController? {
    val window = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { scene -> scene.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }
    var top = window?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    return top
}
