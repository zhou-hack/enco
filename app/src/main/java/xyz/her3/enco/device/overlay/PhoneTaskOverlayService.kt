package xyz.her3.enco.device.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusCardStore
import xyz.her3.enco.core.campus.ScreenshotCampusExtractor
import xyz.her3.enco.device.ScreenCapture
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.a11y.ScreenshotAccessibilityRecovery
import xyz.her3.enco.device.service.PhoneTaskService
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.ui.MainActivity
import xyz.her3.enco.ui.screen.ScreenControlOverlay
import java.time.ZonedDateTime

class PhoneTaskOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var shortcutHost: Context? = null
    private var captureJob: Job? = null
    private var savingScreenshot: Job? = null
    private var longScreenshotFrames: MutableList<Bitmap>? = null
    private var longScreenshotFrameSize: Pair<Int, Int>? = null
    private var finishLongScreenshotWhenCaptured = false
    private var screenOffRegistered = false
    private val campusCards by lazy { CampusCardStore(this) }
    private val modelSettings by lazy { ModelSettingsStore(this) }
    private val modelClient by lazy { ChatClient() }
    private val screenOff =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                dismissScreenshot()
                cancelLongScreenshot()
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (!canShowShortcut(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        started = true
        startForeground(NOTIFICATION, notification())
        ScreenshotAccessibilityRecovery.start(this)
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        screenOffRegistered = true
        scope.launch { ScreenCaptureAccessibilityService.service.collect { updateOverlays() } }
        scope.launch {
            PhoneTaskService.status.collect { status ->
                shortcutOverlay?.renderTask(status, dismissedTaskId)
                if (status.running) {
                    dismissScreenshot()
                    cancelLongScreenshot()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun updateOverlays() {
        val overlayAllowed = Settings.canDrawOverlays(this)
        val host = ScreenCaptureAccessibilityService.service.value ?: this.takeIf { overlayAllowed }
        if (host == null) {
            stopSelf()
            return
        }
        try {
            if (shortcutHost !== host) {
                val previousDock = shortcutOverlay?.dock
                if (shortcutHost != null) {
                    dismissScreenshot()
                    cancelLongScreenshot()
                }
                shortcutOverlay?.close()
                campusOverlay =
                    ScreenshotCampusOverlay(
                        host,
                        host is ScreenCaptureAccessibilityService,
                        ::dismissScreenshot,
                        ::confirmScreenshot,
                    ).also {
                        it.setCaptureHidden(captureHidden)
                    }
                val shortcut =
                    ScreenshotShortcutOverlay(
                        host,
                        accessibilityWindow = host is ScreenCaptureAccessibilityService,
                        onCapture = { capture(ask = false) },
                        onAsk = ::toggleLongScreenshot,
                        onOpenResult = { taskId -> MainActivity.showTaskResult(this, taskId) },
                        onStop = { stopService(Intent(this, PhoneTaskService::class.java)) },
                        onPermissionRevoked = ::updateOverlays,
                    )
                if (previousDock != null) shortcut.dock = previousDock
                shortcutHost = host
                shortcutOverlay = shortcut
                shortcut.attach()
                shortcut.setCaptureHidden(captureHidden)
                shortcut.renderTask(PhoneTaskService.status.value, dismissedTaskId)
            }
        } catch (error: RuntimeException) {
            Log.w("enco.device", "无法打开快捷悬浮球与任务状态", error)
            stopSelf()
        }
    }

    override fun onDestroy() {
        cancelLongScreenshot()
        scope.cancel()
        if (screenOffRegistered) unregisterReceiver(screenOff)
        shortcutOverlay?.close()
        campusOverlay?.close()
        shortcutOverlay = null
        campusOverlay = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        shortcutOverlay?.onConfigurationChanged()
        campusOverlay?.onConfigurationChanged()
    }

    private fun capture(ask: Boolean) {
        if (PhoneTaskService.status.value.running || captureJob?.isActive == true || savingScreenshot?.isActive == true) return
        if (longScreenshotFrames != null) {
            captureLongScreenshotFrame()
            return
        }
        campusOverlay?.close()
        captureJob =
            scope.launch {
                try {
                    if (ask) {
                        MainActivity.showScreenshot(this@PhoneTaskOverlayService, ScreenCapture.capture(this@PhoneTaskOverlayService))
                    } else {
                        val captured = ScreenCapture.capture(this@PhoneTaskOverlayService)
                        try {
                            recognizeScreenshot(captured)
                        } finally {
                            captured.recycle()
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: ScreenCapture.OwnWindowException) {
                    captureError(ask, R.string.screen_capture_own_window)
                } catch (error: Exception) {
                    Log.w("enco.device", "快捷球截图处理失败：${error.javaClass.simpleName}")
                    val message =
                        if (campusOverlay?.state == ScreenshotCampusState.Loading) {
                            R.string.screenshot_campus_failed
                        } else {
                            R.string.screen_control_failed
                        }
                    captureError(ask, message)
                }
            }
    }

    private fun toggleLongScreenshot() {
        if (PhoneTaskService.status.value.running || savingScreenshot?.isActive == true) return
        if (longScreenshotFrames != null) {
            finishLongScreenshot()
            return
        }
        if (captureJob?.isActive == true) return
        longScreenshotFrames = mutableListOf()
        shortcutOverlay?.renderLongScreenshot(0)
        Toast.makeText(this, R.string.screen_capture_long_started, Toast.LENGTH_LONG).show()
        captureLongScreenshotFrame()
    }

    private fun captureLongScreenshotFrame() {
        val frames = longScreenshotFrames ?: return
        if (frames.size >= MAX_LONG_SCREENSHOT_FRAMES) {
            Toast.makeText(this, R.string.screen_capture_long_limit, Toast.LENGTH_LONG).show()
            return
        }
        if (captureJob?.isActive == true || PhoneTaskService.status.value.running) return
        captureJob =
            scope.launch {
                var capturedFrame: Bitmap? = null
                try {
                    val frame = ScreenCapture.capture(this@PhoneTaskOverlayService)
                    capturedFrame = frame
                    if (frames !== longScreenshotFrames) return@launch
                    val sourceSize = frame.width to frame.height
                    val expectedSize = longScreenshotFrameSize
                    require(expectedSize == null || expectedSize == sourceSize) { "截取过程中屏幕方向发生变化" }
                    longScreenshotFrameSize = sourceSize
                    val scale = 720f / frame.width
                    if (scale < 1f) {
                        val reduced = Bitmap.createScaledBitmap(frame, 720, (frame.height * scale).toInt().coerceAtLeast(1), true)
                        frame.recycle()
                        capturedFrame = null
                        frames += reduced
                    } else {
                        frames += frame
                        capturedFrame = null
                    }
                    shortcutOverlay?.renderLongScreenshot(frames.size)
                    Toast.makeText(this@PhoneTaskOverlayService, R.string.screen_capture_long_frame_added, Toast.LENGTH_SHORT).show()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.device", "长截图分段截取失败：${error.javaClass.simpleName}")
                    Toast.makeText(this@PhoneTaskOverlayService, R.string.screen_control_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    capturedFrame?.recycle()
                    if (finishLongScreenshotWhenCaptured) {
                        finishLongScreenshotWhenCaptured = false
                        scope.launch {
                            yield()
                            finishLongScreenshot()
                        }
                    }
                }
            }
    }

    private fun finishLongScreenshot() {
        val frames = longScreenshotFrames ?: return
        if (captureJob?.isActive == true) {
            finishLongScreenshotWhenCaptured = true
            return
        }
        longScreenshotFrames = null
        longScreenshotFrameSize = null
        shortcutOverlay?.renderLongScreenshot(0)
        if (frames.isEmpty()) {
            Toast.makeText(this, R.string.screen_capture_long_empty, Toast.LENGTH_SHORT).show()
            return
        }
        savingScreenshot =
            scope.launch {
                var stitched: Bitmap? = null
                try {
                    stitched = ScreenCapture.stitchVertical(frames)
                    recognizeScreenshot(stitched)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.device", "长截图处理失败：${error.javaClass.simpleName}")
                    Toast.makeText(this@PhoneTaskOverlayService, R.string.screen_capture_long_failed, Toast.LENGTH_LONG).show()
                } finally {
                    stitched?.recycle()
                    frames.forEach { it.recycle() }
                }
            }
    }

    private suspend fun recognizeScreenshot(image: Bitmap) {
        val now = ZonedDateTime.now()
        if (campusOverlay?.show(ScreenshotCampusState.Loading) != true) return
        val config = modelSettings.load()
        if (config == null) {
            captureError(false, R.string.campus_model_required)
            return
        }
        val result =
            withTimeoutOrNull(90_000L) {
                val imageUrls = ScreenCapture.imageDataUrls(image, 2048)
                ScreenshotCampusExtractor(ChatLlmClient(config, modelClient)).recognize(imageUrls, now, campusCards.periods.first())
            }
        when {
            result == null -> captureError(false, R.string.screenshot_campus_failed)
            result.isEmpty -> captureError(false, R.string.screenshot_campus_empty)
            else -> campusOverlay?.show(ScreenshotCampusState.Preview(result))
        }
    }

    private fun captureError(
        ask: Boolean,
        message: Int,
    ) {
        if (!ask && campusOverlay?.show(ScreenshotCampusState.Notice(message)) == true) return
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dismissScreenshot() {
        captureJob?.cancel()
        campusOverlay?.close()
    }

    private fun cancelLongScreenshot() {
        finishLongScreenshotWhenCaptured = false
        longScreenshotFrames?.forEach { it.recycle() }
        longScreenshotFrames = null
        longScreenshotFrameSize = null
        shortcutOverlay?.renderLongScreenshot(0)
    }

    private fun confirmScreenshot() {
        if (savingScreenshot?.isActive == true) return
        val overlay = campusOverlay ?: return
        val preview = overlay.state as? ScreenshotCampusState.Preview ?: return
        if (preview.saving || !overlay.isVisible) return
        if (!overlay.show(preview.copy(saving = true, failed = false))) return
        savingScreenshot =
            scope.launch {
                val result =
                    try {
                        campusCards.importScreenshot(preview.draft)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("enco.campus", "保存截图识别结果失败：${error.javaClass.simpleName}")
                        null
                    }
                if (!overlay.isVisible) return@launch
                when {
                    result == null -> overlay.show(preview.copy(failed = true))
                    result.isEmpty -> overlay.show(ScreenshotCampusState.Notice(R.string.screenshot_campus_duplicates))
                    else -> overlay.show(ScreenshotCampusState.Saved(result))
                }
            }
    }

    private fun encoIntent() =
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun notification(): Notification {
        val title = getString(R.string.phone_task_overlay_notification)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
        return Notification
            .Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(title)
            .setContentIntent(PendingIntent.getActivity(this, 0, encoIntent(), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val MAX_LONG_SCREENSHOT_FRAMES = 10
        private const val CHANNEL = "phone_task_overlay"
        private const val NOTIFICATION = 3
        private var dismissedTaskId: String? = null
        private var shortcutOverlay: ScreenshotShortcutOverlay? = null
        private var campusOverlay: ScreenshotCampusOverlay? = null
        private val captureMutex = Mutex()
        internal var captureHidden = false
            private set
        internal val hasShortcut: Boolean get() = shortcutOverlay != null
        private val anyOverlayVisible: Boolean
            get() =
                shortcutOverlay?.isVisible == true ||
                    campusOverlay?.isVisible == true || ScreenControlOverlay.active?.isVisible == true

        private fun canShowShortcut(context: Context): Boolean =
            Settings.canDrawOverlays(context) || ScreenCaptureAccessibilityService.service.value != null

        internal fun dismissResult(taskId: String?) {
            val status = PhoneTaskService.status.value
            if (status.running || taskId == null || status.taskId != taskId) return
            dismissedTaskId = taskId
            shortcutOverlay?.renderTask(status, dismissedTaskId)
        }

        internal fun startIfAllowed(context: Context) {
            if (!canShowShortcut(context) || shortcutOverlay != null) return
            try {
                context.startForegroundService(Intent(context, PhoneTaskOverlayService::class.java))
            } catch (error: RuntimeException) {
                Log.w("enco.device", "系统未能启动悬浮球", error)
            }
        }

        private fun overlayRegions() =
            listOfNotNull(
                shortcutOverlay?.captureBounds(),
                campusOverlay?.captureBounds(),
                ScreenControlOverlay.active?.captureBounds(),
            )

        internal suspend fun withTouchTarget(
            x: Int,
            y: Int,
            requiresVisiblePoint: Boolean,
            action: suspend () -> Boolean,
        ): Boolean =
            withContext(Dispatchers.Main.immediate) {
                captureMutex.withLock {
                    if (overlayRegions().any { x in it.left..it.right && y in it.top..it.bottom }) {
                        if (requiresVisiblePoint) return@withLock false
                        drawWithoutOverlay(action)
                    } else {
                        action()
                    }
                }
            }

        internal suspend fun <T> withoutOverlay(action: suspend () -> T): T = captureMutex.withLock { drawWithoutOverlay(action) }

        private suspend fun <T> drawWithoutOverlay(action: suspend () -> T): T {
            try {
                val wasVisible =
                    withContext(Dispatchers.Main.immediate) {
                        anyOverlayVisible.also { updateCaptureVisibility(true) }
                    }
                // 等悬浮窗退出合成，再截图或注入触摸。
                if (wasVisible) delay(200)
                return action()
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) { updateCaptureVisibility(false) }
            }
        }

        private fun updateCaptureVisibility(hidden: Boolean) {
            captureHidden = hidden
            shortcutOverlay?.setCaptureHidden(hidden)
            campusOverlay?.setCaptureHidden(hidden)
            ScreenControlOverlay.active?.setHidden(hidden)
        }
    }
}
