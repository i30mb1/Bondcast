package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.chat.twitch.TwitchVote
import n7.bondcast.chat.twitch.TwitchVoting
import n7.bondcast.chat.twitch.VoteTrouble
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Вопрос, который ещё пишут. Живёт дольше окна: закрыли его мимоходом — текст на месте. */
@Stable
internal class VoteDraft(private val usual: List<String>, title: String = "", options: List<String> = usual, minutes: Int = USUAL_MINUTES) {

    var title: String by mutableStateOf(title)
    val options = mutableStateListOf<String>().apply { addAll(options) }
    var minutes: Int by mutableIntStateOf(minutes)

    /** Пустые поля не считаются: лишнее «Добавить ответ» запуску не мешает. */
    val filled: List<String> get() = options.map { it.trim() }.filter { it.isNotEmpty() }

    val isReady: Boolean
        get() = title.isNotBlank() && filled.size >= TwitchVoting.MIN_OPTIONS && filled.distinctBy { it.lowercase() }.size == filled.size

    fun isUsual(option: String): Boolean = option in usual

    /** «Да» и «Нет» подходят к большинству вопросов. */
    fun clear() {
        title = ""
        options.clear()
        options.addAll(usual)
        minutes = USUAL_MINUTES
    }

    companion object {
        private const val USUAL_MINUTES = 2

        fun saver(usual: List<String>) = listSaver<VoteDraft, String>(
            save = { listOf(it.title, it.minutes.toString()) + it.options },
            restore = { VoteDraft(usual, it[0], it.drop(2), it[1].toInt()) },
        )
    }
}

@Composable
internal fun rememberVoteDraft(): VoteDraft {
    val usual = listOf(stringResource(Res.string.vote_yes), stringResource(Res.string.vote_no))
    return rememberSaveable(usual, saver = VoteDraft.saver(usual)) { VoteDraft(usual) }
}

@Composable
internal fun VoteForm(draft: VoteDraft, isBusy: Boolean, onStart: () -> Unit) {
    Field(
        label = stringResource(Res.string.vote_question),
        value = draft.title,
        onValue = { draft.title = it.upTo(TwitchVoting.MAX_TITLE) },
        hint = stringResource(Res.string.vote_question_hint),
    )
    // по два в ряд: на повёрнутом телефоне «Начать» иначе уходит под край окна
    draft.options.indices.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { index ->
                Field(
                    label = stringResource(Res.string.vote_option, index + 1),
                    value = draft.options[index],
                    onValue = { draft.options[index] = it.upTo(TwitchVoting.MAX_OPTION) },
                    modifier = Modifier.weight(1f),
                    isTemplate = draft.isUsual(draft.options[index]),
                    isLast = index == draft.options.lastIndex,
                    onRemove = if (draft.options.size > TwitchVoting.MIN_OPTIONS) ({ draft.options.removeAt(index) }) else null,
                )
            }
        }
    }
    if (draft.options.size < TwitchVoting.MAX_OPTIONS) {
        StreetOutlineButton(stringResource(Res.string.vote_add_option), Modifier.fillMaxWidth()) { draft.options.add("") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val time = stringResource(Res.string.vote_minutes, draft.minutes)
        Text(time, color = DiscordColors.textPrimary, style = fieldText, modifier = Modifier.widthIn(min = 104.dp).clearAndSetSemantics {})
        Slider(
            value = draft.minutes.toFloat(),
            onValueChange = { draft.minutes = it.roundToInt() },
            valueRange = 1f..TwitchVoting.MAX_SECONDS / 60f,
            colors = SliderDefaults.colors(thumbColor = DiscordColors.accent, activeTrackColor = DiscordColors.accent, inactiveTrackColor = DiscordColors.divider),
            modifier = Modifier.weight(1f).semantics { stateDescription = time },
        )
    }
    StreetChip(
        text = stringResource(if (isBusy) Res.string.vote_wait else Res.string.vote_start),
        selected = true,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        enabled = draft.isReady && !isBusy,
        onClick = onStart,
    )
}

/** @param isTemplate вписано за человека: при касании выделяем целиком, чтобы своё слово его заменило. */
@Composable
private fun Field(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "",
    isTemplate: Boolean = false,
    isLast: Boolean = false,
    onRemove: (() -> Unit)? = null,
) {
    val touches = remember { MutableInteractionSource() }
    val isFocused by touches.collectIsFocusedAsState()
    // целиком, а не только выделение: иначе клавиатура теряет недописанное слово
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    LaunchedEffect(isFocused) { if (isFocused && isTemplate) field = TextFieldValue(value, TextRange(0, value.length)) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(DiscordColors.inputBackground, ChipShape)
            .border(2.dp, if (isFocused) DiscordColors.accent else DiscordColors.outline, ChipShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = if (field.text == value) field else field.copy(text = value),
            onValueChange = {
                field = it
                if (it.text != value) onValue(it.text)
            },
            singleLine = true,
            textStyle = fieldText,
            cursorBrush = SolidColor(DiscordColors.accent),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (isLast) ImeAction.Done else ImeAction.Next),
            interactionSource = touches,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            decorationBox = { inner ->
                Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
                    Text(label, color = DiscordColors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp)
                    Box {
                        if (value.isEmpty()) Text(hint, style = fieldText, color = DiscordColors.textMuted)
                        inner()
                    }
                }
            },
        )
        if (onRemove != null) {
            val spoken = stringResource(Res.string.vote_remove_option, label)
            Box(
                Modifier.heightIn(min = 48.dp).streetClickable(StreetShape, onClick = onRemove).semantics { contentDescription = spoken }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text("✕", color = DiscordColors.textSecondary, style = fieldText) }
        }
    }
}

/** Пока ставят: у кого сколько и сколько осталось. */
@Composable
internal fun VoteRunning(vote: TwitchVote, isBusy: Boolean, onLock: () -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Question(vote)
        Text(stringResource(Res.string.vote_left_long, timeLeft(vote.endsAtMs)), color = DiscordColors.textSecondary, style = streetBody)
        vote.options.zip(vote.percents()).forEach { (option, percent) -> Bar(option.title, percent) }
    }
    if (isBusy) Note(stringResource(Res.string.vote_wait))
    else {
        StreetOutlineButton(stringResource(Res.string.vote_lock), Modifier.fillMaxWidth(), onClick = onLock)
        StreetOutlineButton(stringResource(Res.string.vote_cancel), Modifier.fillMaxWidth(), onClick = onCancel)
    }
}

@Composable
private fun Bar(title: String, percent: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .background(DiscordColors.divider, ChipShape)
            .drawBehind {
                val radius = CornerRadius(6.dp.toPx())
                drawRoundRect(BarColor, size = Size(size.width * percent / 100, size.height), cornerRadius = radius)
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = DiscordColors.textPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("$percent%", color = DiscordColors.textPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    }
}

/** Победителя выбирают в два касания: розданные баллы Twitch назад не забирает. */
@Composable
internal fun VoteWinner(vote: TwitchVote, isBusy: Boolean, onFinish: (optionId: String) -> Unit, onCancel: () -> Unit) {
    var pickedId by rememberSaveable(vote.id) { mutableStateOf<String?>(null) }
    val picked = vote.options.firstOrNull { it.id == pickedId }
    if (picked == null) {
        Question(vote)
        // по два в ряд, пока ответы короткие
        vote.options.chunked(if (vote.options.all { it.title.length <= SHORT }) 2 else 1).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    StreetChip(option.title, selected = true, Modifier.weight(1f).heightIn(min = 52.dp), enabled = !isBusy) { pickedId = option.id }
                }
            }
        }
        // она встаёт туда, где только что была «Закончить приём» или «Другой ответ»: второе касание не должно вернуть всем баллы.
        // Не прячем: без неё окно короче, и то же касание пришлось бы мимо и закрыло его
        val isSettled = isAfter(SETTLE_MS)
        StreetOutlineButton(stringResource(Res.string.vote_cancel), Modifier.fillMaxWidth(), enabled = isSettled && !isBusy, onClick = onCancel)
    } else {
        Text(stringResource(Res.string.vote_sure, picked.title), color = DiscordColors.textPrimary, style = questionText)
        Text(stringResource(Res.string.vote_sure_hint), color = DiscordColors.textSecondary, style = streetBody)
        if (isBusy) {
            Note(stringResource(Res.string.vote_wait))
            return
        }
        // кнопка встаёт туда, где только что был ответ: двойное касание не должно раздать баллы
        val isArmed = isAfter(ARM_MS)
        StreetOutlineButton(stringResource(Res.string.vote_give), Modifier.fillMaxWidth(), strong = true) { if (isArmed) onFinish(picked.id) }
        StreetOutlineButton(stringResource(Res.string.vote_other), Modifier.fillMaxWidth()) { pickedId = null }
    }
}

/** Прошло ли [ms] с тех пор, как это место появилось на экране. */
@Composable
private fun isAfter(ms: Long): Boolean {
    var isAfter by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ms)
        isAfter = true
    }
    return isAfter
}

@Composable
private fun Question(vote: TwitchVote) {
    Text(vote.title, color = DiscordColors.textPrimary, style = questionText)
}

/** Доли ответов в процентах от всех поставленных баллов. */
internal fun TwitchVote.percents(): List<Int> {
    val all = options.sumOf { it.points }
    return options.map { if (all == 0L) 0 else (it.points * 100.0 / all).roundToInt() }
}

/** Сколько осталось до [endsAtMs], «1:24». */
@Composable
internal fun timeLeft(endsAtMs: Long): String {
    var seconds by remember(endsAtMs) { mutableLongStateOf(secondsTo(endsAtMs)) }
    LaunchedEffect(endsAtMs) {
        while (true) {
            seconds = secondsTo(endsAtMs)
            delay(1_000)
        }
    }
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

private fun secondsTo(endsAtMs: Long): Long = ((endsAtMs - Clock.System.now().toEpochMilliseconds() + 999) / 1000).coerceAtLeast(0)

/** Не длиннее [max]; половинку эмодзи не оставляем. */
private fun String.upTo(max: Int): String = take(max).let { if (it.length < length && it.last().isHighSurrogate()) it.dropLast(1) else it }

internal val VoteTrouble.text: StringResource
    get() = when (this) {
        VoteTrouble.LOGIN -> Res.string.twitch_login_again_hint
        VoteTrouble.NO_POINTS -> Res.string.vote_failed_no_points
        VoteTrouble.BUSY -> Res.string.vote_failed_busy
        VoteTrouble.REJECTED -> Res.string.vote_failed_rejected
        VoteTrouble.GONE -> Res.string.vote_failed_gone
        VoteTrouble.OFFLINE -> Res.string.vote_failed_offline
        VoteTrouble.BAD -> Res.string.vote_failed_bad
    }

private val fieldText = TextStyle(color = DiscordColors.textPrimary, fontSize = 15.sp, lineHeight = 20.sp)
private val questionText = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
private val BarColor = Color(0xFF1F4F9C)
private const val SHORT = 12
private const val ARM_MS = 700L

/** Дольше [ARM_MS]: между касаниями ещё ждут ответа Twitch. */
private const val SETTLE_MS = 2_000L
