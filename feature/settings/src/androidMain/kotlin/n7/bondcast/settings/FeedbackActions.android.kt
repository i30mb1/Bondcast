package n7.bondcast.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.io.files.Path
import n7.bondcast.feature.settings.generated.resources.Res
import n7.bondcast.feature.settings.generated.resources.settings_feedback_chooser_title
import n7.bondcast.feature.settings.generated.resources.settings_feedback_copied
import n7.bondcast.feature.settings.generated.resources.settings_feedback_subject
import n7.bondcast.logging.Log
import n7.bondcast.ui.rememberToast
import org.jetbrains.compose.resources.stringResource

private const val TAG = "Feedback"

@Composable
public actual fun rememberFeedbackActions(): FeedbackActions {
    val context = LocalContext.current
    val toast = rememberToast()
    val subject = stringResource(Res.string.settings_feedback_subject)
    val chooserTitle = stringResource(Res.string.settings_feedback_chooser_title)
    val copied = stringResource(Res.string.settings_feedback_copied)
    return remember(context, subject, chooserTitle, copied) {
        object : FeedbackActions {
            override fun diagnostics(settings: StreamSettings): String = diagnostics(context, settings)

            override suspend fun sendMail(message: String, log: Path?): FeedbackActions.Result {
                // сборку и запуск держим врозь: раньше общий runCatching выдавал «нет почтовика»
                // на любую ошибку и прятал настоящую причину
                val built = runCatching { feedbackIntent(context, message, log, subject, chooserTitle) }
                val intent = built.getOrNull()
                return when {
                    built.isFailure -> {
                        Log.w(TAG, "не собрался интент письма: ${built.exceptionOrNull()}")
                        FeedbackActions.Result.FAILED
                    }

                    intent == null -> FeedbackActions.Result.NO_MAIL_APP

                    else -> try {
                        context.startActivity(intent)
                        FeedbackActions.Result.SENT
                    } catch (e: ActivityNotFoundException) {
                        // почтовик нашёлся, но не запустился — это уже не «его нет»
                        Log.w(TAG, "почтовик не запустился: $e")
                        FeedbackActions.Result.FAILED
                    }
                }
            }

            override fun copyEmail() {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
                clipboard.setPrimaryClip(ClipData.newPlainText(FEEDBACK_EMAIL, FEEDBACK_EMAIL))
                toast(copied)
            }
        }
    }
}
