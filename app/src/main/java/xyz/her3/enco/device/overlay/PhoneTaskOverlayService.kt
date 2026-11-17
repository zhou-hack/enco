package xyz.her3.enco.device.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.her3.enco.R
import xyz.her3.enco.device.ScreenCapture
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.a11y.ScreenshotAccessibilityRecovery
import xyz.her3.enco.device.service.PhoneTaskService
import xyz.her3.enco.device.shell.ScreenFrame
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.ui.MainActivity
import xyz.her3.enco.ui.screen.ScreenControlOverlay

class PhoneTaskOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var shortcutHost: Context? = null
    private var taskRendering: Job? = null
    private var captureJob: Job? = null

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
        scope.launch { ScreenCaptureAccessibilityService.service.collect { updateOverlays() } }
        scope.launch { PhoneTaskService.status.collect { shortcutOverlay?.setVirtualTaskRunning(it.inChat && it.running) } }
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
            if (overlayAllowed && taskOverlay == null) {
                val task =
                    PhoneTaskOverlay(
                        this,
                        onOpen = ::openEnco,
                        onOpenResult = { taskId -> MainActivity.showTaskResult(this, taskId) },
                        onStop = { stopService(Intent(this, PhoneTaskService::class.java)) },
                        onDismiss = { dismissResult(PhoneTaskService.status.value.taskId) },
                        onPermissionRevoked = ::updateOverlays,
                    )
                taskOverlay = task
                task.attach()
                task.setCaptureHidden(captureHidden)
                taskRendering = scope.launch { PhoneTaskService.status.collect(task::render) }
            } else if (!overlayAllowed) {
                taskRendering?.cancel()
                taskOverlay?.close()
                taskOverlay = null
            }
            if (shortcutHost !== host) {
                val previousDock = shortcutOverlay?.dock
                shortcutOverlay?.close()
                val shortcut =
                    ScreenshotShortcutOverlay(
                        host,
                        accessibilityWindow = host is ScreenCaptureAccessibilityService,
                        onCapture = { capture(ask = false) },
                        onAsk = { capture(ask = true) },
                        onPermissionRevoked = ::updateOverlays,
                    )
                if (previousDock != null) shortcut.dock = previousDock
                shortcutHost = host
                shortcutOverlay = shortcut
                shortcut.attach()
                shortcut.setCaptureHidden(captureHidden)
                shortcut.setVirtualTaskRunning(PhoneTaskService.status.value.let { it.inChat && it.running })
            }
        } catch (error: RuntimeException) {
            Log.w("enco.device", "无法打开快捷悬浮球与任务状态", error)
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        taskOverlay?.close()
        shortcutOverlay?.close()
        taskOverlay = null
        shortcutOverlay = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        shortcutOverlay?.onConfigurationChanged()
    }

    private fun capture(ask: Boolean) {
        if (captureJob?.isActive == true) return
        captureJob =
            scope.launch {
                try {
                    val image = ScreenCapture.capture(this@PhoneTaskOverlayService)
                    if (ask) {
                        MainActivity.showScreenshot(this@PhoneTaskOverlayService, image)
                    } else {
                        try {
                            ScreenCapture.saveToGallery(this@PhoneTaskOverlayService, image)
                            Toast.makeText(this@PhoneTaskOverlayService, R.string.screen_capture_saved, Toast.LENGTH_SHORT).show()
                        } finally {
                            image.recycle()
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: ScreenCapture.OwnWindowException) {
                    Toast.makeText(this@PhoneTaskOverlayService, R.string.screen_capture_own_window, Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    Log.w("enco.device", "快捷球截图失败", error)
                    Toast.makeText(this@PhoneTaskOverlayService, R.string.screen_control_failed, Toast.LENGTH_LONG).show()
                }
            }
    }

    private fun openEnco() {
        try {
            startActivity(encoIntent())
        } catch (error: RuntimeException) {
            Log.w("enco.device", "无法从悬浮球打开 enco", error)
            Toast.makeText(this, R.string.phone_task_overlay_open_failed, Toast.LENGTH_SHORT).show()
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
        private const val CHANNEL = "phone_task_overlay"
        private const val NOTIFICATION = 3
        private var taskOverlay: PhoneTaskOverlay? = null
        private var shortcutOverlay: ScreenshotShortcutOverlay? = null
        private val captureMutex = Mutex()
        private var captureHidden = false
        internal val isVisible: Boolean get() = taskOverlay?.isVisible == true
        private val anyOverlayVisible: Boolean
            get() = taskOverlay?.isVisible == true || shortcutOverlay?.isVisible == true || ScreenControlOverlay.active?.isVisible == true

        private fun canShowShortcut(context: Context): Boolean =
            Settings.canDrawOverlays(context) || ScreenCaptureAccessibilityService.service.value != null

        internal fun dismissResult(taskId: String?) {
            taskOverlay?.dismissResult(taskId)
        }

        internal fun startIfAllowed(context: Context) {
            if (!canShowShortcut(context) || taskOverlay != null || shortcutOverlay != null) return
            try {
                context.startForegroundService(Intent(context, PhoneTaskOverlayService::class.java))
            } catch (error: RuntimeException) {
                Log.w("enco.device", "系统未能启动悬浮球", error)
            }
        }

        internal suspend fun captureTaskFrame(capture: suspend () -> ShellFrame?): ShellFrame? =
            captureTaskFrame(capture, { it.image }, { frame, bitmap -> frame.image = bitmap })

        internal suspend fun captureTaskScreen(capture: suspend () -> ScreenFrame?): ScreenFrame? =
            captureTaskFrame(capture, { it.image }, { frame, bitmap -> frame.image = bitmap })

        private suspend fun <T> captureTaskFrame(
            capture: suspend () -> T?,
            imageOf: (T) -> Bitmap?,
            replaceImage: (T, Bitmap) -> Unit,
        ): T? =
            captureMutex.withLock {
                val before = withContext(Dispatchers.Main.immediate) { overlayRegions() }
                val frame = capture() ?: return@withLock null
                val image = imageOf(frame) ?: return@withLock frame
                var masked: Bitmap? = null
                var delivered = false
                try {
                    val after = withContext(Dispatchers.Main.immediate) { overlayRegions() }
                    if (before != after) return@withLock null
                    withContext(Dispatchers.Default) { masked = image.maskOverlays(before) }
                    replaceImage(frame, checkNotNull(masked))
                    delivered = true
                    frame
                } finally {
                    if (!delivered || masked !== image) image.recycle()
                    if (!delivered && masked !== image) masked?.recycle()
                }
            }

        private fun overlayRegions() =
            listOfNotNull(taskOverlay?.captureBounds(), shortcutOverlay?.captureBounds(), ScreenControlOverlay.active?.captureBounds())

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
            val wasVisible = anyOverlayVisible
            captureHidden = true
            try {
                taskOverlay?.setCaptureHidden(true)
                shortcutOverlay?.setCaptureHidden(true)
                ScreenControlOverlay.active?.setHidden(true)
                // 等悬浮窗退出合成，再截图或注入触摸。
                if (wasVisible) delay(200)
                return action()
            } finally {
                captureHidden = false
                taskOverlay?.setCaptureHidden(false)
                shortcutOverlay?.setCaptureHidden(false)
                ScreenControlOverlay.active?.setHidden(false)
            }
        }
    }
}
