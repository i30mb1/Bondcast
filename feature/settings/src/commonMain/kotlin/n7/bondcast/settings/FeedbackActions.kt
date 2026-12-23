package n7.bondcast.settings

import androidx.compose.runtime.Composable
import kotlinx.io.files.Path

/**
 * Что экран «Пожелания» делает руками платформы: письмо через почтовик, адрес в буфер обмена,
 * шапка лога с устройством и версией.
 */
public interface FeedbackActions {

    public enum class Result { SENT, CANCELLED, NO_MAIL_APP, FAILED }

    /** Шапка вложенного лога: версия, устройство, настройки эфира. В тело письма не идёт. */
    public fun diagnostics(settings: StreamSettings): String

    /**
     * Открыть письмо в почтовике: адрес, тема, [message] и вложение [log] уже подставлены.
     * На iOS ждёт, чем кончилось; Android этого не сообщает и отвечает SENT сразу.
     */
    public suspend fun sendMail(message: String, log: Path?): Result

    /** Адрес для пожеланий — в буфер обмена, с подтверждением. */
    public fun copyEmail()
}

@Composable
public expect fun rememberFeedbackActions(): FeedbackActions
