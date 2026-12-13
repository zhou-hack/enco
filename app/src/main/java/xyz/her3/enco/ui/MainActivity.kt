package xyz.her3.enco.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusReminders
import xyz.her3.enco.core.agent.PhoneTaskRequest
import xyz.her3.enco.core.agent.VoiceAction
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.campus.CampusReminder
import xyz.her3.enco.device.a11y.AccessibilityDevice
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.a11y.ScreenshotAccessibilityRecovery
import xyz.her3.enco.device.demo.DemoRecordService
import xyz.her3.enco.device.demo.DemoRecorder
import xyz.her3.enco.device.demo.DemoRecordingState
import xyz.her3.enco.device.demo.DemoReviewOutcome
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.service.INSTALLED_APP_PERMISSION
import xyz.her3.enco.device.service.PhoneTaskService
import xyz.her3.enco.device.service.needsInstalledAppPermission
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.shizuku.ShizukuStatus
import xyz.her3.enco.device.stage.PhoneControlRouter
import xyz.her3.enco.device.stage.PhoneControlSettings
import xyz.her3.enco.device.stage.PrivilegedTransport
import xyz.her3.enco.device.stage.WirelessAdbConnection
import xyz.her3.enco.device.stage.WirelessDebuggingSetup
import xyz.her3.enco.relay.RelayFile
import xyz.her3.enco.ui.campus.CampusBoardScreen
import xyz.her3.enco.ui.campus.CampusBoardViewModel
import xyz.her3.enco.ui.campus.CampusCardDetailScreen
import xyz.her3.enco.ui.campus.CampusEditPreview
import xyz.her3.enco.ui.campus.CampusQueryDialog
import xyz.her3.enco.ui.campus.ClassroomMapScreen
import xyz.her3.enco.ui.campus.CourseScheduleScreen
import xyz.her3.enco.ui.campus.CourseScheduleViewModel
import xyz.her3.enco.ui.campus.classroomCode
import xyz.her3.enco.ui.campus.classroomKey
import xyz.her3.enco.ui.chat.ChatScreen
import xyz.her3.enco.ui.chat.ChatViewModel
import xyz.her3.enco.ui.confirm.PhoneTaskLaunchHelpDialog
import xyz.her3.enco.ui.confirm.PhoneTaskPermissionDialog
import xyz.her3.enco.ui.demo.DemoPickScreen
import xyz.her3.enco.ui.demo.DemoReviewScreen
import xyz.her3.enco.ui.relay.RelayScreen
import xyz.her3.enco.ui.relay.RelayViewModel
import xyz.her3.enco.ui.screen.ScreenControlService
import xyz.her3.enco.ui.settings.model.ModelSettingsScreen
import xyz.her3.enco.ui.settings.model.TranscriptionSettingsScreen
import xyz.her3.enco.ui.settings.model.TranscriptionSettingsViewModel
import xyz.her3.enco.ui.theme.EncoTheme
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var overlayAllowed by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private var exactRemindersAllowed by mutableStateOf(false)
    private var permissionsGranting by mutableStateOf(false)
    private var activityResumed by mutableStateOf(false)
    private var openedResult by mutableStateOf<String?>(null)
    private var openedScreenshot by mutableStateOf(false)
    private var openedReminder by mutableStateOf<ReminderTarget?>(null)
    private val chat by viewModels<ChatViewModel>()
    private val relay by viewModels<RelayViewModel>()
    private val campus by viewModels<CampusBoardViewModel>()
    private val scheduleEditor by viewModels<CourseScheduleViewModel>()
    private val mappedClassrooms by lazy {
        assets.open("classroom-rooms.txt").bufferedReader().useLines { lines ->
            lines
                .filter(String::isNotBlank)
                .groupingBy(::classroomKey)
                .eachCount()
                .filterValues { it == 1 }
                .keys
        }
    }
    private val transcription by viewModels<TranscriptionSettingsViewModel>()
    private val voiceInput by viewModels<VoiceInputViewModel>()
    private val phoneControlSettings by lazy { PhoneControlSettings(this) }
    private val phoneControlRouter by lazy { PhoneControlRouter(this) }
    private var legacyPhoneControl by mutableStateOf(false)
    private var privilegedTransport by mutableStateOf(PrivilegedTransport.AUTO)
    private var recoverAccessibility by mutableStateOf(false)
    private var redactBeforeSend by mutableStateOf(true)

    /** 待打开的示教确认页及其结果，null 表示没有待处理。 */
    private var pendingDemoReview by mutableStateOf<DemoReviewOutcome?>(null)
    private var accessibilityRecoveryGranted by mutableStateOf(false)
    private var screenPreview by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readLaunchIntent(intent, handleReminder = savedInstanceState == null)
        legacyPhoneControl = phoneControlSettings.legacyMode
        privilegedTransport = phoneControlSettings.privilegedTransport
        recoverAccessibility = phoneControlSettings.recoverAccessibility
        redactBeforeSend = phoneControlSettings.redactBeforeSend
        ScreenshotAccessibilityRecovery.start(this)
        enableEdgeToEdge()
        val systemBars = WindowCompat.getInsetsController(window, window.decorView)
        setContent {
            EncoTheme {
                var page by rememberSaveable { mutableStateOf(Page.CAMPUS) }
                var computerExecution by rememberSaveable { mutableStateOf(false) }
                var pairingFromChat by rememberSaveable { mutableStateOf(false) }
                // 从设置页进来重新连接电脑：直接打开扫码界面
                var relayPairingMode by rememberSaveable { mutableStateOf(false) }
                var settingsBack by rememberSaveable { mutableStateOf(Page.SETTINGS) }
                var phoneBack by rememberSaveable { mutableStateOf(Page.CHAT) }
                var detailBack by rememberSaveable { mutableStateOf(Page.CAMPUS) }
                var detailId by rememberSaveable { mutableStateOf<String?>(null) }
                var classroomId by rememberSaveable { mutableStateOf<String?>(null) }
                var demoOutcome by remember { mutableStateOf(DemoReviewOutcome.REVIEW) }
                var commandOpen by rememberSaveable { mutableStateOf(false) }
                var campusDraft by rememberSaveable { mutableStateOf("") }
                var courseDraft by rememberSaveable { mutableStateOf("") }
                var boardSection by remember { mutableStateOf<CampusCardScope?>(null) }
                val pageStates = rememberSaveableStateHolder()
                var waitingForShizuku by rememberSaveable { mutableStateOf<ApprovedTask?>(null) }
                var waitingForAppListPermission by rememberSaveable { mutableStateOf<ApprovedTask?>(null) }
                val state by chat.state.collectAsState()
                val relayState by relay.state.collectAsState()
                // 电脑交付的文件：选好保存位置后下载到这里
                var pendingRelayFile by remember { mutableStateOf<RelayFile?>(null) }
                val relaySave =
                    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                        val file = pendingRelayFile
                        pendingRelayFile = null
                        if (file != null && uri != null) relay.download(file, uri)
                    }
                LaunchedEffect(page, pairingFromChat, relayState.device) {
                    if (page == Page.RELAY && pairingFromChat && relayState.device != null) {
                        pairingFromChat = false
                        page = Page.CHAT
                    }
                }
                // 同步电脑上的对话：应用在前台时进行，退到后台自动停止。
                // 没有打开电脑对话时拉会话列表，打开了就拉这条对话的消息。
                LaunchedEffect(activityResumed, relayState.device, relayState.session?.id) {
                    if (!activityResumed || relayState.device == null) return@LaunchedEffect
                    relay.watch(relayState.session?.id)
                }
                val board by campus.state.collectAsState()
                val detail by campus.detail.collectAsState()
                val task by PhoneTaskService.status.collectAsState()
                val pickCampusPhoto =
                    rememberComposerPhotoPicker(if (page == Page.CAMPUS) 0 else -1) { photo ->
                        campus.attachPhoto(photo)
                    }
                val pickChatPhoto =
                    rememberComposerPhotoPicker(if (page == Page.CHAT) state.chatId else -1) { photo ->
                        if (!chat.attachScreenshot(photo)) showVoiceNotice(R.string.chat_screenshot_busy)
                    }
                var dismissedLaunchHelp by rememberSaveable { mutableStateOf<String?>(null) }
                val voicePhase by voiceInput.phase.collectAsState()
                DisposableEffect(page, state.chatId) {
                    onDispose { voiceInput.cancel() }
                }
                val requestMicrophone =
                    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                        showVoiceNotice(if (granted) R.string.voice_permission_ready else R.string.voice_permission_denied)
                    }
                LaunchedEffect(openedReminder) {
                    openedReminder?.let {
                        classroomId = it.courseId
                        page = it.page
                        commandOpen = false
                        openedReminder = null
                    }
                }
                LaunchedEffect(openedScreenshot) {
                    if (openedScreenshot) {
                        page = Page.CHAT
                        commandOpen = false
                        openedScreenshot = false
                    }
                }
                LaunchedEffect(pendingDemoReview) {
                    pendingDemoReview?.let { outcome ->
                        demoOutcome = outcome
                        page = Page.DEMO_REVIEW
                        pendingDemoReview = null
                    }
                }
                LaunchedEffect(openedResult) {
                    openedResult?.let { taskId ->
                        page = Page.CHAT
                        commandOpen = false
                        chat.openTaskResult(taskId)
                        PhoneTaskOverlayService.dismissResult(taskId)
                        openedResult = null
                    }
                }
                val runTask: (ApprovedTask) -> Unit = { approved ->
                    chat.approvePhoneRequest(approved.request) { taskId -> startPhoneTask(approved, taskId) }
                }
                val continueTask: (ApprovedTask) -> Unit = { approved ->
                    if (phoneControlRouter.ready(approved.stage)) {
                        runTask(approved)
                    } else {
                        waitingForShizuku = approved
                        phoneBack = Page.CHAT
                        page = Page.PHONE
                        if (phoneControlRouter.allowsShizuku(approved.stage)) ShizukuConnection.refresh(requestPermission = true)
                        Toast.makeText(this, R.string.phone_task_setup, Toast.LENGTH_LONG).show()
                    }
                }
                val requestAppListPermission =
                    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                        val approved = waitingForAppListPermission
                        waitingForAppListPermission = null
                        if (approved != null && chat.state.value.phoneRequest == approved.request) {
                            if (granted) continueTask(approved) else chat.declinePhoneRequest(R.string.phone_task_app_list_denied)
                        }
                    }
                val back = {
                    if (page == Page.MODELS) chat.cancelSettingsAction()
                    if (page == Page.RELAY && pairingFromChat) {
                        pairingFromChat = false
                        if (relayState.device == null) computerExecution = false
                    }
                    if (waitingForShizuku != null) chat.declinePhoneRequest()
                    waitingForShizuku = null
                    page =
                        when (page) {
                            Page.RELAY -> Page.CHAT
                            Page.MODELS -> settingsBack
                            Page.TRANSCRIPTION -> Page.SETTINGS
                            Page.PHONE -> phoneBack
                            Page.DEMO_REVIEW -> Page.SETTINGS
                            Page.DEMO_PICK -> Page.SETTINGS
                            Page.DETAIL -> detailBack
                            Page.CLASSROOM -> Page.COURSE
                            else -> Page.CAMPUS
                        }
                }
                BackHandler(enabled = page != Page.CAMPUS, onBack = back)
                val openDetail: (CampusCard) -> Unit = { card ->
                    commandOpen = false
                    detailId = card.id
                    detailBack = page
                    page = Page.DETAIL
                }
                val openTab: (EncoTab) -> Unit = { tab ->
                    if (waitingForShizuku != null) chat.declinePhoneRequest()
                    waitingForShizuku = null
                    commandOpen = false
                    page = Page.entries.first { it.tab == tab }
                }
                val voiceButton: @Composable (Boolean) -> Unit = { enabled ->
                    EncoVoiceButton(
                        enabled = enabled,
                        phase = voicePhase,
                        onStart = start@{
                            if (!activityResumed) return@start false
                            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                                return@start false
                            }
                            val source = page
                            val chatId = chat.state.value.chatId
                            voiceInput.start(
                                routeHome = source == Page.CAMPUS && campus.state.value.photo == null,
                                hasCampusQuestion = source == Page.CAMPUS && campus.state.value.question != null,
                                onTranscript = transcript@{ text, ready, route ->
                                    if (page != source || chat.state.value.chatId != chatId) return@transcript
                                    if (source == Page.CAMPUS && campus.state.value.photo != null) {
                                        campusDraft = campusDraft.appendTranscript(text)
                                        showVoiceNotice(R.string.composer_photo_voice_ready)
                                        return@transcript
                                    }
                                    if (source == Page.CHAT && computerExecution) {
                                        chat.editDraft(
                                            chat.state.value.draft
                                                .appendTranscript(text),
                                        )
                                        showVoiceNotice(R.string.voice_send_deferred)
                                        return@transcript
                                    }
                                    if (source == Page.CHAT && chat.state.value.screenshot != null) {
                                        chat.editDraft(
                                            chat.state.value.draft
                                                .appendTranscript(text),
                                        )
                                        showVoiceNotice(R.string.composer_photo_voice_ready)
                                        return@transcript
                                    }
                                    if (route != null) {
                                        when (val scope = route.scope) {
                                            null -> {
                                                openTab(EncoTab.CHAT)
                                                if (route.action == VoiceAction.OPEN ||
                                                    (!computerExecution && chat.sendVoice(text, campus::processChatEdit))
                                                ) {
                                                    return@transcript
                                                }
                                                chat.editDraft(
                                                    chat.state.value.draft
                                                        .appendTranscript(text),
                                                )
                                            }

                                            else -> {
                                                val course = scope == CampusCardScope.COURSE
                                                openTab(if (course) EncoTab.COURSE else EncoTab.HOME)
                                                boardSection =
                                                    scope.takeIf {
                                                        it == CampusCardScope.SCHEDULE || it == CampusCardScope.PARCEL ||
                                                            it == CampusCardScope.TASK
                                                    }
                                                val draft = if (course) courseDraft else campusDraft
                                                if (route.action == VoiceAction.OPEN ||
                                                    (draft.isBlank() && campus.submitVoice(text, scope, route.action))
                                                ) {
                                                    return@transcript
                                                }
                                                if (course) {
                                                    courseDraft = draft.appendTranscript(text)
                                                } else {
                                                    campusDraft = draft.appendTranscript(text)
                                                }
                                            }
                                        }
                                        showVoiceNotice(R.string.voice_send_deferred)
                                        return@transcript
                                    }
                                    when (source) {
                                        Page.CHAT -> {
                                            if (ready && chat.sendVoice(text, campus::processChatEdit)) return@transcript
                                            chat.editDraft(
                                                chat.state.value.draft
                                                    .appendTranscript(text),
                                            )
                                        }

                                        Page.COURSE -> {
                                            if (ready && courseDraft.isBlank() && campus.state.value.canWrite) {
                                                campus.submitCourse(text)
                                                return@transcript
                                            }
                                            courseDraft = courseDraft.appendTranscript(text)
                                        }

                                        else -> {
                                            page = Page.CAMPUS
                                            if (ready && campusDraft.isBlank() && campus.state.value.canWrite) {
                                                campus.submit(text)
                                                return@transcript
                                            }
                                            campusDraft = campusDraft.appendTranscript(text)
                                        }
                                    }
                                    showVoiceNotice(if (ready) R.string.voice_send_deferred else R.string.voice_needs_review)
                                },
                                onNotice = ::showVoiceNotice,
                            )
                        },
                        onEnd = { released ->
                            if (released) voiceInput.release() else voiceInput.cancel()
                        },
                    )
                }
                EncoShell(
                    active = (if (page == Page.DETAIL) detailBack else page).tab,
                    pageHandlesIme = page == Page.CAMPUS || page == Page.COURSE,
                    voicePhase = voicePhase,
                    onTab = openTab,
                    voiceButton = voiceButton,
                    onSystemNavigationAppearance = { dark, coveredByApp ->
                        systemBars.isAppearanceLightNavigationBars = !dark
                        window.isNavigationBarContrastEnforced = !coveredByApp
                    },
                ) {
                    RetainedPages(page, pageStates) { screen, visible ->
                        when (screen) {
                            Page.CAMPUS -> {
                                CampusBoardScreen(
                                    state = board,
                                    task = task,
                                    requestedSection = boardSection.takeIf { visible },
                                    onSectionShown = { boardSection = null },
                                    onOpenChat = { page = Page.CHAT },
                                    onOpenSchedule = { openTab(EncoTab.COURSE) },
                                    editing = visible && commandOpen,
                                    draft = campusDraft,
                                    onEditDraft = { campusDraft = it },
                                    onOpenInput = { commandOpen = true },
                                    onCloseInput = { commandOpen = false },
                                    onText = { text ->
                                        if (campus.state.value.photo == null) {
                                            campus.submit(text)
                                        } else {
                                            campus.submitPhoto(text) { if (campusDraft == text) campusDraft = "" }
                                        }
                                    },
                                    onChoosePhoto = pickCampusPhoto,
                                    onRemovePhoto = { campus.attachPhoto(null) },
                                    onUndo = campus::undo,
                                    onRetry = campus::retryLoad,
                                    onToggleItem = { card, index -> campus.toggleItem(card, index) },
                                    onToggleTask = campus::toggleTask,
                                    onOpenCard = openDetail,
                                )
                            }

                            Page.COURSE -> {
                                val schedule by scheduleEditor.state.collectAsState()
                                CourseScheduleScreen(
                                    state = board,
                                    schedule = schedule,
                                    editor = scheduleEditor,
                                    editing = visible && commandOpen,
                                    draft = courseDraft,
                                    onEditDraft = { courseDraft = it },
                                    showDialogs = visible,
                                    onOpenInput = { commandOpen = true },
                                    onCloseInput = { commandOpen = false },
                                    onText = campus::submitCourse,
                                    onUndo = campus::undo,
                                    onRetry = campus::retryLoad,
                                    onOpenCard = openDetail,
                                    onOpenLocation = {
                                        commandOpen = false
                                        classroomId = it.id
                                        page = Page.CLASSROOM
                                    },
                                    onMoveCourse = campus::moveCourse,
                                    onDeleteCourse = campus::deleteCourse,
                                )
                            }

                            Page.SETTINGS -> {
                                EncoSettingsPage(
                                    model = state.model,
                                    notificationsAllowed = notificationsAllowed,
                                    exactRemindersAllowed = exactRemindersAllowed,
                                    onReminderNotifications = ::openNotificationSettings,
                                    onExactReminders = ::openExactReminderSettings,
                                    onModels = {
                                        chat.clearSettingsNotice()
                                        settingsBack = Page.SETTINGS
                                        page = Page.MODELS
                                    },
                                    onTranscription = { page = Page.TRANSCRIPTION },
                                    onPhone = {
                                        phoneBack = Page.SETTINGS
                                        page = Page.PHONE
                                    },
                                    computer = relayState.device,
                                    redactBeforeSend = redactBeforeSend,
                                    onToggleRedaction = { enabled ->
                                        redactBeforeSend = enabled
                                        phoneControlSettings.redactBeforeSend = enabled
                                    },
                                    onDemo = { page = Page.DEMO_PICK },
                                    onUnbindComputer = { relay.unlink(wholeDevice = false) },
                                    onReconnectComputer = {
                                        relayPairingMode = true
                                        page = Page.RELAY
                                    },
                                )
                            }

                            Page.CLASSROOM -> {
                                val card = board.cards.firstOrNull { it.id == classroomId }
                                val course = card?.content as? CampusCardContent.Course
                                var located by remember(classroomId, course?.room) { mutableStateOf(false) }
                                LaunchedEffect(classroomId, course?.room, board.loading, board.loadFailed) {
                                    if (board.loading) return@LaunchedEffect
                                    val error =
                                        when {
                                            board.loadFailed -> R.string.campus_load_failed
                                            course == null -> R.string.campus_detail_missing
                                            !canLocateRoom(course.room) -> R.string.schedule_location_not_found
                                            else -> null
                                        }
                                    if (error == null) {
                                        located = true
                                    } else {
                                        Toast.makeText(this@MainActivity, error, Toast.LENGTH_SHORT).show()
                                        page = Page.COURSE
                                    }
                                }
                                if (located && card != null && course != null) {
                                    ClassroomMapScreen(
                                        title = card.title,
                                        course = course,
                                        onBack = back,
                                        onDetails = { openDetail(card) },
                                    )
                                }
                            }

                            Page.DETAIL -> {
                                val saved = board.cards.firstOrNull { it.id == detailId }
                                val preview = state.cardPreviews.entries.firstOrNull { it.value.id == detailId }
                                val card = saved ?: preview?.value
                                DisposableEffect(detailId) {
                                    onDispose { campus.closeDetail() }
                                }
                                CampusCardDetailScreen(
                                    card = card,
                                    state = detail,
                                    boardLoading = board.loading,
                                    onBack = back,
                                    onGenerate = {
                                        if (card != null) campus.generateDetail(card, saved != null, chat::updateCardPreviewDocument)
                                    },
                                    onToggleItem =
                                        when {
                                            saved != null && board.canWrite -> { index -> campus.toggleItem(saved, index) }
                                            saved == null && preview != null -> { index -> chat.toggleCardPreview(preview.key, index) }
                                            else -> null
                                        },
                                    onSave =
                                        if (saved == null && card != null && board.canWrite) {
                                            {
                                                campus.saveChatCard(card) {
                                                    Toast.makeText(this, R.string.campus_card_write_failed, Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        } else {
                                            null
                                        },
                                )
                            }

                            Page.CHAT -> {
                                fun openRelay(forPairing: Boolean) {
                                    // 发送成功后清空输入框，无论是新建对话还是在已有对话里续聊
                                    val submitted = {
                                        chat.clearTransferredDraft(state.chatId, state.draft, state.screenshot)
                                    }
                                    relay.prepareTransfer(state.chatId, state.draft, state.screenshot, chat.relayContext(), submitted)
                                    // 只有还没绑定电脑时才需要去扫码；已绑定时留在聊天页，由电脑直接处理。
                                    if (forPairing) {
                                        pairingFromChat = true
                                        page = Page.RELAY
                                    }
                                }
                                ChatScreen(
                                    state = state,
                                    computerExecution = computerExecution,
                                    executionAvailable = !relayState.loading && !relayState.busy,
                                    onEditDraft = chat::editDraft,
                                    onSend = {
                                        if (!computerExecution) {
                                            chat.send(campus::processPhoto, campus::processChatEdit)
                                        } else {
                                            val needsPairing = relayState.device == null
                                            openRelay(needsPairing)
                                            if (!needsPairing) {
                                                // 输入框里的文字写在聊天页的草稿里，交给电脑对话后再发送
                                                relay.editPrompt(state.draft)
                                                relay.submit(retry = false)
                                            }
                                        }
                                    },
                                    onChoosePhoto = pickChatPhoto,
                                    onChangeExecution = {
                                        computerExecution = !computerExecution
                                        if (computerExecution && relayState.device == null) openRelay(forPairing = true)
                                    },
                                    computerSessions = relayState.sessions,
                                    openComputerSession = relayState.session?.id,
                                    onOpenComputerSession = { id ->
                                        // 刚发出第一条消息的会话还没出现在列表里，这时点它不做任何操作
                                        relay.open(id?.let { target -> relayState.sessions.firstOrNull { s -> s.id == target } })
                                        // 打开电脑对话就交给电脑处理；回到手机对话或新对话时切回手机
                                        computerExecution = id != null
                                    },
                                    relayState = relayState,
                                    onRelayRespond = relay::respond,
                                    onRelayOlder = relay::older,
                                    onRelaySave = { file ->
                                        pendingRelayFile = file
                                        relaySave.launch(file.name)
                                    },
                                    onRemoveScreenshot = chat::removeScreenshot,
                                    onNewChat = {
                                        // 回到新对话：不再停在电脑对话上，由手机处理
                                        relay.open(null)
                                        computerExecution = false
                                        chat.newChat()
                                    },
                                    onOpenChat = { id ->
                                        relay.open(null)
                                        computerExecution = false
                                        chat.openChat(id)
                                    },
                                    onOpenCampus = { page = Page.CAMPUS },
                                    board = board,
                                    onOpenCard = openDetail,
                                    onSaveCard = { card -> campus.saveChatCard(card, chat::showCardWriteError) },
                                    onToggleSavedItem = { card, index -> campus.toggleItem(card, index, chat::showCardWriteError) },
                                    onToggleSavedTask = { card -> campus.toggleTask(card, chat::showCardWriteError) },
                                    onTogglePreviewItem = chat::toggleCardPreview,
                                    onUndoEditPreview = { message -> chat.undoEditPreview(message, campus::undoSavedEdit) },
                                    onStop = chat::stop,
                                    onModelSettings = {
                                        chat.clearSettingsNotice()
                                        settingsBack = Page.CHAT
                                        page = Page.MODELS
                                    },
                                    onPhoneControl = {
                                        phoneBack = Page.CHAT
                                        page = Page.PHONE
                                    },
                                    task = task,
                                    onStopPhoneTask = ::stopPhoneTask,
                                )
                            }

                            Page.RELAY -> {
                                RelayScreen(
                                    relay,
                                    active = activityResumed && visible,
                                    onPhoneExecution = {
                                        computerExecution = false
                                        back()
                                    },
                                    onBack = back,
                                    pairingMode = relayPairingMode,
                                )
                            }

                            Page.MODELS -> {
                                ModelSettingsScreen(
                                    state = state,
                                    onBack = back,
                                    onSubmit = { endpoint, model, key, testOnly ->
                                        chat.submitSettings(endpoint, model, key, testOnly) { page = settingsBack }
                                    },
                                )
                            }

                            Page.TRANSCRIPTION -> {
                                val voiceState by transcription.state.collectAsState()
                                TranscriptionSettingsScreen(
                                    state = voiceState,
                                    onBack = back,
                                    onUseLocal = transcription::useLocal,
                                    onCancelDownload = transcription::cancelDownload,
                                    onSetCalibration = transcription::setCalibration,
                                    onSave = { endpoint, model, key ->
                                        transcription.save(endpoint, model, key) {
                                            if (page == Page.TRANSCRIPTION) page = Page.SETTINGS
                                        }
                                    },
                                )
                            }

                            Page.DEMO_REVIEW -> {
                                DemoReviewScreen(
                                    outcome = demoOutcome,
                                    onDone = { page = Page.SETTINGS },
                                )
                            }

                            Page.DEMO_PICK -> {
                                val accessibility by ScreenCaptureAccessibilityService.service.collectAsState()
                                DemoPickScreen(
                                    canRecord = accessibility?.controlAvailable() == true && DemoRecordService.canStart(),
                                    canListApps = !needsInstalledAppPermission(),
                                )
                            }

                            Page.PHONE -> {
                                DisposableEffect(Unit) {
                                    val observer =
                                        LifecycleEventObserver { _, event ->
                                            if (event == Lifecycle.Event.ON_RESUME) ShizukuConnection.refresh()
                                        }
                                    lifecycle.addObserver(observer)
                                    onDispose { lifecycle.removeObserver(observer) }
                                }
                                val status by ShizukuConnection.status.collectAsState()
                                val accessibility by ScreenCaptureAccessibilityService.service.collectAsState()
                                val wirelessResult by WirelessDebuggingSetup.result.collectAsState()
                                val wirelessConnections by WirelessAdbConnection.connections.collectAsState()
                                LaunchedEffect(
                                    status,
                                    accessibility,
                                    legacyPhoneControl,
                                    privilegedTransport,
                                    waitingForShizuku,
                                    activityResumed,
                                ) {
                                    if (activityResumed) {
                                        waitingForShizuku?.takeIf { phoneControlRouter.ready(it.stage) }?.let { approved ->
                                            waitingForShizuku = null
                                            page = Page.CHAT
                                            runTask(approved)
                                        }
                                    }
                                }
                                EncoHome(
                                    status = status,
                                    overlayAllowed = overlayAllowed,
                                    notificationsAllowed = notificationsAllowed,
                                    accessibilityReady = accessibility != null,
                                    taskReady = phoneControlRouter.ready(StageKind.MAIN),
                                    legacyPhoneControl = legacyPhoneControl,
                                    privilegedTransport = privilegedTransport,
                                    wirelessPaired = WirelessAdbConnection.isPaired(this),
                                    wirelessConnected = wirelessConnections > 0,
                                    wirelessResult = wirelessResult,
                                    onOpenWirelessSettings = ::openWirelessPairing,
                                    onPairWireless = { code, port -> WirelessDebuggingSetup.pair(applicationContext, code, port) },
                                    onSetWirelessPort = { WirelessAdbConnection.setPort(this, it) },
                                    autoEnableWireless = WirelessAdbConnection.autoEnable(this),
                                    onToggleAutoEnableWireless = { WirelessAdbConnection.setAutoEnable(this, it) },
                                    recoverAccessibility = recoverAccessibility,
                                    accessibilityRecoveryGranted = accessibilityRecoveryGranted,
                                    onToggleAccessibilityRecovery = ::toggleAccessibilityRecovery,
                                    screenPreview = screenPreview,
                                    onReadScreen = ::readScreenLocally,
                                    onDismissScreenPreview = { screenPreview = null },
                                    onChangeControlMode = {
                                        legacyPhoneControl = !legacyPhoneControl
                                        phoneControlSettings.legacyMode = legacyPhoneControl
                                    },
                                    onChangeTransport = {
                                        val transports = PrivilegedTransport.entries
                                        privilegedTransport = transports[(privilegedTransport.ordinal + 1) % transports.size]
                                        phoneControlSettings.privilegedTransport = privilegedTransport
                                    },
                                    permissionsGranting = permissionsGranting,
                                    onOpenChat = back,
                                    onGrantPermissions = ::grantPermissions,
                                    onOverlaySettings = ::openOverlaySettings,
                                    onNotificationSettings = ::openNotificationSettings,
                                    onAccessibilitySettings = ::openAccessibilitySettings,
                                    onOpenShizuku = ::openShizuku,
                                    onRetry = { ShizukuConnection.refresh(requestPermission = true) },
                                    onOpenScreenControl = ::openScreenControl,
                                    task = task,
                                    modelReady = state.model.isNotBlank() && !state.generating && !state.phoneTurn,
                                    onStartTask = {
                                        page = Page.CHAT
                                        chat.editDraft(it)
                                        chat.send(campus::processPhoto, campus::processChatEdit)
                                    },
                                    onStopTask = ::stopPhoneTask,
                                )
                            }
                        }
                    }
                }
                board.editPreview?.let {
                    CampusEditPreview(
                        it,
                        campus::dismissEditPreview,
                        campus::undoEditPreview,
                    )
                }
                if (page == Page.CAMPUS || page == Page.COURSE) {
                    board.answer?.let { CampusQueryDialog(it, campus::dismissAnswer) }
                }
                val request = state.phoneRequest
                if (request != null && board.editPreview == null &&
                    waitingForShizuku == null && waitingForAppListPermission == null && !state.generating
                ) {
                    if (task.running) {
                        LaunchedEffect(request) {
                            chat.declinePhoneRequest(R.string.phone_task_busy)
                        }
                    } else {
                        val automaticGoal = state.automaticPhoneGoal
                        val allow: (StageKind) -> Unit = allow@{ stage ->
                            if (!activityResumed || chat.state.value.phoneRequest != request) return@allow
                            val approved = ApprovedTask(request, stage, automaticGoal)
                            if (needsInstalledAppPermission()) {
                                waitingForAppListPermission = approved
                                requestAppListPermission.launch(INSTALLED_APP_PERMISSION)
                            } else {
                                continueTask(approved)
                            }
                        }
                        PhoneTaskPermissionDialog(
                            body =
                                stringResource(
                                    R.string.phone_task_allow_app,
                                    automaticGoal ?: request.goal,
                                    request.apps.joinToString("、"),
                                ),
                            canSelectVirtual = Build.VERSION.SDK_INT >= 34,
                            autoStart =
                                automaticGoal != null && activityResumed && page == Page.CHAT &&
                                    !needsInstalledAppPermission() && phoneControlRouter.ready(StageKind.MAIN),
                            onCancel = { chat.declinePhoneRequest() },
                            onAllow = allow,
                            onAutoStart = {
                                if (activityResumed && page == Page.CHAT && !needsInstalledAppPermission() &&
                                    phoneControlRouter.ready(StageKind.MAIN)
                                ) {
                                    allow(StageKind.MAIN)
                                }
                            },
                        )
                    }
                }
                val failedLaunch = task.taskId
                if (activityResumed && request == null && board.editPreview == null &&
                    task.message == R.string.phone_task_app_launch_failed && failedLaunch != null && failedLaunch != dismissedLaunchHelp
                ) {
                    PhoneTaskLaunchHelpDialog { dismissedLaunchHelp = failedLaunch }
                }
            }
        }
    }

    @Composable
    private fun RetainedPages(
        page: Page,
        pageStates: SaveableStateHolder,
        content: @Composable (screen: Page, visible: Boolean) -> Unit,
    ) {
        val visited = remember { mutableStateListOf<Page>() }
        if (page.tab != null && page != Page.CHAT && page !in visited) {
            SideEffect { if (page !in visited) visited.add(page) }
        }
        val pages = visited.toList().let { if (page in it) it else it + page }
        val activeIndex = pages.indexOf(page)
        Layout(
            content = {
                for (screen in pages) {
                    key(screen) {
                        Box(Modifier.fillMaxSize()) {
                            pageStates.SaveableStateProvider(screen.name) { content(screen, screen == page) }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { children, constraints ->
            // 保留已访问标签的布局节点，只有当前页参与测量、放置和绘制。
            val active = children[activeIndex].measure(constraints)
            layout(active.width, active.height) { active.placeRelative(0, 0) }
        }
    }

    private fun startPhoneTask(
        approved: ApprovedTask,
        taskId: String,
    ): Boolean {
        // 示教录制和手机任务都要占用无障碍服务，不能同时进行。
        if (DemoRecorder.state.value is DemoRecordingState.Recording ||
            DemoRecorder.state.value is DemoRecordingState.Paused
        ) {
            Toast.makeText(this, R.string.demo_block_phone_task, Toast.LENGTH_LONG).show()
            return false
        }
        val goal = approved.automaticGoal ?: approved.request.goal
        try {
            stopService(Intent(this, ScreenControlService::class.java))
            if (approved.stage == StageKind.MAIN) PhoneTaskOverlayService.startIfAllowed(this)
            startForegroundService(
                Intent(this, PhoneTaskService::class.java)
                    .putExtra(PhoneTaskService.TASK_ID, taskId)
                    .putExtra(PhoneTaskService.GOAL, goal)
                    .putStringArrayListExtra(PhoneTaskService.APPS, ArrayList(approved.request.apps))
                    .putExtra(PhoneTaskService.STAGE, approved.stage.name)
                    .putExtra(PhoneTaskService.STRICT_EXTERNAL_ACTIONS, approved.automaticGoal != null),
            )
            return true
        } catch (_: RuntimeException) {
            stopService(Intent(this, PhoneTaskService::class.java))
            Toast.makeText(this, R.string.phone_task_error, Toast.LENGTH_LONG).show()
            return false
        }
    }

    private fun stopPhoneTask() {
        stopService(Intent(this, PhoneTaskService::class.java))
    }

    private fun openScreenControl() {
        if (PhoneTaskService.status.value.let { it.inChat && it.running }) return
        try {
            if (Settings.canDrawOverlays(this)) {
                startForegroundService(Intent(this, ScreenControlService::class.java))
                moveTaskToBack(true)
            } else {
                openOverlaySettings()
            }
        } catch (error: RuntimeException) {
            Log.w("enco.device", "无法打开主屏操控", error)
            Toast.makeText(this, R.string.screen_control_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onStart() {
        super.onStart()
        visibleActivityCount++
        windowVisits++
    }

    override fun onStop() {
        visibleActivityCount--
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        preferHighRefreshRate()
        activityResumed = true
        // 用户在示教录制途中回到 enco：录制结束，进入步骤确认页。
        if (DemoRecorder.state.value is DemoRecordingState.Recording ||
            DemoRecorder.state.value is DemoRecordingState.Paused
        ) {
            DemoRecordService.finish(this)
        }
        acceptScreenshot()
        refreshPermissionState()
        PhoneTaskOverlayService.startIfAllowed(this)
    }

    private fun preferHighRefreshRate() {
        val screen = display ?: return
        val current = screen.mode
        val refreshRate =
            screen.supportedModes
                .firstOrNull {
                    it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight &&
                        it.refreshRate in 119f..121f
                }?.refreshRate ?: 0f
        val attributes = window.attributes
        if (attributes.preferredRefreshRate != refreshRate) {
            // 只投票给同分辨率的高刷模式，由系统结合显示策略决定实际刷新率。
            attributes.preferredRefreshRate = refreshRate
            window.attributes = attributes
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readLaunchIntent(intent)
    }

    private suspend fun canLocateRoom(room: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                classroomKey(classroomCode(room) ?: room) in mappedClassrooms
            } catch (error: java.io.IOException) {
                Log.w("enco.campus", "读取教室索引失败", error)
                false
            }
        }

    private data class ReminderTarget(
        val page: Page,
        val courseId: String? = null,
    )

    private fun readLaunchIntent(
        intent: Intent,
        handleReminder: Boolean = true,
    ) {
        if (handleReminder) {
            when (intent.action) {
                CampusReminders.ACTION_OPEN_EVENT -> {
                    openedReminder = ReminderTarget(Page.CAMPUS)
                }

                CampusReminders.ACTION_OPEN_COURSE -> {
                    // 通知 URI 的最后一段是已经解码的提醒键，按 ID 回查最新教室。
                    val id = intent.data?.lastPathSegment?.let { CampusReminder.cardIdFromKey(it) }
                    openedReminder = if (id == null) ReminderTarget(Page.COURSE) else ReminderTarget(Page.CLASSROOM, id)
                }
            }
        }
        if (activityResumed && intent.action == ACTION_SCREENSHOT) acceptScreenshot()
        if (intent.getBooleanExtra(SHOW_DEMO_REVIEW, false)) {
            intent.removeExtra(SHOW_DEMO_REVIEW)
            pendingDemoReview =
                intent.getStringExtra(DEMO_REVIEW_OUTCOME)?.let { name ->
                    DemoReviewOutcome.entries.firstOrNull { it.name == name }
                } ?: DemoReviewOutcome.REVIEW
            intent.removeExtra(DEMO_REVIEW_OUTCOME)
            return
        }
        val taskId = intent.getStringExtra(RESULT_TASK_ID) ?: return
        val current = PhoneTaskService.status.value
        if (current.taskId == taskId && !current.running) openedResult = taskId
    }

    private fun acceptScreenshot() {
        val image = pendingScreenshot?.second ?: return
        pendingScreenshot = null
        getSystemService(NotificationManager::class.java).cancel(SCREENSHOT_NOTIFICATION)
        if (chat.attachScreenshot(image)) {
            openedScreenshot = true
        } else {
            image.recycle()
            Toast.makeText(this, R.string.chat_screenshot_busy, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPause() {
        activityResumed = false
        voiceInput.cancel()
        super.onPause()
    }

    private fun showVoiceNotice(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun String.appendTranscript(text: String): String = if (isBlank()) text else "${trimEnd()} $text"

    private fun refreshPermissionState() {
        accessibilityRecoveryGranted = ScreenshotAccessibilityRecovery.hasPermission(this)
        overlayAllowed = Settings.canDrawOverlays(this)
        notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        exactRemindersAllowed = CampusReminders.canScheduleExactly(this)
        lifecycleScope.launch { CampusReminders.refresh(this@MainActivity) }
    }

    private fun toggleAccessibilityRecovery() {
        if (recoverAccessibility) {
            phoneControlSettings.recoverAccessibility = false
            recoverAccessibility = false
            ScreenshotAccessibilityRecovery.settingsChanged()
            return
        }
        lifecycleScope.launch {
            if (!ScreenshotAccessibilityRecovery.hasPermission(this@MainActivity) && privilegedTransport != PrivilegedTransport.OFF) {
                try {
                    phoneControlRouter.grantRecovery()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.device", "无障碍恢复授权失败", error)
                }
            }
            accessibilityRecoveryGranted = ScreenshotAccessibilityRecovery.hasPermission(this@MainActivity)
            phoneControlSettings.recoverAccessibility = accessibilityRecoveryGranted
            recoverAccessibility = accessibilityRecoveryGranted
            ScreenshotAccessibilityRecovery.settingsChanged()
            if (!recoverAccessibility) {
                Toast.makeText(this@MainActivity, R.string.phone_control_recovery_grant_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openWirelessPairing() {
        WirelessDebuggingSetup.showPairingNotification(this)
        try {
            startActivity(Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.phone_control_wireless_settings_missing, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun readScreenLocally() {
        val service = ScreenCaptureAccessibilityService.service.value ?: return
        if (!moveTaskToBack(true)) return
        Toast.makeText(this, R.string.phone_control_read_screen_hint, Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            kotlinx.coroutines.delay(700)
            val labels = AccessibilityDevice(service, fallback = null).previewLabels()
            screenPreview =
                labels?.takeIf { it.isNotEmpty() }?.joinToString("\n")
                    ?: getString(R.string.phone_control_read_screen_unavailable)
        }
    }

    private fun openExactReminderSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)))
        } catch (error: ActivityNotFoundException) {
            Log.w("enco.campus.reminders", "无法打开准时提醒设置", error)
            Toast.makeText(this, R.string.campus_reminder_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun grantPermissions() {
        if (permissionsGranting || ShizukuConnection.status.value != ShizukuStatus.CONNECTED) return
        permissionsGranting = true
        lifecycleScope.launch {
            var failed = false
            try {
                ShizukuConnection.withScreenService { it.grantSelfPermissions() }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failed = true
                Log.w("enco.shizuku", "一键授权调用失败", error)
            } finally {
                refreshPermissionState()
                permissionsGranting = false
            }
            PhoneTaskOverlayService.startIfAllowed(this@MainActivity)
            if (failed || !overlayAllowed || !notificationsAllowed || !ScreenshotAccessibilityRecovery.isEnabled(this@MainActivity)) {
                Toast.makeText(this@MainActivity, R.string.screen_control_grant_incomplete, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (error: ActivityNotFoundException) {
            Log.w("enco.device", "无法打开无障碍设置", error)
            Toast.makeText(this, R.string.screen_control_accessibility_permission, Toast.LENGTH_LONG).show()
        }
    }

    private fun openNotificationSettings() {
        val intent =
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        try {
            startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            Log.w("enco.device", "无法打开通知权限设置", error)
            Toast.makeText(this, R.string.screen_control_notification_settings_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName, null)))
        } catch (error: ActivityNotFoundException) {
            Log.w("enco.device", "无法打开悬浮窗权限设置", error)
            Toast.makeText(this, R.string.screen_control_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun openShizuku() {
        val launchIntent =
            packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
        try {
            startActivity(launchIntent)
        } catch (error: ActivityNotFoundException) {
            Log.w("enco.shizuku", "无法打开 Shizuku", error)
            Toast.makeText(this, R.string.shizuku_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    private enum class Page(
        val tab: EncoTab? = null,
    ) {
        CAMPUS(EncoTab.HOME),
        COURSE(EncoTab.COURSE),
        CHAT(EncoTab.CHAT),
        SETTINGS(EncoTab.SETTINGS),
        DETAIL,
        CLASSROOM,
        RELAY,
        MODELS,
        TRANSCRIPTION,
        PHONE,
        DEMO_REVIEW,
        DEMO_PICK,
    }

    private data class ApprovedTask(
        val request: PhoneTaskRequest,
        val stage: StageKind,
        val automaticGoal: String?,
    ) : java.io.Serializable

    companion object {
        private const val RESULT_TASK_ID = "result_task_id"
        private const val SHOW_DEMO_REVIEW = "show_demo_review"
        private const val DEMO_REVIEW_OUTCOME = "demo_review_outcome"
        private const val ACTION_SCREENSHOT = "xyz.her3.enco.action.SCREENSHOT_CHAT"
        private const val SCREENSHOT_CHANNEL = "screenshot_chat"
        private const val SCREENSHOT_NOTIFICATION = 4
        private var pendingScreenshot: Pair<String, Bitmap>? = null
        private var visibleActivityCount = 0
        internal val hasVisibleWindow: Boolean get() = visibleActivityCount > 0
        internal var windowVisits = 0
            private set

        internal fun showScreenshot(
            context: Context,
            image: Bitmap,
        ) {
            val app = context.applicationContext
            val notifications = app.getSystemService(NotificationManager::class.java)
            val main = Handler(Looper.getMainLooper())
            val key = UUID.randomUUID().toString()
            notifications.cancel(SCREENSHOT_NOTIFICATION)
            pendingScreenshot?.second?.recycle()
            pendingScreenshot = key to image
            val intent =
                Intent(app, MainActivity::class.java)
                    .setAction(ACTION_SCREENSHOT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            try {
                app.startActivity(intent)
            } catch (error: RuntimeException) {
                Log.w("enco.ui", "无法直接打开截图问答", error)
            }
            main.postDelayed({
                if (pendingScreenshot?.first == key) showScreenshotNotification(app, notifications, intent)
            }, 1_500)
            main.postDelayed({
                pendingScreenshot?.takeIf { it.first == key }?.second?.let {
                    pendingScreenshot = null
                    it.recycle()
                    notifications.cancel(SCREENSHOT_NOTIFICATION)
                }
            }, 60_000)
        }

        private fun showScreenshotNotification(
            app: Context,
            manager: NotificationManager,
            intent: Intent,
        ) {
            Toast.makeText(app, R.string.chat_screenshot_open, Toast.LENGTH_LONG).show()
            if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(
                NotificationChannel(
                    SCREENSHOT_CHANNEL,
                    app.getString(R.string.chat_screenshot_title),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            val open = PendingIntent.getActivity(app, SCREENSHOT_NOTIFICATION, intent, PendingIntent.FLAG_IMMUTABLE)
            val notification =
                Notification
                    .Builder(app, SCREENSHOT_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setContentTitle(app.getString(R.string.chat_screenshot_title))
                    .setContentText(app.getString(R.string.chat_screenshot_open))
                    .setContentIntent(open)
                    .setTimeoutAfter(58_000)
                    .setAutoCancel(true)
                    .build()
            try {
                manager.notify(SCREENSHOT_NOTIFICATION, notification)
            } catch (error: SecurityException) {
                Log.w("enco.ui", "无法显示截图问答通知", error)
            }
        }

        internal fun showTaskResult(
            context: Context,
            taskId: String,
        ) {
            try {
                context.startActivity(
                    Intent(context, MainActivity::class.java)
                        .putExtra(RESULT_TASK_ID, taskId)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            } catch (error: RuntimeException) {
                Log.w("enco.ui", "无法打开手机任务结果", error)
            }
        }

        /** 示教录制结束后回到 enco，打开步骤确认页。 */
        internal fun showDemoReview(
            context: Context,
            outcome: DemoReviewOutcome = DemoReviewOutcome.REVIEW,
        ) {
            try {
                context.startActivity(
                    Intent(context, MainActivity::class.java)
                        .putExtra(SHOW_DEMO_REVIEW, true)
                        .putExtra(DEMO_REVIEW_OUTCOME, outcome.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            } catch (error: RuntimeException) {
                Log.w("enco.ui", "无法打开示教确认页", error)
            }
        }
    }
}
