package n7.bondcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import n7.bondcast.DiscordColors
import n7.bondcast.camerax.CameraHost
import n7.bondcast.chat.impl.ChatController
import n7.bondcast.chat.impl.ChatPhase
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.obs.ObsController
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.MissingDestination
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.forAir
import n7.bondcast.settings.forChat
import n7.bondcast.settings.missingDestination
import n7.bondcast.settings.usesObs
import n7.bondcast.steps.StepsCounter
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.stream.LinkSignal
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.USB_CAMERA_ID
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.ThermalMonitor
import n7.bondcast.ui.components.ChatIcon
import n7.bondcast.ui.components.ChatPanel
import n7.bondcast.ui.components.DestinationCard
import n7.bondcast.ui.components.GearIcon
import n7.bondcast.ui.components.GoLiveButton
import n7.bondcast.ui.components.LinkIcon
import n7.bondcast.ui.components.LinkPanel
import n7.bondcast.ui.components.NoticeCard
import n7.bondcast.ui.components.OverlaysIcon
import n7.bondcast.ui.components.OverlaysPage
import n7.bondcast.ui.components.OverlaysPanel
import n7.bondcast.ui.components.Rail
import n7.bondcast.ui.components.RailButton
import n7.bondcast.ui.components.ServerTroubleCard
import n7.bondcast.ui.components.StepsOverlaySection
import n7.bondcast.ui.components.StickerBadge
import n7.bondcast.ui.components.ViewersPanel
import n7.bondcast.ui.components.diagonalStripesBackground
import org.jetbrains.compose.resources.stringResource

/**
 * Экран эфира: кадр, наклейка, кнопка и ряд справа.
 *
 * Скорости, сети, температуру и шаги здесь не читаем — только внутри того, что их показывает. Одна собранная в корне цифра
 * перерисовывала бы весь экран каждую секунду, а он висит поверх камеры часами.
 */
@Composable
public fun StreamScreen(
    controller: StreamController,
    linkWatch: LinkWatch,
    settings: StreamSettings?,
    onOpenSettings: () -> Unit,
    onUpdateSettings: (StreamSettings) -> Unit,
    thermalMonitor: ThermalMonitor,
    mitigations: ThermalMitigations,
    obsController: ObsController,
    chatController: ChatController,
    overlayCompositor: OverlayCompositor,
    stepsCounter: StepsCounter,
    stepsOverlay: StepsOverlay,
    twitchStatus: String,
    twitchLoggedIn: Boolean,
    onTwitchLogin: () -> Unit,
    onTwitchLogout: () -> Unit,
    twitchViewerCount: Int?,
    twitchViewerNames: List<String>,
    cameraHost: CameraHost,
    serverTrouble: ServerTrouble?,
    /** null — на этой платформе мемов нет. */
    memes: MemesPart? = null,
    voting: VotingPart? = null,
    donations: DonationsPart? = null,
) {
    // в сборке без донатов о них ни слова
    val giving = donations?.takeIf { it.isAvailable }
    val panels = rememberPanels()
    val tuning = rememberCameraTuning()
    val phase by controller.phase.collectAsState()
    val onAir = phase != StreamPhase.Idle
    val expert = settings?.expertMode == true
    val stepsWanted = settings?.stepsOverlayEnabled == true
    val stepsStatus by stepsCounter.status.collectAsState()
    val stepsOn = stepsStatus.onAir(stepsWanted)
    // без датчика шагов в окне нет — кроме тех, кто их включал: там написано, почему их не видно
    val showSteps = stepsCounter.available || stepsWanted
    // с этими настройками эфир и пойдёт: у новичка числа «Эксперта» не действуют
    val air = settings?.forAir()

    // датчики опрашиваем одним потоком на кнопку и окно, и только пока их видно
    val scope = rememberCoroutineScope()
    val heat = remember(thermalMonitor) { thermalMonitor.states().shareIn(scope, SharingStarted.WhileSubscribed(), replay = 1) }

    LaunchedEffect(air) { if (air != null) controller.engine.prepare(air) }
    CameraTuningEffects(cameraHost, tuning)
    // Пока открыт экран эфира, телефон не блокируется: блокировка рвала бы стрим, а до старта
    // мешала бы навести камеру. Не по превью — его выключают ради охлаждения, а эфир продолжается.
    KeepScreenOn(true)
    val brightness by mitigations.screenBrightness.collectAsState()
    ScreenBrightness(brightness)
    if (stepsWanted) StepsSensor(stepsCounter)
    if (settings != null && stepsOn) StepsOnAir(settings, onUpdateSettings, stepsCounter, stepsOverlay, overlayCompositor)
    if (settings?.chatEnabled == true) ChatConnected(chatController)
    PanelsBack(panels)
    var placing by rememberSaveable { mutableStateOf(false) }
    // открытая страница окна «На кадре»; null — само окно
    var page by rememberSaveable { mutableStateOf<OverlaysPage?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Кадр вписан в соотношение эфира, а не растянут на весь экран: в ландшафте телефон шире 16:9, и стример видел бы не
        // то, что уходит зрителям.
        Frame(controller, cameraHost, mitigations, onAir, air?.let { it.width.toFloat() / it.height } ?: DEFAULT_ASPECT, panels) { aspect ->
            FrameHandles(aspect, cameraHost, stepsOverlay.takeIf { stepsOn }, settings, onUpdateSettings)
        }

        // мему и карточке выбирают место — на экране только кадр. Открытое окно вернётся само
        if (placing && settings != null) {
            MemePlacer(memes?.controller?.takeIf { settings.memesEnabled }, air?.let { it.width.toFloat() / it.height } ?: DEFAULT_ASPECT, settings, onUpdateSettings) { placing = false }
            return@Box
        }

        val missing = settings?.missingDestination
        var refused by rememberSaveable { mutableStateOf(false) }
        val airSince by controller.airSinceEpochMs.collectAsState()
        Box(Modifier.fillMaxSize()) {
            // Кнопка первой, хотя лежит выше всех: чат встаёт сбоку от неё, и к его раскладке ширина уже известна. Иначе первый
            // кадр чат рисовал бы не на своём месте.
            var goLiveWidth by remember { mutableIntStateOf(0) }
            GoLiveButton(
                streaming = onAir,
                onClick = {
                    when {
                        onAir -> controller.stop()
                        missing == null -> controller.start()
                        else -> {
                            refused = true
                            panels.close()
                        }
                    }
                },
                modifier = Modifier
                    .zIndex(1f)
                    .align(Alignment.BottomCenter)
                    // клавиатура кнопку закрывает, а не поднимает: рядом с полем её задели бы пальцем
                    .windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))
                    .padding(bottom = 20.dp)
                    .onSizeChanged { goLiveWidth = it.width },
            )
            if (settings?.chatEnabled == true) {
                val density = LocalDensity.current
                ChatOnAir(chatController, settings.forChat(), goLiveWidth = { with(density) { goLiveWidth.toDp() } })
            }
            Status(phase, airSince, twitchViewerCount, linkWatch, serverTrouble, missing.takeIf { refused }, onOpenSettings, panels, memes, voting, giving) {
                page = OverlaysPage.VOTE
                panels.toggle(Panel.OVERLAYS)
            }
        }

        Rail(
            Modifier
                .align(Alignment.CenterEnd)
                // снизу полоска жестов ряду не мешает, она по центру: отступить и от неё — семи кнопкам не хватит высоты
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                        .union(WindowInsets.displayCutout)
                        .union(WindowInsets(top = 12.dp, bottom = 8.dp)),
                )
                .padding(end = 8.dp)
                .fillMaxHeight(),
        ) {
            CameraRailButton(controller, cameraHost, tuning, panels)
            LinkRailButton(linkWatch, panels)
            HeatRailButton(heat, mitigations, expert, panels)
            if (settings?.usesObs == true) ObsRailButton(obsController, panels)
            RailButton(stringResource(Res.string.rail_chat), panels.isOpen(Panel.CHAT), { panels.toggle(Panel.CHAT) }) { ChatIcon(color = it) }
            if (showSteps || memes != null || voting != null || giving != null) {
                val onOverlays = {
                    if (!panels.isOpen(Panel.OVERLAYS)) page = null
                    panels.toggle(Panel.OVERLAYS)
                }
                RailButton(stringResource(Res.string.rail_overlays), panels.isOpen(Panel.OVERLAYS), onOverlays) {
                    OverlaysIcon(color = it)
                }
            }
            RailButton(stringResource(Res.string.rail_settings), active = false, onClick = onOpenSettings, enabled = !onAir) { GearIcon(color = it) }
        }

        PanelSlot(panels, Panel.LINK) { LinkPanel(controller, linkWatch, serverTrouble, expert, panels::close) }
        PanelSlot(panels, Panel.HEAT) { HeatPanelHost(heat, mitigations, expert, panels) }
        PanelSlot(panels, Panel.CAMERA) { CameraPanelHost(controller, cameraHost, tuning, mitigations, expert, panels::close) }
        PanelSlot(panels, Panel.OBS) { ObsPanelHost(obsController, expert, panels::close) }
        PanelSlot(panels, Panel.VIEWERS) { ViewersPanel(twitchViewerCount ?: 0, twitchViewerNames, panels::close) }
        PanelSlot(panels, Panel.OVERLAYS) {
            val open = page
            if (open == OverlaysPage.VOTE && voting != null) {
                VotePageHost(voting, onTwitchLogin, onBack = { page = null }, onClose = panels::close)
                return@PanelSlot
            }
            if (open == OverlaysPage.DONATIONS && giving != null) {
                DonationsPageHost(giving.desk, onBack = { page = null }, onClose = panels::close)
                return@PanelSlot
            }
            if ((open == OverlaysPage.ORDERS || open == OverlaysPage.MINE) && memes != null) {
                MemesPageHost(memes, open, onBack = { page = null }, onClose = panels::close)
                return@PanelSlot
            }
            OverlaysPanel(expert, panels::close) {
                // первой: ниже мемов её не видно без прокрутки
                if (voting != null) VoteRow(voting) { page = OverlaysPage.VOTE }
                if (showSteps) {
                    StepsOverlaySection(
                        wanted = stepsWanted,
                        status = stepsStatus,
                        onEnabled = { on -> settings?.let { onUpdateSettings(it.copy(stepsOverlayEnabled = on)) } },
                        // база — сырое показание датчика на момент нажатия, дальше вычитаем её
                        onReset = { settings?.let { onUpdateSettings(it.copy(stepsBaseline = stepsCounter.rawSteps.value)) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (giving != null && settings != null) {
                    // громкость и место на кадре общие, показываем один раз
                    val hasCommon = memes == null || !settings.memesEnabled
                    DonationsPanelHost(giving, settings, onUpdateSettings, hasCommon, { placing = true }) { page = OverlaysPage.DONATIONS }
                }
                if (memes != null && settings != null) MemesPanelHost(memes, settings, onUpdateSettings, controller, onTwitchLogin, { page = it }) { placing = true }
            }
        }
        if (settings != null) {
            PanelSlot(panels, Panel.CHAT) {
                val chatPhase by chatController.phase.collectAsState()
                val unknown = twitchLoggedIn && settings.chatChannel.isNotBlank() && chatPhase == ChatPhase.UNAVAILABLE
                ChatPanel(settings, onUpdateSettings, twitchStatus, twitchLoggedIn, unknown, onTwitchLogin, onTwitchLogout, panels::close)
            }
        }
    }
}

/** Наклейка, а под ней — играющий донат или мем и записка или карточка с поломкой. Окно слева встаёт на то же место, и под ним их не видно. */
@Composable
private fun BoxScope.Status(
    phase: StreamPhase,
    airSinceEpochMs: Long?,
    viewers: Int?,
    watch: LinkWatch,
    trouble: ServerTrouble?,
    missing: MissingDestination?,
    onOpenSettings: () -> Unit,
    panels: PanelManager,
    memes: MemesPart?,
    voting: VotingPart?,
    donations: DonationsPart?,
    onVote: () -> Unit,
) {
    if (panels.anyOpen && !panels.isOpen(Panel.CHAT)) return
    Column(
        modifier = Modifier
            .align(Alignment.TopStart)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(start = 16.dp, top = 14.dp, end = 64.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // значок связи краснеет на весь обрыв: попытки внутри него — всё ещё то же переподключение
        val signal by watch.signal.collectAsState()
        val reached by watch.reached.collectAsState()
        val picture by watch.picture.collectAsState()
        StickerBadge(
            phase = phase,
            reconnecting = signal == LinkSignal.BAD,
            reached = reached,
            airSinceEpochMs = airSinceEpochMs,
            picture = picture,
            viewerCount = viewers,
            onViewersClick = { panels.toggle(Panel.VIEWERS) },
        )
        if (voting != null) VotePlaque(voting, onVote)
        if (donations != null) DonationPlaque(donations.desk)
        if (memes != null) MemePlaque(memes.controller)
        // про поломку сервера важнее, чем про сети: записка подождёт или устареет
        when {
            missing != null && phase == StreamPhase.Idle -> DestinationCard(missing, onOpenSettings)
            trouble != null -> ServerTroubleCard(trouble)
            else -> NoticeCard(watch)
        }
    }
}

@Composable
private fun PanelsBack(panels: PanelManager) {
    BackHandler(enabled = panels.anyOpen, onBack = panels::close)
}

/** Картинка с камеры, а поверх неё — то, что двигают пальцем. Касание мимо открытого окна закрывает его. */
@Composable
private fun BoxScope.Frame(
    controller: StreamController,
    host: CameraHost,
    mitigations: ThermalMitigations,
    onAir: Boolean,
    aspect: Float,
    panels: PanelManager,
    handles: @Composable (aspect: Float) -> Unit,
) {
    val preview by mitigations.previewEnabled.collectAsState()
    val camera by controller.currentCamera.collectAsState()
    if (preview) {
        val pip by host.pipWanted.collectAsState()
        host.Preview(
            cameraId = camera?.id,
            aspectRatio = aspect,
            // с врезкой фокус и зум по тапу отключаем: иначе жест достаётся камере и врезка не двигается
            gesturesEnabled = !pip,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Box(Modifier.fillMaxSize().diagonalStripesBackground())
        PreviewOff(onAir, onRestore = { mitigations.setPreviewEnabled(true) }, Modifier.align(Alignment.Center))
    }
    if (panels.anyOpen) Box(Modifier.fillMaxSize().pointerInput(panels) { detectTapGestures { panels.close() } })
    // хваты выше подложки: рамку шагов двигают и при открытом окне «На кадре», оно само это и предлагает
    if (preview && camera?.id != USB_CAMERA_ID) handles(aspect)
}

@Composable
private fun LinkRailButton(watch: LinkWatch, panels: PanelManager) {
    val signal by watch.signal.collectAsState()
    val reached by watch.reached.collectAsState()
    RailButton(
        label = stringResource(Res.string.rail_link),
        active = panels.isOpen(Panel.LINK),
        onClick = { panels.toggle(Panel.LINK) },
        attention = when (signal) {
            LinkSignal.BAD -> DiscordColors.danger
            LinkSignal.WARN -> DiscordColors.yellow
            LinkSignal.GOOD, LinkSignal.OFF -> null
        },
        state = when (signal) {
            LinkSignal.BAD -> stringResource(if (reached) Res.string.rail_link_bad else Res.string.link_title_no_connection)
            LinkSignal.WARN -> stringResource(Res.string.rail_link_warn)
            LinkSignal.GOOD -> stringResource(Res.string.rail_link_good)
            LinkSignal.OFF -> null
        },
    ) { LinkIcon(color = it, bars = signal.bars) }
}

/** Соотношение кадра эфира, пока настройки не загрузились. */
private const val DEFAULT_ASPECT = 16f / 9f
