package n7.bondcast.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import n7.bondcast.ButtonShape
import n7.bondcast.DiscordColors
import n7.bondcast.feature.settings.generated.resources.*
import n7.bondcast.logging.SessionLog
import n7.bondcast.qr.QrPayload
import n7.bondcast.settings.ServerAddresses
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TELEMETRY_PORT
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.settings.VideoCodec
import n7.bondcast.settings.serverAddresses
import n7.bondcast.ui.BackHandler
import n7.bondcast.ui.rememberToast
import n7.bondcast.ui.components.DiscordField
import n7.bondcast.ui.components.DiscordSegmentedRow
import n7.bondcast.ui.components.DiscordStepperField
import n7.bondcast.ui.components.DiscordSwitchRow
import n7.bondcast.ui.components.DiscordTopBar
import n7.bondcast.ui.components.RowDivider
import n7.bondcast.ui.components.SectionLabel
import n7.bondcast.ui.components.SettingsCard
import n7.bondcast.ui.components.StatusDot

@Composable
public fun SettingsScreen(
    initial: StreamSettings,
    onSave: (StreamSettings) -> Unit,
    onBack: () -> Unit,
    twitchLoggedIn: Boolean = false,
    onTwitchLogin: (() -> Unit)? = null,
    onTwitchLogout: (() -> Unit)? = null,
    onFetchTwitchStreamKey: (suspend () -> String?)? = null,
    /** Лог сеанса для вложения в письмо с пожеланием; null — приложить нечего. */
    sessionLog: SessionLog? = null,
    /** Отправка данных об эфире; null — этого раздела нет. */
    telemetry: TelemetryControl? = null,
) {
    // один адрес на всё: SRT-сервер и srtla_rec живут на одной машине, и OBS обычно там же
    var host by rememberSaveable { mutableStateOf(initial.serverAddresses().host) }
    var homeHost by rememberSaveable { mutableStateOf(initial.homeHost) }
    var obsHost by rememberSaveable { mutableStateOf(initial.serverAddresses().obsHost) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var streamName by remember { mutableStateOf(initial.streamName) }
    var passphrase by remember { mutableStateOf(initial.passphrase) }
    var bitrate by remember { mutableStateOf(initial.videoBitrateKbps.toString()) }
    var latency by remember { mutableStateOf(initial.latencyMs.toString()) }
    var is1080p by remember { mutableStateOf(initial.width >= 1920) }
    var is60fps by remember { mutableStateOf(initial.fps >= 60) }
    var bonding by remember { mutableStateOf(initial.bondingEnabled) }
    var srtlaPort by remember { mutableStateOf(initial.srtlaPort.toString()) }
    var obsEnabled by remember { mutableStateOf(initial.obsEnabled) }
    var obsPort by remember { mutableStateOf(initial.obsPort.toString()) }
    var obsPassword by remember { mutableStateOf(initial.obsPassword) }
    var twitchDirect by remember { mutableStateOf(initial.twitchDirectEnabled) }
    var twitchStreamKey by remember { mutableStateOf(initial.twitchStreamKey) }
    var twitchIngestUrl by remember { mutableStateOf(initial.twitchIngestUrl) }
    var telemetryEnabled by rememberSaveable { mutableStateOf(initial.telemetryEnabled) }
    var telemetryPassword by rememberSaveable { mutableStateOf(initial.telemetryPassword) }
    var twitchFetching by remember { mutableStateOf(false) }
    var twitchFetchError by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()
    var showScanner by remember { mutableStateOf(false) }
    var expertMode by remember { mutableStateOf(initial.expertMode) }
    var showFeedback by remember { mutableStateOf(false) }
    val toast = rememberToast()
    val qrUnrecognized = stringResource(Res.string.settings_qr_unrecognized)
    val fetchErrorRelogin = stringResource(Res.string.settings_twitch_fetch_error_relogin)
    val fetchErrorLoginFirst = stringResource(Res.string.settings_twitch_fetch_error_login_first)

    fun fetchTwitchKey() {
        if (onFetchTwitchStreamKey == null || twitchFetching) return
        twitchFetchError = null
        twitchFetching = true
        coroutineScope.launch {
            val key = runCatching { onFetchTwitchStreamKey() }.getOrNull()
            twitchFetching = false
            if (key.isNullOrBlank()) {
                twitchFetchError = if (twitchLoggedIn) fetchErrorRelogin else fetchErrorLoginFirst
            } else {
                twitchStreamKey = key
            }
        }
    }

    // ключ тянем сам, как только юзер залогинен — ручная кнопка нужна только если это не сработало
    LaunchedEffect(twitchDirect, twitchLoggedIn) {
        if (twitchDirect && twitchLoggedIn && twitchStreamKey.isBlank()) fetchTwitchKey()
    }

    val portInt = port.toIntOrNull()
    val bitrateInt = bitrate.toIntOrNull()
    val latencyInt = latency.toIntOrNull()
    val srtlaPortInt = srtlaPort.toIntOrNull()
    val obsPortInt = obsPort.toIntOrNull()
    val portValid = portInt != null && portInt in 1..65535
    val bitrateValid = bitrateInt != null && bitrateInt in 500..20_000
    val latencyValid = latencyInt != null && latencyInt in 20..8_000
    val srtlaPortValid = srtlaPortInt != null && srtlaPortInt in 1..65535
    // порт зависит от режима: бондинг шлёт на srtla_rec, иначе напрямую на SRT
    val activePortValid = if (bonding) srtlaPortValid else portValid
    // пульт выключен (или недоступен в режиме Twitch-напрямую) — его поля скрыты и не проверяются
    val obsPortValid = obsPortInt != null && obsPortInt in 1..65535
    val obsValid = twitchDirect || !obsEnabled || obsPortValid
    // Twitch напрямую — валиден просто по ключу трансляции, свой сервер требует хост+порт+имя
    val destinationValid = if (twitchDirect) twitchStreamKey.isNotBlank() else host.isNotBlank() && activePortValid
    val nameValid = twitchDirect || streamName.isNotBlank()
    val valid = nameValid && bitrateValid && latencyValid && destinationValid && obsValid

    fun buildSettings(): StreamSettings = initial.copy(
        host = host.trim(),
        port = portInt ?: initial.port,
        streamName = streamName.trim(),
        passphrase = passphrase,
        width = if (is1080p) 1920 else 1280,
        height = if (is1080p) 1080 else 720,
        fps = if (is60fps) 60 else 24,
        // сервер свой и всегда умеет H.265 — меню кодека не показываем
        videoCodec = VideoCodec.H265,
        videoBitrateKbps = requireNotNull(bitrateInt),
        // ABR и мин. битрейт живут в карточке статистики на стрим-экране
        abrEnabled = initial.abrEnabled,
        minVideoBitrateKbps = initial.minVideoBitrateKbps,
        latencyMs = requireNotNull(latencyInt),
        // бондинг и Twitch-напрямую взаимоисключающие — второе всегда побеждает
        bondingEnabled = bonding && !twitchDirect,
        srtlaHost = host.trim(),
        srtlaPort = srtlaPortInt ?: 5000,
        homeHost = homeHost.trim(),
        // пульт OBS не сочетается со стримом напрямую в Twitch — нет своей машины-сервера
        obsEnabled = obsEnabled && !twitchDirect,
        obsHost = obsHost.trim().ifBlank { host.trim() },
        obsPort = obsPortInt ?: 4455,
        obsPassword = obsPassword,
        // чат настраивается на стрим-экране; тут просто не теряем значения
        chatEnabled = initial.chatEnabled,
        chatChannel = initial.chatChannel,
        chatShowNicknames = initial.chatShowNicknames,
        chatShowBadges = initial.chatShowBadges,
        chatHideCommands = initial.chatHideCommands,
        chatFontSizeSp = initial.chatFontSizeSp,
        chatOpacityPercent = initial.chatOpacityPercent,
        chatMessageLimit = initial.chatMessageLimit,
        chatFadeTopEnabled = initial.chatFadeTopEnabled,
        chatAutoEraseEnabled = initial.chatAutoEraseEnabled,
        onboardingCompleted = initial.onboardingCompleted,
        twitchDirectEnabled = twitchDirect,
        twitchStreamKey = twitchStreamKey.trim(),
        twitchIngestUrl = twitchIngestUrl.trim().ifBlank { initial.twitchIngestUrl },
        telemetryEnabled = telemetryEnabled,
        telemetryPassword = telemetryPassword.trim(),
        expertMode = expertMode,
    )

    // диагностика в письме — по тому, что сейчас на экране; при невалидных полях
    // buildSettings() упал бы на requireNotNull, поэтому берём последнее сохранённое
    fun feedbackSettings(): StreamSettings = if (valid) buildSettings() else initial

    // сохраняем только при валидных полях — иначе просто выходим, не портя сохранённые настройки
    fun saveAndBack() {
        if (valid) onSave(buildSettings())
        onBack()
    }

    // рекомендации для H.265 по гайду belabox: сложность сцены решает не меньше разрешения —
    // статичная комната прощает низкий битрейт, улица с листвой и движением просит почти вдвое больше
    val (recIndoorKbps, recOutdoorKbps) = when {
        is1080p && is60fps -> 6_500 to 10_000
        is1080p -> 4_500 to 8_000
        is60fps -> 3_500 to 5_500
        else -> 2_500 to 4_000
    }

    fun applyAddresses(change: ServerAddresses.() -> ServerAddresses) {
        val changed = ServerAddresses(host.trim(), homeHost.trim(), obsHost.trim()).change()
        host = changed.host
        homeHost = changed.homeHost
        obsHost = changed.obsHost
    }

    if (showScanner) {
        QrScannerScreen(
            onResult = { payload ->
                when (payload) {
                    is QrPayload.ObsConnect -> {
                        applyAddresses { withObsCode(payload.host) }
                        obsPort = payload.port.toString()
                        obsPassword = payload.password
                        obsEnabled = true
                    }

                    is QrPayload.ServerConfig -> {
                        (payload.host ?: payload.srtlaHost)?.let {
                            // и пустой домашний тоже: прежний был от другого сервера
                            applyAddresses {
                                withServerCode(it, payload.homeHost, carriesObs = payload.obsPort != null || payload.obsPassword != null)
                            }
                        }
                        payload.port?.let { port = it.toString() }
                        payload.srtlaPort?.let { srtlaPort = it.toString() }
                        payload.streamName?.let { streamName = it }
                        payload.passphrase?.let { passphrase = it }
                        payload.bonding?.let { bonding = it }
                        payload.obsPort?.let {
                            obsPort = it.toString()
                            obsEnabled = true
                        }
                        payload.obsPassword?.let {
                            obsPassword = it
                            obsEnabled = true
                        }
                        // только пароль: отправлять данные об эфире человек решает сам
                        payload.telemetryPassword?.let { telemetryPassword = it }
                    }

                    is QrPayload.Unknown ->
                        toast(qrUnrecognized)
                }
                showScanner = false
            },
            onBack = { showScanner = false },
        )
        return
    }

    if (showFeedback) {
        FeedbackScreen(
            settings = feedbackSettings(),
            sessionLog = sessionLog,
            onBack = { showFeedback = false },
        )
        return
    }

    BackHandler(onBack = ::saveAndBack)

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // раскрытый складной и планшет: колонка шириной с большой телефон по центру, а не строки
                // настроек через весь экран
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            DiscordTopBar(
                title = stringResource(Res.string.settings_title),
                onBack = ::saveAndBack,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        listOf(
                            stringResource(Res.string.settings_mode_novice) to false,
                            stringResource(Res.string.settings_mode_expert) to true,
                        ).forEach { (label, isExpert) ->
                            val selected = expertMode == isExpert
                            Text(
                                text = label,
                                color = if (selected) DiscordColors.onAccent else DiscordColors.textSecondary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .clip(ButtonShape)
                                    .background(if (selected) DiscordColors.accent else Color.Transparent)
                                    .clickable { expertMode = isExpert }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                },
            )

            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SectionLabel(stringResource(Res.string.settings_section_server))
                SettingsCard {
                    DiscordSegmentedRow(
                        label = stringResource(Res.string.onboarding_section_destination),
                        options = listOf(
                            stringResource(Res.string.settings_destination_own_server),
                            stringResource(Res.string.settings_destination_twitch_direct),
                        ),
                        selectedIndex = if (twitchDirect) 1 else 0,
                        onSelect = { twitchDirect = it == 1 },
                        info = stringResource(Res.string.settings_twitch_direct_info),
                    )
                    RowDivider()
                    if (twitchDirect) {
                        if (onTwitchLogin != null && onTwitchLogout != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    StatusDot(if (twitchLoggedIn) DiscordColors.green else DiscordColors.textMuted)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(
                                            if (twitchLoggedIn) {
                                                Res.string.settings_twitch_connected
                                            } else {
                                                Res.string.settings_twitch_not_connected
                                            },
                                        ),
                                        color = DiscordColors.textSecondary,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        if (twitchLoggedIn) {
                                            Res.string.settings_twitch_logout_button
                                        } else {
                                            Res.string.settings_twitch_login_button
                                        },
                                    ),
                                    color = DiscordColors.blurple,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier
                                        .clip(ButtonShape)
                                        .clickable(
                                            onClick = { if (twitchLoggedIn) onTwitchLogout() else onTwitchLogin() },
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                        // новичку ключ показывать незачем — при логине он подтягивается сам (LaunchedEffect выше);
                        // руками лезть приходится только если аккаунта нет, подтянуть не вышло, либо это режим эксперта
                        val keyFieldNeeded = twitchStreamKey.isBlank() && !twitchFetching
                        if (expertMode || keyFieldNeeded) {
                            RowDivider()
                            DiscordField(
                                label = stringResource(Res.string.settings_twitch_stream_key_label),
                                value = twitchStreamKey,
                                onValueChange = {
                                    twitchStreamKey = it
                                    twitchFetchError = null
                                },
                                isError = twitchStreamKey.isBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                info = stringResource(Res.string.settings_twitch_stream_key_info),
                                trailingIcon = if (onFetchTwitchStreamKey != null) {
                                    {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(ButtonShape)
                                                .clickable(enabled = !twitchFetching, onClick = { fetchTwitchKey() }),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painter = painterResource(Res.drawable.refresh),
                                                contentDescription = stringResource(
                                                    if (twitchFetching) {
                                                        Res.string.settings_twitch_fetch_key_button_loading
                                                    } else {
                                                        Res.string.settings_twitch_fetch_key_button
                                                    },
                                                ),
                                                tint = if (twitchFetching) DiscordColors.textMuted else DiscordColors.blurple,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                            twitchFetchError?.let {
                                Text(
                                    text = it,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }
                        }
                        AnimatedVisibility(
                            visible = expertMode,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column {
                                RowDivider()
                                DiscordField(
                                    label = stringResource(Res.string.settings_ingest_url_label),
                                    value = twitchIngestUrl,
                                    onValueChange = { twitchIngestUrl = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    info = stringResource(Res.string.settings_ingest_url_info),
                                )
                            }
                        }
                    } else {
                        Row {
                            DiscordField(
                                label = stringResource(Res.string.settings_host_label),
                                value = host,
                                onValueChange = { host = it },
                                // хост — это IP: Decimal даёт цифровую панель с точкой
                                keyboardType = KeyboardType.Decimal,
                                isError = host.isBlank(),
                                modifier = Modifier.weight(2f),
                                info = stringResource(Res.string.settings_host_info),
                                trailingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(ButtonShape)
                                            .clickable(onClick = { showScanner = true }),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(Res.drawable.cam),
                                            contentDescription = null,
                                            tint = DiscordColors.textSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                },
                            )
                            DiscordField(
                                label = stringResource(Res.string.settings_port_label),
                                value = if (bonding) srtlaPort else port,
                                onValueChange = { if (bonding) srtlaPort = it else port = it },
                                keyboardType = KeyboardType.Number,
                                isError = !activePortValid,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        RowDivider()
                        DiscordField(
                            label = stringResource(Res.string.settings_stream_name_label),
                            value = streamName,
                            onValueChange = { streamName = it },
                            isError = streamName.isBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            info = stringResource(Res.string.settings_stream_name_info),
                        )
                        AnimatedVisibility(
                            visible = expertMode,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column {
                                RowDivider()
                                HomeHostField(value = homeHost, onValueChange = { homeHost = it })
                                RowDivider()
                                DiscordSwitchRow(
                                    label = stringResource(Res.string.settings_bonding_label),
                                    checked = bonding,
                                    onCheckedChange = { bonding = it },
                                    info = stringResource(Res.string.settings_bonding_info),
                                )
                                RowDivider()
                                DiscordField(
                                    label = stringResource(Res.string.settings_passphrase_label),
                                    value = passphrase,
                                    onValueChange = { passphrase = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    info = stringResource(Res.string.settings_passphrase_info),
                                )
                                RowDivider()
                                DiscordStepperField(
                                    label = stringResource(Res.string.settings_latency_label),
                                    value = latency,
                                    onValueChange = { latency = it },
                                    min = 20,
                                    max = 8_000,
                                    step = 100,
                                    isError = !latencyValid,
                                    info = stringResource(Res.string.settings_latency_info),
                                )
                            }
                        }
                    }
                }

                SectionLabel(stringResource(Res.string.settings_section_video))
                SettingsCard {
                    DiscordSegmentedRow(
                        label = stringResource(Res.string.settings_resolution_label),
                        options = listOf("720p", "1080p"),
                        selectedIndex = if (is1080p) 1 else 0,
                        onSelect = { is1080p = it == 1 },
                    )
                    RowDivider()
                    DiscordStepperField(
                        label = stringResource(Res.string.settings_bitrate_label),
                        value = bitrate,
                        onValueChange = { bitrate = it },
                        min = 500,
                        max = 20_000,
                        step = 100,
                        isError = !bitrateValid,
                        info = stringResource(Res.string.settings_bitrate_info),
                        trailing = {
                            RecommendChip(
                                text = stringResource(Res.string.settings_preset_indoor, recIndoorKbps),
                                selected = bitrateInt == recIndoorKbps,
                                onClick = { bitrate = recIndoorKbps.toString() },
                            )
                            Spacer(Modifier.width(6.dp))
                            RecommendChip(
                                text = stringResource(Res.string.settings_preset_outdoor, recOutdoorKbps),
                                selected = bitrateInt == recOutdoorKbps,
                                onClick = { bitrate = recOutdoorKbps.toString() },
                            )
                        },
                    )
                    AnimatedVisibility(
                        visible = expertMode,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        Column {
                            RowDivider()
                            DiscordSegmentedRow(
                                label = stringResource(Res.string.settings_fps_label),
                                options = listOf("24 fps", "60 fps"),
                                selectedIndex = if (is60fps) 1 else 0,
                                onSelect = { is60fps = it == 1 },
                            )
                        }
                    }
                }

                // пульт OBS предполагает свою машину-сервер рядом — со стримом напрямую в Twitch не сочетается
                AnimatedVisibility(
                    visible = expertMode && !twitchDirect,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SectionLabel(stringResource(Res.string.settings_section_obs))
                        SettingsCard {
                            DiscordSwitchRow(
                                label = stringResource(Res.string.settings_obs_toggle_label),
                                checked = obsEnabled,
                                onCheckedChange = { obsEnabled = it },
                                info = stringResource(Res.string.settings_obs_info),
                            )
                            if (obsEnabled) {
                                RowDivider()
                                Row {
                                    DiscordField(
                                        label = stringResource(Res.string.settings_obs_port_label),
                                        value = obsPort,
                                        onValueChange = { obsPort = it },
                                        keyboardType = KeyboardType.Number,
                                        isError = !obsPortValid,
                                        modifier = Modifier.weight(1f),
                                    )
                                    DiscordField(
                                        label = stringResource(Res.string.settings_obs_password_label),
                                        value = obsPassword,
                                        onValueChange = { obsPassword = it },
                                        modifier = Modifier.weight(2f),
                                        info = stringResource(Res.string.settings_obs_password_info),
                                    )
                                }
                                RowDivider()
                                ObsHostField(value = obsHost, onValueChange = { obsHost = it })
                            }
                        }
                    }
                }

                if (telemetry != null) {
                    SectionLabel(stringResource(Res.string.settings_section_telemetry))
                    TelemetryCard(
                        control = telemetry,
                        // проверяем и показываем то, что на экране, а не то, что сохранено
                        settings = initial.copy(
                            host = host.trim(),
                            bondingEnabled = bonding && !twitchDirect,
                            srtlaHost = host.trim(),
                            srtlaPort = srtlaPortInt?.takeIf { srtlaPortValid } ?: TELEMETRY_PORT,
                            homeHost = homeHost,
                            twitchDirectEnabled = twitchDirect,
                            telemetryEnabled = telemetryEnabled,
                            telemetryPassword = telemetryPassword.trim(),
                        ),
                        savedPassword = initial.telemetryPassword,
                        onEnabledChange = { telemetryEnabled = it },
                        onPasswordChange = { telemetryPassword = it },
                    )
                    Spacer(Modifier.height(8.dp))
                }

                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showFeedback = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.settings_feedback_open_button),
                            color = DiscordColors.blurple,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun RecommendChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        color = if (selected) DiscordColors.onAccent else DiscordColors.textSecondary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(ButtonShape)
            .background(if (selected) DiscordColors.accent else DiscordColors.inputBackground)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
    )
}
