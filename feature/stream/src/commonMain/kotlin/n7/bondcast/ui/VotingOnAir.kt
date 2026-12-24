package n7.bondcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import n7.bondcast.DiscordColors
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchAuthState
import n7.bondcast.chat.twitch.TwitchVote
import n7.bondcast.chat.twitch.TwitchVoting
import n7.bondcast.chat.twitch.VoteStatus
import n7.bondcast.chat.twitch.VoteTrouble
import n7.bondcast.chat.twitch.isLoginFailed
import n7.bondcast.chat.twitch.pendingCode
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.ui.components.Note
import n7.bondcast.ui.components.TwitchLoginRows
import n7.bondcast.ui.components.VoteDraft
import n7.bondcast.ui.components.VoteForm
import n7.bondcast.ui.components.VoteRunning
import n7.bondcast.ui.components.VoteWinner
import n7.bondcast.ui.components.percents
import n7.bondcast.ui.components.rememberVoteDraft
import n7.bondcast.ui.components.text
import n7.bondcast.ui.components.timeLeft
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetNavRow
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.stringResource

/** Голосование за баллы на экране эфира. @param code код, который сейчас надо подтвердить на сайте Twitch. @param loginFailed последний вход не удался. */
public class VotingPart internal constructor(
    internal val voting: TwitchVoting,
    internal val code: String?,
    internal val loginFailed: Boolean,
    /** Живёт здесь, а не в экране эфира: тот уходит, пока открыты настройки. */
    internal val draft: VoteDraft,
)

/** Голосование могли начать и закончить на сайте, пока приложение было свёрнуто: вернулись — спрашиваем заново. */
@Composable
public fun rememberVotingPart(voting: TwitchVoting, auth: TwitchAuthState): VotingPart {
    LifecycleStartEffect(voting) {
        voting.refresh()
        onStopOrDispose { }
    }
    val code = auth.pendingCode?.userCode
    val failed = auth.isLoginFailed
    val draft = rememberVoteDraft()
    return remember(voting, code, failed, draft) { VotingPart(voting, code, failed, draft) }
}

/** Под наклейкой: как идёт голосование, а потом — вопрос «Кто победил?», который не уходит без ответа. */
@Composable
internal fun VotePlaque(part: VotingPart, onOpen: () -> Unit) {
    val state by part.voting.state.collectAsState()
    val vote = state.vote ?: return
    val waits = vote.status == VoteStatus.LOCKED
    val (title, more) = when (vote.status) {
        VoteStatus.OPEN -> vote.title to vote.standing() + " · " + stringResource(Res.string.vote_left, timeLeft(vote.endsAtMs))
        VoteStatus.LOCKED -> stringResource(Res.string.vote_who_won) to vote.title
        VoteStatus.RESOLVED -> stringResource(Res.string.vote_given, vote.winner?.title.orEmpty()) to null
        VoteStatus.CANCELED -> stringResource(Res.string.vote_returned) to null
    }
    Column(
        Modifier
            .widthIn(max = 340.dp)
            .streetClickable(ChipShape, enabled = vote.isLive, onClick = onOpen)
            .background(DiscordColors.panel.copy(alpha = 0.97f), ChipShape)
            .border(2.dp, if (waits) DiscordColors.yellow else Color.Transparent, ChipShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = title,
            color = if (waits) DiscordColors.yellow else Color.White,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (more != null) Text(more, color = DiscordColors.textSecondary, style = streetBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Два ответа видны оба, из большего числа — тот, что впереди. */
private fun TwitchVote.standing(): String {
    val all = options.zip(percents())
    val shown = if (all.size == 2) all else listOf(all.maxBy { it.second })
    return shown.joinToString(" · ") { (option, percent) -> "${option.title} $percent%" }
}

/** Строка в окне «На кадре». */
@Composable
internal fun VoteRow(part: VotingPart, onOpen: () -> Unit) {
    val state by part.voting.state.collectAsState()
    val now = when (state.vote?.status) {
        VoteStatus.OPEN -> stringResource(Res.string.vote_row_open)
        VoteStatus.LOCKED -> stringResource(Res.string.vote_who_won)
        else -> ""
    }
    Column(Modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape).padding(horizontal = 12.dp, vertical = 2.dp)) {
        StreetNavRow(stringResource(Res.string.vote_title), value = now, onClick = onOpen)
    }
}

/** Страница голосования: вопрос, ход, победитель. Начали или закончили здесь — окно уходит, остальное скажет плашка. */
@Composable
internal fun VotePageHost(part: VotingPart, onLogin: () -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onBack)
    val voting = part.voting
    val draft = part.draft
    val state by voting.state.collectAsState()
    val vote = state.vote?.takeIf { it.isLive }
    // чем началось: пока Twitch думал, могло появиться чужое голосование — своего вопроса из-за него не стираем
    var started by remember { mutableStateOf<String?>(null) }
    var hasSeen by remember { mutableStateOf(false) }
    LaunchedEffect(vote != null) {
        when {
            vote == null -> if (hasSeen) onClose()
            vote.title == started -> {
                draft.clear()
                onClose()
            }

            else -> hasSeen = true
        }
    }
    DisposableEffect(voting) { onDispose { voting.forgetTrouble() } }
    // тот же человек вошёл ещё раз: просьба войти больше ни к чему
    LaunchedEffect(part.code, part.loginFailed) {
        if (part.code == null && !part.loginFailed && voting.state.value.trouble == VoteTrouble.LOGIN) voting.forgetTrouble()
    }
    val title = if (vote?.status == VoteStatus.LOCKED) Res.string.vote_who_won else Res.string.vote_page
    StreetPanelScaffold(stringResource(title), onClose, onBack = onBack) {
        val trouble = state.trouble
        // Twitch отказал прямо сейчас, хотя право на входе записано: его могли отозвать на сайте
        val access = if (trouble == VoteTrouble.LOGIN && state.access == TwitchAccess.READY) TwitchAccess.NEEDS_LOGIN else state.access
        if (trouble != null && trouble != VoteTrouble.LOGIN) Note(stringResource(trouble.text), DiscordColors.yellow)
        TwitchLoginRows(access, part.code, part.loginFailed, onLogin)
        when {
            vote == null -> if (access == TwitchAccess.READY) {
                VoteForm(draft, state.isBusy) {
                    val title = draft.title.trim()
                    started = title
                    voting.open(title, draft.filled, draft.minutes * 60)
                }
            }

            vote.status == VoteStatus.OPEN -> VoteRunning(vote, state.isBusy, voting::lock, voting::cancel)
            else -> VoteWinner(vote, state.isBusy, voting::finish, voting::cancel)
        }
    }
}
