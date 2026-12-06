package n7.bondcast.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.PowerManager
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.NightModeIndicator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import n7.bondcast.DiscordColors
import n7.bondcast.camerax.CameraControlBus
import n7.bondcast.camerax.CameraXPreviewBus
import n7.bondcast.camerax.PipLayout
import n7.bondcast.camerax.setAeAwbLock
import n7.bondcast.camerax.setLowLightBoost
import n7.bondcast.chat.impl.ChatController
import n7.bondcast.feature.stream.R
import n7.bondcast.obs.ObsController
import n7.bondcast.obs.ObsPhase
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayLayout
import n7.bondcast.overlay.OverlayPoint
import n7.bondcast.settings.StreamSettings
import n7.bondcast.steps.StepsBadge
import n7.bondcast.steps.StepsCounter
import n7.bondcast.steps.StepsMath
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.stream.HealthLevel
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.USB_CAMERA_ID
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.ThermalMonitor
import n7.bondcast.thermal.ThermalState
import n7.bondcast.thermal.ThermalStatus
import n7.bondcast.ui.components.AttentionLevel
import n7.bondcast.ui.components.CameraIcon
import n7.bondcast.ui.components.CameraPanel
import n7.bondcast.ui.components.ChatIcon
import n7.bondcast.ui.components.ChatOverlay
import n7.bondcast.ui.components.ChatPanel
import n7.bondcast.ui.components.ConnectionHealthChip
import n7.bondcast.ui.components.FlameIcon
import n7.bondcast.ui.components.GearIcon
import n7.bondcast.ui.components.GoLiveButton
import n7.bondcast.ui.components.ObsIcon
import n7.bondcast.ui.components.ObsPanel
import n7.bondcast.ui.components.OverlaysIcon
import n7.bondcast.ui.components.OverlaysPanel
import n7.bondcast.ui.components.RailButton
import n7.bondcast.ui.components.RailFadeColumn
import n7.bondcast.ui.components.StatsIcon
import n7.bondcast.ui.components.StatusDot
import n7.bondcast.ui.components.StepsOverlaySection
import n7.bondcast.ui.components.StickerBadge
import n7.bondcast.ui.components.ThermalPanel
import n7.bondcast.ui.components.ViewersPanel
import n7.bondcast.ui.components.diagonalStripesBackground
import n7.bondcast.ui.components.healthColor
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.StreetSectionLabel
import n7.bondcast.ui.street.StreetStatCard
import n7.bondcast.ui.street.streetBody
import n7.bondcast.uvc.UvcPreviewBus
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import kotlin.math.roundToInt

@Composable
public fun StreamScreen(
    controller: StreamController,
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
) {
    val phase by controller.phase.collectAsState()
    val currentCamera by controller.currentCamera.collectAsState()
    val cameras by controller.cameras.collectAsState()
    // health тикает 1Гц в эфире — читаем его только внутри derivedStateOf, чтобы корень экрана
    // рекомпозился на смену уровня внимания, а не на каждый тик статистики
    val healthState = controller.health.collectAsState()
    val panels = remember { PanelManager() }

    val thermalFlow = remember(thermalMonitor) { thermalMonitor.states() }
    val thermalState by thermalFlow.collectAsState(initial = ThermalState.UNKNOWN)
    val previewEnabled by mitigations.previewEnabled.collectAsState()

    // управление CameraX (стабилизация/AE-AWB/LLB/зум) — недоступно для USB-камеры
    val camera by CameraControlBus.camera.collectAsState()
    val pipSupported by CameraControlBus.pipSupported.collectAsState()
    val pipWanted by CameraControlBus.pipWanted.collectAsState()
    val pipLayout by CameraControlBus.pipLayout.collectAsState()
    val stabilizationWanted by CameraControlBus.stabilizationWanted.collectAsState()
    val stabilizationActive by CameraControlBus.stabilizationActive.collectAsState()
    val stabilizationSupported by CameraControlBus.stabilizationSupported.collectAsState()
    val noiseReductionWanted by CameraControlBus.noiseReductionWanted.collectAsState()
    val noiseReductionSupported by CameraControlBus.noiseReductionSupported.collectAsState()
    var aeAwbLocked by remember { mutableStateOf(false) }
    var llbEnabled by remember { mutableStateOf(false) }
    val cameraControlsAvailable = currentCamera?.id != USB_CAMERA_ID && camera != null
    val llbAvailable = camera?.cameraInfo?.isLowLightBoostSupported() == true
    LaunchedEffect(camera, aeAwbLocked) { camera?.let { setAeAwbLock(it, aeAwbLocked) } }
    LaunchedEffect(camera, llbEnabled) { camera?.let { setLowLightBoost(it, llbEnabled) } }

    // экспозиция: индекс сбрасывается на новой камере (после переключения/ребайнда), поэтому переприменяем при каждой смене camera
    var exposureIndex by remember { mutableStateOf(0) }
    val exposureState = camera?.cameraInfo?.exposureState
    val exposureSupported = exposureState?.isExposureCompensationSupported() == true
    val exposureRange = exposureState?.exposureCompensationRange?.let { it.lower..it.upper } ?: 0..0
    val exposureStepEv = exposureState?.exposureCompensationStep?.toFloat() ?: 0f
    LaunchedEffect(camera, exposureIndex) {
        camera?.cameraControl?.setExposureCompensationIndex(exposureIndex.coerceIn(exposureRange))
    }

    // «сцена тёмная — включить ночной режим?» — LiveData без доп. зависимости на lifecycle-livedata-ktx
    var nightModeIndicator by remember { mutableStateOf(NightModeIndicator.UNKNOWN) }
    DisposableEffect(camera) {
        val liveData = camera?.cameraInfo?.nightModeIndicator
        val observer = Observer<Int> { nightModeIndicator = it }
        liveData?.observeForever(observer)
        onDispose { liveData?.removeObserver(observer) }
    }
    val nightModeSuggested = nightModeIndicator == NightModeIndicator.RECOMMENDED && !llbEnabled

    val brightness by mitigations.screenBrightness.collectAsState()
    val bitrateCap by mitigations.bitrateCapFraction.collectAsState()

    val obsConfigured = settings?.obsEnabled == true && settings.obsHost.isNotBlank()
    val obsPhase by obsController.phase.collectAsState()
    // соединение живёт, только пока окно открыто; isOpen ловит и ✕, и скрим, и вытеснение другим окном
    val obsOpen = panels.isOpen(PANEL_OBS)
    LaunchedEffect(obsOpen) { obsController.setPanelVisible(obsOpen) }
    DisposableEffect(obsController) {
        onDispose { obsController.setPanelVisible(false) }
    }

    // чат — оверлей слева (когда включён), настраивается меню справа (chatMenuOpen);
    // и то и другое живёт мимо PanelManager, поэтому не гасит панели и не трогает камеру
    val chatOn = settings?.chatEnabled == true
    var chatMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(chatOn) { chatController.setActive(chatOn) }
    DisposableEffect(chatController) { onDispose { chatController.setActive(false) } }
    val chatMessages by chatController.messages.collectAsState()

    // шагомер — первый оверлей, который запекается в кадр. Датчик крутится, только пока оверлей
    // включён: в выключенном виде счётчик никому не нужен, а пробуждения стоят батареи
    val stepsOn = settings?.stepsOverlayEnabled == true
    val rawSteps by stepsCounter.rawSteps.collectAsState()
    val stepsBaseline = settings?.stepsBaseline ?: 0
    val walkedSteps = StepsMath.displayed(rawSteps, stepsBaseline)
    // пока палец ведёт рамку, позиция живёт в памяти, а в настройки уходит один раз — на отпускании.
    // Писать каждое событие жеста в DataStore нельзя: он отвечает медленнее, чем идут события, и
    // сдвиг считался бы от последней записанной позиции — почти все движения терялись бы
    var stepsDrag by remember { mutableStateOf<OverlayPoint?>(null) }
    val stepsPosition = stepsDrag ?: StepsBadge.migrated(
        OverlayPoint(
            settings?.stepsOverlayX ?: StepsBadge.DEFAULT_X,
            settings?.stepsOverlayY ?: StepsBadge.DEFAULT_Y,
        ),
    )
    DisposableEffect(stepsOn) {
        if (stepsOn) stepsCounter.start()
        onDispose { stepsCounter.stop() }
    }
    DisposableEffect(stepsOn, overlayCompositor) {
        if (stepsOn) overlayCompositor.register(stepsOverlay)
        onDispose { overlayCompositor.unregister(stepsOverlay) }
    }
    // телефон перезагружали — датчик начал счёт заново, и сохранённая база стала больше сырого
    // числа. Оставить её нельзя: счётчик показывал бы прошлую сессию, а не эту
    LaunchedEffect(rawSteps, stepsBaseline, settings) {
        val current = settings ?: return@LaunchedEffect
        if (rawSteps > 0 && StepsMath.baselineStale(rawSteps, stepsBaseline)) {
            onUpdateSettings(current.copy(stepsBaseline = 0))
        }
    }
    // оверлей рисуется на своём потоке и читает поля, а не состояние Compose — обновляем их
    // после композиции, иначе это была бы запись в разделяемую память прямо из тела @Composable
    SideEffect {
        stepsOverlay.steps = walkedSteps
        stepsOverlay.position = stepsPosition
    }

    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }
    LaunchedEffect(brightness, window) {
        val target = window ?: return@LaunchedEffect
        target.attributes = target.attributes.apply {
            screenBrightness = brightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }
    DisposableEffect(window) {
        onDispose {
            window?.let {
                it.attributes = it.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }

    LaunchedEffect(settings) {
        val current = settings ?: return@LaunchedEffect
        controller.engine.prepare(current)
    }

    val statsAttention by remember {
        derivedStateOf {
            when (healthState.value?.overall) {
                HealthLevel.BAD -> AttentionLevel.BAD
                HealthLevel.WARN -> AttentionLevel.WARN
                else -> AttentionLevel.NONE
            }
        }
    }
    val overallHealth by remember { derivedStateOf { healthState.value?.overall } }
    val thermalAttention = when {
        thermalState.status >= ThermalStatus.SEVERE || thermalState.heat >= 0.95f -> AttentionLevel.BAD
        thermalState.status >= ThermalStatus.MODERATE || thermalState.heat >= 0.65f -> AttentionLevel.WARN
        else -> AttentionLevel.NONE
    }
    val obsAttention = when (obsPhase) {
        ObsPhase.AuthFailed -> AttentionLevel.BAD
        is ObsPhase.Retrying -> AttentionLevel.WARN
        else -> AttentionLevel.NONE
    }
    val live = phase is StreamPhase.Live
    val flameFlicker = when (thermalAttention) {
        AttentionLevel.BAD -> 1f
        AttentionLevel.WARN -> 0.6f
        else -> 0.28f
    }
    val statsAgitation = when (statsAttention) {
        AttentionLevel.BAD -> 1f
        AttentionLevel.WARN -> 0.55f
        else -> 0.25f
    }

    // Кадр вписан в соотношение эфира, а не растянут на весь экран: экран телефона в ландшафте шире
    // 16:9 (2800x1260 ≈ 2.22:1), и fillMaxSize обрезал кадр по бокам — стример видел не то, что
    // уходило зрителям, а оверлеи уезжали за границу кадра. Соотношение берём из настроек, чтобы не
    // разъехаться при смене разрешения.
    val streamAspect = settings
        ?.let { it.width.toFloat() / it.height.toFloat() }
        ?: DEFAULT_STREAM_ASPECT

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (currentCamera?.id == USB_CAMERA_ID && previewEnabled) {
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) = UvcPreviewBus.set(holder.surface)

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = UvcPreviewBus.set(holder.surface)

                            override fun surfaceDestroyed(holder: SurfaceHolder) = UvcPreviewBus.set(null)
                        })
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (currentCamera?.id != USB_CAMERA_ID && previewEnabled) {
            val surfaceRequest by CameraXPreviewBus.request.collectAsState()
            // Складной раскрыли/сложили, окно поменяло размер: превью просим заново (выкл → вкл = ребинд),
            // иначе CameraX продолжает отдавать кадр в старую поверхность и на экране чёрное.
            val configuration = LocalConfiguration.current
            DisposableEffect(configuration.screenWidthDp, configuration.screenHeightDp) {
                CameraXPreviewBus.setWantPreview(true)
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose {
                    CameraXPreviewBus.setWantPreview(false)
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            surfaceRequest?.let { request ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(modifier = Modifier.aspectRatio(streamAspect)) {
                        CameraXViewfinder(
                            surfaceRequest = request,
                            modifier = Modifier.fillMaxSize(),
                            // встроенные жесты вьюфайндера (camera-compose 1.7) — учитывают sensor-to-buffer
                            // трансформ (crop/поворот/зеркало), в отличие от нашей прежней ручной обвязки
                            // в PiP таскаем врезку, поэтому фокус/зум по тапу отключаем — иначе жест
                            // перехватывается вьюфайндером и врезка не двигается
                            isTapToFocusEnabled = !pipWanted,
                            isPinchToZoomEnabled = !pipWanted,
                        )
                    }
                }
            }
        }

        if (!previewEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .diagonalStripesBackground(),
            )
        }

        // скрим лежит ПОД рейлом и панелями: тап мимо закрывает окно,
        // а иконки справа остаются кликабельными для переключения панелей
        if (panels.anyOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { panels.closeAll() },
            )
        }

        // чат рисуется ДО панелей — левые панели открываются поверх него
        if (chatOn) {
            ChatOverlay(
                messages = chatMessages,
                showNicknames = settings?.chatShowNicknames ?: true,
                showBadges = settings?.chatShowBadges ?: true,
                fontSizeSp = settings?.chatFontSizeSp ?: 14,
                opacityPercent = settings?.chatOpacityPercent ?: 80,
                fadeTopEnabled = settings?.chatFadeTopEnabled ?: false,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .width(400.dp)
                    .fillMaxHeight(),
            )
        }

        // Хваты перетаскиваемых оверлеев лежат ВЫШЕ чата. Полоса чата — 400dp во всю высоту поверх
        // превью, и она забирает касания себе на всей своей площади, даже когда в ней нет ни одного
        // сообщения. Пока хваты жили внутри превью (то есть под чатом), левую треть кадра нельзя было
        // ни рамкой, ни врезкой зацепить — жест туда просто не доходил.
        if (previewEnabled && currentCamera?.id != USB_CAMERA_ID) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.aspectRatio(streamAspect)) {
                    if (stepsOn) {
                        // рамка живёт в тех же долях кадра, что и оверлей, а кадр превью совпадает с
                        // эфирным — поэтому таскается она ровно там, где её увидят зрители
                        StepsDragTarget(
                            position = stepsPosition,
                            onPositionChange = { moved -> stepsDrag = moved },
                            onDragEnd = { moved ->
                                settings?.let {
                                    onUpdateSettings(it.copy(stepsOverlayX = moved.x, stepsOverlayY = moved.y))
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (pipWanted) {
                        // Врезка живёт в тех же долях кадра, что и CompositionSettings, а кадр превью
                        // совпадает с эфирным — поэтому позиция получается 1:1 у стримера и у зрителей
                        // без пересчёта под размер экрана.
                        PipDragTarget(
                            layout = pipLayout,
                            onLayoutChange = { CameraControlBus.setPipLayout(it) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StickerBadge(
                phase = phase,
                viewerCount = twitchViewerCount,
                onViewersClick = { panels.toggle(PANEL_VIEWERS) },
            )
            ConnectionHealthChip(overall = overallHealth)
        }

        val streaming = phase !is StreamPhase.Idle
        GoLiveButton(
            streaming = streaming,
            onClick = { if (streaming) controller.stop() else controller.start() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 20.dp),
        )

        RailFadeColumn(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 4.dp, end = 8.dp, bottom = 4.dp)
                .fillMaxHeight(),
        ) {
            var index = 0
            if (cameras.size >= 2) {
                val camActive = panels.isOpen(PANEL_CAMERAS)
                RailButton(
                    active = camActive,
                    onClick = { panels.toggle(PANEL_CAMERAS) },
                    appearDelay = index++ * 45L,
                ) {
                    CameraIcon(
                        color = glyphColor(camActive),
                        showBadge = nightModeSuggested,
                        flipKey = currentCamera?.id,
                    )
                }
            }
            val statsActive = panels.isOpen(PANEL_STATS)
            RailButton(
                active = statsActive,
                onClick = { panels.toggle(PANEL_STATS) },
                attention = statsAttention,
                appearDelay = index++ * 45L,
            ) {
                StatsIcon(color = glyphColor(statsActive), live = live, agitation = statsAgitation)
            }
            val thermalActive = panels.isOpen(PANEL_THERMAL)
            RailButton(
                active = thermalActive,
                onClick = { panels.toggle(PANEL_THERMAL) },
                attention = thermalAttention,
                appearDelay = index++ * 45L,
            ) {
                FlameIcon(color = glyphColor(thermalActive), flicker = flameFlicker)
            }
            if (obsConfigured) {
                val obsActive = panels.isOpen(PANEL_OBS)
                RailButton(
                    active = obsActive,
                    onClick = { panels.toggle(PANEL_OBS) },
                    attention = obsAttention,
                    appearDelay = index++ * 45L,
                ) {
                    ObsIcon(color = glyphColor(obsActive))
                }
            }
            RailButton(
                active = chatMenuOpen,
                onClick = { chatMenuOpen = !chatMenuOpen },
                appearDelay = index++ * 45L,
            ) {
                ChatIcon(color = glyphColor(chatMenuOpen))
            }
            val overlaysActive = panels.isOpen(PANEL_OVERLAYS)
            RailButton(
                active = overlaysActive,
                onClick = { panels.toggle(PANEL_OVERLAYS) },
                appearDelay = index++ * 45L,
            ) {
                OverlaysIcon(color = glyphColor(overlaysActive))
            }
            RailButton(
                active = false,
                onClick = onOpenSettings,
                enabled = phase is StreamPhase.Idle,
                appearDelay = index++ * 45L,
            ) {
                GearIcon(color = if (phase is StreamPhase.Idle) DiscordColors.textSecondary else DiscordColors.textMuted)
            }
        }

        PanelSlot(panels.isOpen(PANEL_STATS)) {
            StatsPanel(
                controller = controller,
                bitrateCap = bitrateCap,
                onClose = { panels.close(PANEL_STATS) },
            )
        }

        PanelSlot(panels.isOpen(PANEL_THERMAL)) {
            ThermalPanel(
                state = thermalState,
                brightness = brightness,
                onBrightness = { mitigations.setScreenBrightness(it) },
                onOpenCameras = { panels.open(PANEL_CAMERAS) },
                onOpenStats = { panels.open(PANEL_STATS) },
                onClose = { panels.close(PANEL_THERMAL) },
            )
        }

        PanelSlot(panels.isOpen(PANEL_CAMERAS)) {
            CameraPanel(
                cameras = cameras,
                current = currentCamera,
                onSelect = { cam ->
                    // в PiP обе камеры уже открыты: выбор — это какая из них основная, а не смена
                    // источника (пересоздавать его тут нельзя, USB в PiP не участвует)
                    if (pipWanted && cam.id != USB_CAMERA_ID) {
                        CameraControlBus.setPipMainIsBack(!cam.isFront)
                    } else {
                        controller.selectCamera(cam)
                    }
                },
                pipMainIsFront = !pipLayout.mainIsBack,
                previewEnabled = previewEnabled,
                onPreviewEnabled = { mitigations.setPreviewEnabled(it) },
                onClose = { panels.close(PANEL_CAMERAS) },
                cameraControlsAvailable = cameraControlsAvailable,
                pipSupported = pipSupported,
                pipEnabled = pipWanted,
                onPipEnabled = { CameraControlBus.setPipWanted(it) },
                stabilizationSupported = stabilizationSupported,
                stabilizationEnabled = stabilizationWanted,
                stabilizationActive = stabilizationActive,
                onStabilizationEnabled = { CameraControlBus.setStabilizationWanted(it) },
                noiseReductionSupported = noiseReductionSupported,
                noiseReductionEnabled = noiseReductionWanted,
                onNoiseReductionEnabled = { CameraControlBus.setNoiseReductionWanted(it) },
                aeAwbLocked = aeAwbLocked,
                onAeAwbLocked = { aeAwbLocked = it },
                exposureSupported = exposureSupported,
                exposureIndex = exposureIndex,
                exposureRange = exposureRange,
                exposureStepEv = exposureStepEv,
                onExposureIndexChange = { exposureIndex = it },
                llbAvailable = llbAvailable,
                llbEnabled = llbEnabled,
                onLlbEnabled = { llbEnabled = it },
                nightModeSuggested = nightModeSuggested,
            )
        }

        PanelSlot(panels.isOpen(PANEL_OVERLAYS)) {
            OverlaysPanel(onClose = { panels.close(PANEL_OVERLAYS) }) {
                StepsOverlaySection(
                    enabled = stepsOn,
                    sensorAvailable = stepsCounter.available,
                    onEnabled = { on -> settings?.let { onUpdateSettings(it.copy(stepsOverlayEnabled = on)) } },
                    // база — сырое показание датчика на момент нажатия, дальше вычитаем её
                    onReset = { settings?.let { onUpdateSettings(it.copy(stepsBaseline = rawSteps)) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        PanelSlot(panels.isOpen(PANEL_VIEWERS)) {
            ViewersPanel(
                total = twitchViewerCount ?: 0,
                names = twitchViewerNames,
                onClose = { panels.close(PANEL_VIEWERS) },
            )
        }

        PanelSlot(panels.isOpen(PANEL_OBS)) {
            val obsScenes by obsController.scenes.collectAsState()
            val obsCurrentScene by obsController.currentScene.collectAsState()
            val obsStreamStatus by obsController.streamStatus.collectAsState()
            val obsRecordStatus by obsController.recordStatus.collectAsState()
            val obsStats by obsController.stats.collectAsState()
            ObsPanel(
                phase = obsPhase,
                scenes = obsScenes,
                currentScene = obsCurrentScene,
                streamStatus = obsStreamStatus,
                recordStatus = obsRecordStatus,
                stats = obsStats,
                onSelectScene = { obsController.selectScene(it) },
                onToggleStream = { obsController.toggleStream() },
                onToggleRecord = { obsController.toggleRecord() },
                onClose = { panels.close(PANEL_OBS) },
            )
        }

        // меню чата выезжает справа (у рейла), настраивается вживую
        AnimatedVisibility(
            visible = chatMenuOpen && settings != null,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            // верх/низ как у левых панелей (safeDrawing + 16), справа отступ под рейл
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 16.dp, end = 72.dp, bottom = 16.dp),
        ) {
            settings?.let { current ->
                ChatPanel(
                    settings = current,
                    onUpdate = onUpdateSettings,
                    twitchStatus = twitchStatus,
                    twitchLoggedIn = twitchLoggedIn,
                    onTwitchLogin = onTwitchLogin,
                    onTwitchLogout = onTwitchLogout,
                    onClose = { chatMenuOpen = false },
                )
            }
        }
    }
}

private fun glyphColor(active: Boolean): Color = if (active) DiscordColors.onAccent else DiscordColors.textSecondary

/** Соотношение кадра эфира, пока настройки не загрузились. */
private const val DEFAULT_STREAM_ASPECT = 16f / 9f

/**
 * Прозрачная область поверх превью: ловит перетаскивание врезки второй камеры.
 *
 * Саму картинку врезки рисует CameraX (композиция двух камер идёт в один поток), поэтому здесь
 * только рамка-хват и жест. Координаты — доли кадра: превью вписано в соотношение эфира, так что
 * доля на экране равна доле в эфире, и врезка встаёт у зрителей ровно туда же.
 */
@Composable
private fun PipDragTarget(
    layout: PipLayout,
    onLayoutChange: (PipLayout) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f) return@BoxWithConstraints

        val density = LocalDensity.current
        val current by rememberUpdatedState(layout)
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (layout.offsetX * frameWidth).roundToInt(),
                        (layout.offsetY * frameHeight).roundToInt(),
                    )
                }
                .size(
                    width = with(density) { (layout.scale * frameWidth).toDp() },
                    height = with(density) { (layout.scale * frameHeight).toDp() },
                )
                .pointerInput(frameWidth, frameHeight) {
                    // current, а не layout: pointerInput перезапускается только по своим ключам, и
                    // захваченный layout остался бы позицией на момент начала жеста — врезка
                    // дёргалась бы обратно на каждом событии вместо накопления сдвига
                    detectDragGestures { change, drag ->
                        change.consume()
                        val now = current
                        onLayoutChange(
                            now.copy(
                                offsetX = now.offsetX + drag.x / frameWidth,
                                offsetY = now.offsetY + drag.y / frameHeight,
                            ).coerced(),
                        )
                    }
                },
            // без .border: обводку врезки рисует сам CameraX (setBorderWidthRatio/setBorderColor
            // в CompositionSettings), поэтому её видят и зрители. Свою рамку рисовать нельзя —
            // она была бы только на экране стримера и разъезжалась бы с эфиром.
        )
    }
}

/**
 * Прозрачная область поверх превью: ловит перетаскивание рамки шагомера.
 *
 * Саму рамку рисует [StepsOverlay] в кадр (её видно и в превью, потому что оверлей-эффект
 * стоит на обоих выходах CameraX), здесь только хват под палец. Размер хвата считается по высоте
 * кадра — тем же способом, что и размер рамки в эфире, иначе они разъехались бы на не-1080p.
 */
@Composable
private fun StepsDragTarget(
    position: OverlayPoint,
    onPositionChange: (OverlayPoint) -> Unit,
    onDragEnd: (OverlayPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val frameWidth = constraints.maxWidth.toFloat()
        val frameHeight = constraints.maxHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f) return@BoxWithConstraints

        val density = LocalDensity.current
        val scale = OverlayLayout.scale(frameHeight.roundToInt())
        val current by rememberUpdatedState(position)
        // хват не меньше 48dp: сама рамка ниже этого, а в неё ещё надо попасть пальцем на ходу.
        // Лишнее раздаём поровну на обе стороны, чтобы хват остался по центру рамки
        val minTouch = with(density) { 48.dp.toPx() }
        val touchWidth = (StepsBadge.WIDTH * scale).coerceAtLeast(minTouch)
        val touchHeight = (StepsBadge.HEIGHT * scale).coerceAtLeast(minTouch)
        val padX = (touchWidth - StepsBadge.WIDTH * scale) / 2f
        val padY = (touchHeight - StepsBadge.HEIGHT * scale) / 2f
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (position.x * frameWidth - padX).roundToInt(),
                        (position.y * frameHeight - padY).roundToInt(),
                    )
                }
                .size(
                    width = with(density) { touchWidth.toDp() },
                    height = with(density) { touchHeight.toDp() },
                )
                .pointerInput(frameWidth, frameHeight) {
                    // current, а не position: pointerInput перезапускается только по своим ключам,
                    // и захваченная позиция осталась бы той, что была в начале жеста
                    detectDragGestures(
                        // в настройки пишем только на отпускании: DataStore отвечает медленнее, чем
                        // идут события жеста, и сдвиг считался бы от последней записанной позиции
                        onDragEnd = { onDragEnd(current) },
                        onDragCancel = { onDragEnd(current) },
                    ) { change, drag ->
                        change.consume()
                        val now = current
                        onPositionChange(
                            StepsBadge.coerce(
                                OverlayPoint(now.x + drag.x / frameWidth, now.y + drag.y / frameHeight),
                                frameWidth,
                                frameHeight,
                            ),
                        )
                    }
                },
            // без .border: рамку рисует сам оверлей, и её видят зрители. Своя обводка была бы
            // только на экране стримера и разъезжалась бы с эфиром — та же логика, что у врезки PiP
        )
    }
}

private const val PANEL_STATS = "stats"
private const val PANEL_THERMAL = "thermal"
private const val PANEL_CAMERAS = "cameras"
private const val PANEL_OBS = "obs"
private const val PANEL_VIEWERS = "viewers"
private const val PANEL_OVERLAYS = "overlays"

@Composable
private fun StatsPanel(
    controller: StreamController,
    bitrateCap: Float?,
    onClose: () -> Unit,
) {
    StreetPanelScaffold(title = stringResource(R.string.stream_stats_title), onClose = onClose) {
        HudStats(controller)
        LinksPanel(controller)
        Spacer(Modifier.height(2.dp))
        val liveMax by controller.maxBitrateKbps.collectAsState()
        StreetSectionLabel(stringResource(R.string.stream_max_bitrate_label), info = stringResource(R.string.stream_info_max_bitrate))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            StreetChip("−", false, Modifier.weight(1f)) { controller.setMaxBitrate(liveMax - 500) }
            Text(
                text = "$liveMax kbps",
                color = DiscordColors.textSecondary,
                style = streetBody,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(2f),
            )
            StreetChip("+", false, Modifier.weight(1f)) { controller.setMaxBitrate(liveMax + 500) }
        }
        if (bitrateCap != null) {
            Text(
                text = stringResource(R.string.stream_thermal_cap_text, (liveMax * bitrateCap).roundToInt()),
                color = DiscordColors.textSecondary,
                style = streetBody,
            )
        }
        val liveLatency by controller.latencyMs.collectAsState()
        StreetSectionLabel(stringResource(R.string.stream_latency_label), info = stringResource(R.string.stream_info_latency))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            StreetChip("−", false, Modifier.weight(1f)) { controller.setLatency(liveLatency - 250) }
            Text(
                text = "$liveLatency ${stringResource(R.string.stream_unit_ms)}",
                color = DiscordColors.textSecondary,
                style = streetBody,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(2f),
            )
            StreetChip("+", false, Modifier.weight(1f)) { controller.setLatency(liveLatency + 250) }
        }
        val abrOn by controller.abrEnabled.collectAsState()
        val liveMin by controller.minBitrateKbps.collectAsState()
        StreetSectionLabel(stringResource(R.string.stream_abr_label), info = stringResource(R.string.stream_info_abr))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            StreetChip(stringResource(R.string.stream_abr_on), abrOn, Modifier.weight(1f)) { controller.setAbrEnabled(true) }
            StreetChip(stringResource(R.string.stream_abr_off), !abrOn, Modifier.weight(1f)) { controller.setAbrEnabled(false) }
        }
        if (abrOn) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                StreetChip("−", false, Modifier.weight(1f)) { controller.setMinBitrate(liveMin - 100) }
                Text(
                    text = stringResource(R.string.stream_abr_min_text, liveMin),
                    color = DiscordColors.textSecondary,
                    style = streetBody,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(2f),
                )
                StreetChip("+", false, Modifier.weight(1f)) { controller.setMinBitrate(liveMin + 100) }
            }
        }
    }
}

@Composable
private fun HudStats(controller: StreamController) {
    val stats by controller.stats.collectAsState()
    val health by controller.health.collectAsState()
    val bitrate by controller.videoBitrateKbps.collectAsState()
    // вне эфира данных нет — показываем полную раскладку с прочерками,
    // чтобы панель сразу выглядела так, какой будет в эфире
    val s = stats
    val h = health
    val msUnit = stringResource(R.string.stream_unit_ms)
    val perSecUnit = stringResource(R.string.stream_unit_per_sec)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StreetStatCard(
            label = stringResource(R.string.stream_stat_bitrate_label),
            value = s?.sendRateKbps?.toString() ?: "—",
            unit = "kbps",
            sub = if (bitrate > 0) stringResource(R.string.stream_stat_bitrate_target, bitrate) else null,
            modifier = Modifier.fillMaxWidth(),
            labelColor = healthColor(h?.rateLevel),
            info = stringResource(R.string.stream_info_bitrate),
        )
        // база сети рядом: RTT — задержка, Полоса — сколько ещё есть в запасе
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                "RTT",
                s?.rttMs?.toString() ?: "—",
                Modifier.weight(1f),
                unit = msUnit,
                labelColor = healthColor(h?.rttLevel),
                info = stringResource(R.string.stream_info_rtt),
            )
            StreetStatCard(
                stringResource(R.string.stream_stat_bandwidth_label),
                s?.bandwidthKbps?.toString() ?: "—",
                Modifier.weight(1f),
                unit = "kbps",
                labelColor = DiscordColors.textSecondary,
                info = stringResource(R.string.stream_info_bandwidth),
            )
        }
        // причина рядом со следствием: Потери → Ретр их же лечит
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                stringResource(R.string.stream_stat_loss_label),
                h?.lossPerSec?.toString() ?: "—",
                Modifier.weight(1f),
                unit = perSecUnit,
                labelColor = healthColor(h?.lossLevel),
                info = stringResource(R.string.stream_info_loss),
            )
            StreetStatCard(
                stringResource(R.string.stream_stat_retrans_label),
                h?.retransPerSec?.toString() ?: "—",
                Modifier.weight(1f),
                unit = perSecUnit,
                labelColor = healthColor(h?.retransLevel),
                info = stringResource(R.string.stream_info_retrans),
            )
        }
        // причина рядом со следствием: Буфер переполняется → идут Дропы
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetStatCard(
                stringResource(R.string.stream_stat_buffer_label),
                s?.sndBufferMs?.toString() ?: "—",
                Modifier.weight(1f),
                unit = msUnit,
                labelColor = healthColor(h?.bufLevel),
                info = stringResource(R.string.stream_info_buffer),
            )
            StreetStatCard(
                stringResource(R.string.stream_stat_drops_label),
                h?.dropPerSec?.toString() ?: "—",
                Modifier.weight(1f),
                unit = perSecUnit,
                labelColor = healthColor(h?.dropLevel),
                info = stringResource(R.string.stream_info_drop),
            )
        }
        StreetStatCard(
            label = stringResource(R.string.stream_stat_encoder_label),
            value = s?.let { formatLag(it.encoderLagMs) } ?: "—",
            modifier = Modifier.fillMaxWidth(),
            labelColor = healthColor(h?.encoderLevel),
            info = stringResource(R.string.stream_info_encoder),
        )
    }
}

@Composable
private fun LinksPanel(controller: StreamController) {
    val links by controller.links.collectAsState()
    if (links.isEmpty()) return
    val totalKbps = links.sumOf { it.sendRateKbps }.coerceAtLeast(1)
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        links.forEach { link ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    when (link.reg) {
                        RegState.ACTIVE -> DiscordColors.green
                        RegState.WAIT_REG2, RegState.WAIT_REG3 -> DiscordColors.yellow
                        RegState.NONE -> DiscordColors.textMuted
                    },
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = link.transport.label(),
                    style = streetBody,
                    color = DiscordColors.textSecondary,
                    modifier = Modifier.width(60.dp),
                )
                Text(
                    text = formatRate(link.sendRateKbps),
                    style = streetBody,
                    color = DiscordColors.textPrimary,
                    modifier = Modifier.width(72.dp),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(DiscordColors.plate),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((link.sendRateKbps.toFloat() / totalKbps).coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(DiscordColors.accent, RoundedCornerShape(2.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun Transport.label(): String = when (this) {
    Transport.WIFI -> stringResource(R.string.stream_transport_wifi)
    Transport.CELLULAR -> stringResource(R.string.stream_transport_cellular)
    Transport.ETHERNET -> stringResource(R.string.stream_transport_ethernet)
    Transport.RELAY -> stringResource(R.string.stream_transport_relay)
    Transport.UNKNOWN -> stringResource(R.string.stream_transport_unknown)
}

private fun formatRate(kbps: Int): String {
    val tenths = (kbps + 50) / 100
    return if (kbps >= 1000) "${tenths / 10}.${tenths % 10} Mbps" else "$kbps kbps"
}

private fun formatLag(ms: Int): String {
    val tenths = (ms + 50) / 100
    return if (ms >= 1000) "+${tenths / 10}.${tenths % 10}s" else "${ms}ms"
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
