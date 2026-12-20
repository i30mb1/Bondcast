package n7.bondcast.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.qr.generated.resources.*
import n7.bondcast.qr.QrPayload
import n7.bondcast.qr.qrPayloadParser
import n7.bondcast.ui.BackHandler
import n7.bondcast.ui.street.BackIcon
import n7.bondcast.ui.street.InfoIcon
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.StreetTooltip
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetButton
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.street.streetLabel
import n7.bondcast.ui.street.streetTitle
import n7.bondcast.ui.street.streetUnit
import n7.bondcast.ui.street.streetValue
import n7.bondcast.ui.street.upper
import org.jetbrains.compose.resources.stringResource

/**
 * Состояния экрана. Цвет рамки окна и есть индикатор: акцент — ищем,
 * зелёная — прочитали, жёлтая — код чужой, красная — кадра нет вовсе.
 */
private sealed interface ScanUiState {
    data object Scanning : ScanUiState
    data class Found(val payload: QrPayload) : ScanUiState
    data class Failed(val busy: Boolean) : ScanUiState
}

/** Затемнение поверх кадра: весь текст экрана лежит на нём, а не на превью. */
private val Scrim = DiscordColors.background.copy(alpha = 0.8f)

private val WindowShape = RoundedCornerShape(8.dp)
private val RailButtonShape = RoundedCornerShape(16.dp)
private val BigButtonShape = RoundedCornerShape(10.dp)
private val RailButtonSize = 48.dp

// пропорция «сколько кадра над окном и сколько под ним» — из макета (200 : 344)
private const val SPACE_ABOVE = 200f
private const val SPACE_BELOW = 344f

@Composable
public fun QrScannerScreen(
    onResult: (QrPayload) -> Unit,
    onBack: () -> Unit,
    /** Показать, какие адреса бывают в коде: новичку они ничего не говорят. */
    expert: Boolean = false,
) {
    BackHandler(onBack = onBack)

    val parser = remember { qrPayloadParser() }
    var uiState by remember { mutableStateOf<ScanUiState>(ScanUiState.Scanning) }
    var torchOn by remember { mutableStateOf(false) }
    var hasTorch by remember { mutableStateOf(false) }
    // первый распознанный кадр закрывает ворота, «Ещё раз» открывает их снова
    var accepting by remember { mutableStateOf(true) }

    fun retry() {
        accepting = true
        uiState = ScanUiState.Scanning
    }

    val state = uiState
    val frameColor = when (state) {
        is ScanUiState.Failed -> DiscordColors.danger

        is ScanUiState.Found ->
            if (state.payload is QrPayload.Unknown) DiscordColors.yellow else DiscordColors.green

        ScanUiState.Scanning -> DiscordColors.accent
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val windowSize = minOf(300.dp, maxWidth - 88.dp, maxHeight * 0.36f)

        QrCamera(
            torchOn = torchOn,
            onReady = { hasTorch = it },
            onFailed = { busy -> uiState = ScanUiState.Failed(busy = busy) },
            onCode = { raw ->
                if (accepting) {
                    accepting = false
                    uiState = ScanUiState.Found(parser.parse(raw))
                }
            },
            modifier = Modifier.fillMaxSize(),
            visible = state !is ScanUiState.Failed,
        )

        // затемнение собрано из полос вокруг окна — так «дырка» получается без слоёв и blend-режимов
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxWidth().weight(SPACE_ABOVE).background(Scrim))
            Row(modifier = Modifier.fillMaxWidth().height(windowSize)) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight().background(Scrim))
                ScanWindow(
                    size = windowSize,
                    color = frameColor,
                    glyph = if (state is ScanUiState.Failed) {
                        { NoCameraIcon(DiscordColors.danger, Modifier.size(34.dp)) }
                    } else {
                        null
                    },
                )
                Box(modifier = Modifier.weight(1f).fillMaxHeight().background(Scrim))
            }
            Box(modifier = Modifier.fillMaxWidth().weight(SPACE_BELOW).background(Scrim))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            QrRailButton(stringResource(Res.string.qr_scanner_back), onClick = onBack) { tint ->
                BackIcon(color = tint, modifier = Modifier.size(22.dp))
            }
            Text(
                text = stringResource(Res.string.qr_scanner_title_label).upper(),
                color = DiscordColors.textPrimary,
                style = streetTitle.copy(fontSize = 22.sp),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 24.dp),
        ) {
            when (state) {
                ScanUiState.Scanning -> {
                    ScannerRail(
                        enabled = true,
                        torchOn = torchOn,
                        hasTorch = hasTorch,
                        onTorch = { torchOn = !torchOn },
                    )
                    ScanningFooter(expert)
                }

                is ScanUiState.Found -> {
                    if (state.payload is QrPayload.Unknown) {
                        UnknownCard(onRetry = ::retry)
                    } else {
                        ResultCard(
                            payload = state.payload,
                            onApply = { onResult(state.payload) },
                            onRetry = ::retry,
                        )
                    }
                }

                is ScanUiState.Failed -> {
                    ScannerRail(enabled = false, torchOn = false, hasTorch = true, onTorch = {})
                    CameraFailurePanel(busy = state.busy, onBack = onBack)
                }
            }
        }
    }
}

/* ───────────────────────── окно сканирования ───────────────────────── */

@Composable
private fun ScanWindow(
    size: Dp,
    color: Color,
    glyph: (@Composable () -> Unit)? = null,
) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        CornerScrim(Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(1.dp, color.copy(alpha = 0.27f), WindowShape),
        )
        WindowCorners(color, Modifier.fillMaxSize())
        glyph?.invoke()
    }
}

/**
 * Дырка в затемнении вырезана полосами, то есть прямоугольная, а рамка — скруглённая:
 * без этого в четырёх углах просвечивал бы чистый кадр. Докрашиваем ровно эти уголки —
 * разницу между квадратом и скруглённым прямоугольником, той же плёнкой.
 */
@Composable
private fun CornerScrim(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val radius = CornerRadius(8.dp.toPx())
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(RoundRect(Rect(Offset.Zero, size), radius, radius, radius, radius))
        }
        drawPath(path, Scrim)
    }
}

/** Четыре скобки-уголка: линия — дуга — линия, тем же скруглением, что и рамка. */
@Composable
private fun WindowCorners(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val len = 40.dp.toPx()
        val sw = 2.dp.toPx()
        val r = 8.dp.toPx()
        val i = sw / 2f
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(i, len)
            lineTo(i, r + i)
            arcTo(Rect(i, i, i + 2 * r, i + 2 * r), 180f, 90f, false)
            lineTo(len, i)

            moveTo(w - len, i)
            lineTo(w - r - i, i)
            arcTo(Rect(w - i - 2 * r, i, w - i, i + 2 * r), 270f, 90f, false)
            lineTo(w - i, len)

            moveTo(w - i, h - len)
            lineTo(w - i, h - r - i)
            arcTo(Rect(w - i - 2 * r, h - i - 2 * r, w - i, h - i), 0f, 90f, false)
            lineTo(w - len, h - i)

            moveTo(len, h - i)
            lineTo(r + i, h - i)
            arcTo(Rect(i, h - i - 2 * r, i + 2 * r, h - i), 90f, 90f, false)
            lineTo(i, h - len)
        }
        drawPath(path, color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/* ───────────────────────── рейл и подвал ───────────────────────── */

@Composable
private fun ScannerRail(
    enabled: Boolean,
    torchOn: Boolean,
    hasTorch: Boolean,
    onTorch: () -> Unit,
) {
    var infoOpen by remember { mutableStateOf(false) }
    val hint = stringResource(Res.string.qr_scanner_hint_label)
    Row(
        horizontalArrangement = Arrangement.End,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (hasTorch) {
                QrRailButton(stringResource(Res.string.qr_scanner_torch), active = torchOn, enabled = enabled, onClick = onTorch) { tint ->
                    FlashIcon(tint, Modifier.size(22.dp))
                }
            }
            QrRailButton(stringResource(Res.string.qr_scanner_info), enabled = enabled, onClick = { infoOpen = !infoOpen }) { tint ->
                Box {
                    InfoIcon(tint, Modifier.size(20.dp))
                    if (infoOpen) StreetTooltip(text = hint, onDismissRequest = { infoOpen = false })
                }
            }
        }
    }
}

/** Что делать → какие схемы подойдут → куда за готовым сервером. */
@Composable
private fun ScanningFooter(expert: Boolean) {
    val uriHandler = LocalUriHandler.current
    val landingUrl = stringResource(Res.string.qr_scanner_landing_url)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .clip(StreetShape)
                .background(DiscordColors.plate)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Box(Modifier.size(7.dp).background(DiscordColors.accent, CircleShape))
            Text(
                text = stringResource(Res.string.qr_scanner_aim_label).upper(),
                color = DiscordColors.textPrimary,
                style = streetButton,
            )
        }

        if (expert) Schemes() else {
            Text(
                text = stringResource(Res.string.qr_scanner_where_label),
                color = DiscordColors.textSecondary,
                style = streetBody,
                textAlign = TextAlign.Center,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .streetClickable(StreetShape) { runCatching { uriHandler.openUri(landingUrl) } }
                .background(DiscordColors.inputBackground)
                .border(1.dp, DiscordColors.divider, StreetShape)
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Text(
                text = stringResource(Res.string.qr_scanner_landing_label),
                color = DiscordColors.link,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
            )
            ArrowIcon(DiscordColors.link, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun Schemes() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.qr_scanner_scheme_obs),
            color = DiscordColors.textSecondary,
            style = streetUnit.copy(fontSize = 12.sp),
        )
        Box(Modifier.size(3.dp).background(DiscordColors.textMuted, CircleShape))
        Text(
            text = stringResource(Res.string.qr_scanner_scheme_bondcast),
            color = DiscordColors.textSecondary,
            style = streetUnit.copy(fontSize = 12.sp),
        )
    }
}

/* ───────────────────────── карточки состояний ───────────────────────── */

@Composable
private fun ResultCard(
    payload: QrPayload,
    onApply: () -> Unit,
    onRetry: () -> Unit,
) {
    val source: String
    val value: String
    val port: String?
    val sub: String?
    val note: String
    when (payload) {
        is QrPayload.ObsConnect -> {
            source = stringResource(Res.string.qr_scanner_source_obs_label)
            value = payload.host
            port = ": ${payload.port}"
            sub = stringResource(
                if (payload.password.isBlank()) {
                    Res.string.qr_scanner_password_none
                } else {
                    Res.string.qr_scanner_password_masked
                },
            )
            note = stringResource(Res.string.qr_scanner_apply_note_obs)
        }

        is QrPayload.ServerConfig -> {
            source = stringResource(Res.string.qr_scanner_source_config_label)
            value = payload.host ?: payload.srtlaHost.orEmpty()
            port = (payload.port ?: payload.srtlaPort)?.let { ": $it" }
            sub = payload.streamName?.let { stringResource(Res.string.qr_scanner_stream_name_label, it) }
            note = stringResource(Res.string.qr_scanner_apply_note_config)
        }

        // сюда не попадаем: неизвестный код показывает UnknownCard
        is QrPayload.Unknown -> return
    }

    StateColumn {
        StateHeader(
            label = stringResource(Res.string.qr_scanner_found_label),
            color = DiscordColors.green,
            icon = { CheckIcon(DiscordColors.green, Modifier.size(20.dp)) },
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(StreetShape)
                .background(DiscordColors.inputBackground)
                .border(1.dp, DiscordColors.divider, StreetShape)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(text = source.upper(), color = DiscordColors.textPrimary, style = streetLabel)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = value, color = DiscordColors.textPrimary, style = streetValue)
                if (port != null) {
                    Text(
                        text = port,
                        color = DiscordColors.textSecondary,
                        style = streetUnit.copy(fontSize = 12.sp),
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }
            if (sub != null) {
                Text(text = sub, color = DiscordColors.textSecondary, style = streetUnit.copy(fontSize = 12.sp))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InfoIcon(DiscordColors.textSecondary, Modifier.size(16.dp))
            Text(text = note, color = DiscordColors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            BigButton(
                text = stringResource(Res.string.qr_scanner_apply_button),
                background = DiscordColors.accent,
                textColor = DiscordColors.onAccent,
                onClick = onApply,
                modifier = Modifier.weight(1f),
            )
            BigButton(
                text = stringResource(Res.string.qr_scanner_retry_button),
                background = DiscordColors.plate,
                textColor = DiscordColors.textSecondary,
                onClick = onRetry,
            )
        }
    }
}

@Composable
private fun UnknownCard(onRetry: () -> Unit) {
    StateColumn {
        NoticePanel(
            title = stringResource(Res.string.qr_scanner_unknown_label),
            hint = stringResource(Res.string.qr_scanner_unknown_hint),
            color = DiscordColors.yellow,
        )
        BigButton(
            text = stringResource(Res.string.qr_scanner_retry_button),
            background = DiscordColors.plate,
            textColor = DiscordColors.textPrimary,
            onClick = onRetry,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CameraFailurePanel(busy: Boolean, onBack: () -> Unit) {
    StateColumn {
        NoticePanel(
            title = stringResource(
                if (busy) Res.string.qr_scanner_camera_busy_title else Res.string.qr_scanner_camera_open_title,
            ),
            hint = stringResource(
                if (busy) Res.string.qr_scanner_camera_busy_hint else Res.string.qr_scanner_camera_open_hint,
            ),
            color = DiscordColors.danger,
        )
        BigButton(
            text = stringResource(Res.string.qr_scanner_to_settings_button),
            background = DiscordColors.plate,
            textColor = DiscordColors.textPrimary,
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/* ───────────────────────── общие куски ───────────────────────── */

@Composable
private fun StateColumn(content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        content()
    }
}

@Composable
private fun StateHeader(label: String, color: Color, icon: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        icon()
        Text(text = label.upper(), color = color, style = streetLabel.copy(fontSize = 12.sp))
    }
}

/** Панель с цветным контуром: заголовок состояния и строка «что делать». */
@Composable
private fun NoticePanel(title: String, hint: String, color: Color) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(StreetShape)
            .background(DiscordColors.inputBackground)
            .border(1.dp, color, StreetShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(text = title.upper(), color = color, style = streetLabel.copy(fontSize = 12.sp))
        Text(text = hint, color = DiscordColors.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BigButton(
    text: String,
    background: Color,
    textColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .streetClickable(BigButtonShape, onClick = onClick)
            .background(background)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(text = text.upper(), color = textColor, style = streetButton)
    }
}

@Composable
private fun QrRailButton(
    /** Прочитает TalkBack: на самой кнопке только значок. */
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
    enabled: Boolean = true,
    glyph: @Composable (Color) -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(RailButtonSize)
            .streetClickable(RailButtonShape, enabled = enabled, onClick = onClick)
            .background(if (active) DiscordColors.accent else DiscordColors.plate)
            .border(
                width = 2.dp,
                color = if (active) DiscordColors.accent else DiscordColors.iconBorder,
                shape = RailButtonShape,
            )
            .semantics {
                contentDescription = label
                selected = active
            },
    ) {
        glyph(
            when {
                !enabled -> DiscordColors.textMuted
                active -> DiscordColors.onAccent
                else -> DiscordColors.textSecondary
            },
        )
    }
}
