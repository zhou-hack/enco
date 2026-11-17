package xyz.her3.enco.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.PhoneTaskKind
import xyz.her3.enco.core.agent.PhoneTaskPermission
import xyz.her3.enco.core.agent.PhoneTaskRequest
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.a11y.ScreenshotAccessibilityRecovery
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.service.PhoneTaskReview
import xyz.her3.enco.device.service.PhoneTaskService
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.shizuku.ShizukuStatus
import xyz.her3.enco.ui.chat.ChatScreen
import xyz.her3.enco.ui.chat.ChatViewModel
import xyz.her3.enco.ui.confirm.PhoneTaskDialog
import xyz.her3.enco.ui.confirm.PhoneTaskPermissionDialog
import xyz.her3.enco.ui.screen.ScreenControlService
import xyz.her3.enco.ui.settings.model.ModelSettingsScreen
import xyz.her3.enco.ui.theme.EncoTheme
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var overlayAllowed by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private var permissionsGranting by mutableStateOf(false)
    private var activityResumed by mutableStateOf(false)
    private var openedResult by mutableStateOf<String?>(null)
    private var openedScreenshot by mutableStateOf(false)
    private val chat by viewModels<ChatViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readLaunchIntent(intent)
        ScreenshotAccessibilityRecovery.start(this)
        enableEdgeToEdge()
        setContent {
            EncoTheme {
                var page by rememberSaveable { mutableStateOf(Page.CHAT) }
                var waitingForShizuku by rememberSaveable { mutableStateOf<ApprovedTask?>(null) }
                val state by chat.state.collectAsState()
                val task by PhoneTaskService.status.collectAsState()
                LaunchedEffect(openedScreenshot) {
                    if (openedScreenshot) {
                        page = Page.CHAT
                        openedScreenshot = false
                    }
                }
                LaunchedEffect(openedResult) {
                    openedResult?.let { taskId ->
                        page = Page.CHAT
                        chat.openTaskResult(taskId)
                        PhoneTaskOverlayService.dismissResult(taskId)
                        openedResult = null
                    }
                }
                val runTask: (ApprovedTask) -> Unit = { approved ->
                    chat.approvePhoneRequest(approved.request) { taskId -> startPhoneTask(approved, taskId) }
                }
                val back = {
                    if (page == Page.MODELS) chat.cancelSettingsAction()
                    if (waitingForShizuku != null) chat.declinePhoneRequest()
                    waitingForShizuku = null
                    page = Page.CHAT
                }
                BackHandler(enabled = page != Page.CHAT, onBack = back)
                when (page) {
                    Page.CHAT -> {
                        ChatScreen(
                            state = state,
                            onEditDraft = chat::editDraft,
                            onSend = chat::send,
                            onRemoveScreenshot = chat::removeScreenshot,
                            onNewChat = chat::newChat,
                            onOpenChat = chat::openChat,
                            onStop = chat::stop,
                            onModelSettings = {
                                chat.clearSettingsNotice()
                                page = Page.MODELS
                            },
                            onPhoneControl = { page = Page.PHONE },
                            task = task,
                            onStopPhoneTask = ::stopPhoneTask,
                            onConfirmPhoneAction = PhoneTaskService::answerTap,
                        )
                    }

                    Page.MODELS -> {
                        ModelSettingsScreen(
                            state = state,
                            onBack = back,
                            onSubmit = { endpoint, model, key, testOnly ->
                                chat.submitSettings(endpoint, model, key, testOnly) { page = Page.CHAT }
                            },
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
                        LaunchedEffect(status, waitingForShizuku, activityResumed) {
                            if (status == ShizukuStatus.CONNECTED && activityResumed) {
                                waitingForShizuku?.let { approved ->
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
                                chat.send()
                            },
                            onStopTask = ::stopPhoneTask,
                        )
                    }
                }
                val request = state.phoneRequest
                if (request != null && waitingForShizuku == null && !state.generating) {
                    if (task.running) {
                        LaunchedEffect(request) {
                            chat.declinePhoneRequest(R.string.phone_task_busy)
                        }
                    } else {
                        PhoneTaskPermissionDialog(
                            body =
                                if (request.kind == PhoneTaskKind.APP_CONTROL) {
                                    stringResource(R.string.phone_task_allow_app, request.goal, request.apps.joinToString("、"))
                                } else {
                                    stringResource(
                                        when (request.kind) {
                                            PhoneTaskKind.WECHAT_NAVIGATION -> R.string.phone_task_allow_vision
                                            PhoneTaskKind.WECHAT_MESSAGE -> R.string.phone_task_allow_wechat_send
                                            PhoneTaskKind.GMAIL_INBOX -> R.string.phone_task_allow_gmail
                                            PhoneTaskKind.SETTINGS -> R.string.phone_task_allow_body
                                            PhoneTaskKind.APP_CONTROL -> R.string.phone_task_allow_app
                                        },
                                        request.goal,
                                    )
                                },
                            canSelectVirtual = request.kind == PhoneTaskKind.APP_CONTROL && Build.VERSION.SDK_INT >= 34,
                            onEnableOverlay = if (overlayAllowed) null else ::openOverlaySettings,
                            onCancel = { chat.declinePhoneRequest() },
                            onAllow = { permission, stage ->
                                val approved = ApprovedTask(request, permission, stage)
                                if (ShizukuConnection.status.value == ShizukuStatus.CONNECTED) {
                                    runTask(approved)
                                } else {
                                    waitingForShizuku = approved
                                    page = Page.PHONE
                                    ShizukuConnection.refresh(requestPermission = true)
                                    Toast.makeText(this, R.string.phone_task_setup, Toast.LENGTH_LONG).show()
                                }
                            },
                        )
                    }
                }
                when (val review = task.review.takeUnless { task.inChat }) {
                    is PhoneTaskReview.Send -> {
                        PhoneTaskDialog(
                            title = stringResource(R.string.phone_task_confirm_send),
                            body = stringResource(R.string.phone_task_send_body, review.message.recipient, review.message.message),
                            confirmLabel = R.string.phone_task_send,
                            onCancel = { PhoneTaskService.answerTap(false) },
                            onConfirm = {
                                moveTaskToBack(true)
                                PhoneTaskService.answerTap(true)
                            },
                        )
                    }

                    is PhoneTaskReview.Tap -> {
                        PhoneTaskDialog(
                            title = stringResource(R.string.phone_task_review_tap),
                            body = stringResource(R.string.phone_task_review_tap_body, review.action.label),
                            confirmLabel = R.string.phone_task_allow_tap,
                            onCancel = { PhoneTaskService.answerTap(false) },
                            onConfirm = {
                                moveTaskToBack(true)
                                PhoneTaskService.answerTap(true)
                            },
                            preview = review.preview,
                            tap = review.action,
                        )
                    }

                    is PhoneTaskReview.AppAction -> {
                        PhoneTaskDialog(
                            title = stringResource(R.string.phone_task_app_review),
                            body = review.body,
                            confirmLabel = R.string.phone_task_app_allow_action,
                            onCancel = { PhoneTaskService.answerTap(false) },
                            onConfirm = {
                                moveTaskToBack(true)
                                PhoneTaskService.answerTap(true)
                            },
                            preview = review.preview,
                            tap = review.point,
                        )
                    }

                    null -> {}
                }
            }
        }
    }

    private fun startPhoneTask(
        approved: ApprovedTask,
        taskId: String,
    ): Boolean {
        val (kind, goal) = approved.request
        try {
            stopService(Intent(this, ScreenControlService::class.java))
            if (approved.stage == StageKind.MAIN) PhoneTaskOverlayService.startIfAllowed(this)
            startForegroundService(
                Intent(this, PhoneTaskService::class.java)
                    .putExtra(PhoneTaskService.TASK_ID, taskId)
                    .putExtra(PhoneTaskService.GOAL, goal)
                    .putExtra(PhoneTaskService.KIND, kind.name)
                    .putStringArrayListExtra(PhoneTaskService.APPS, ArrayList(approved.request.apps))
                    .putExtra(PhoneTaskService.PERMISSION, approved.permission.name)
                    .putExtra(PhoneTaskService.STAGE, approved.stage.name),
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
        activityResumed = true
        acceptScreenshot()
        refreshPermissionState()
        PhoneTaskOverlayService.startIfAllowed(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readLaunchIntent(intent)
    }

    private fun readLaunchIntent(intent: Intent) {
        if (activityResumed && intent.action == ACTION_SCREENSHOT) acceptScreenshot()
        val taskId = intent.getStringExtra(RESULT_TASK_ID) ?: return
        val current = PhoneTaskService.status.value
        if (current.taskId == taskId && current.canViewResult) openedResult = taskId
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
        super.onPause()
    }

    private fun refreshPermissionState() {
        overlayAllowed = Settings.canDrawOverlays(this)
        notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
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

    private enum class Page { CHAT, MODELS, PHONE }

    private data class ApprovedTask(
        val request: PhoneTaskRequest,
        val permission: PhoneTaskPermission,
        val stage: StageKind,
    ) : java.io.Serializable

    companion object {
        private const val RESULT_TASK_ID = "result_task_id"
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
    }
}
