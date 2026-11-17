package xyz.her3.enco.device.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.device.containsEncoWindow
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.readMainScreenNodes
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.toMainScreenPreview
import kotlin.coroutines.resumeWithException

class ScreenCaptureAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        connected.value = this
        PhoneTaskOverlayService.startIfAllowed(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        connected.compareAndSet(this, null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        connected.compareAndSet(this, null)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    internal suspend fun observeMainScreen(): ShellFrame? {
        val root = mainScreenRoot() ?: return null
        val window = root.identity()
        val nodes =
            try {
                root.readMainScreenNodes()
            } finally {
                root.recycle()
            }
        val bitmap = withTimeoutOrNull(2_000) { capture() } ?: return null
        val unchanged =
            try {
                val current = mainScreenRoot()
                try {
                    current?.identity() == window
                } finally {
                    current?.recycle()
                }
            } catch (error: RuntimeException) {
                bitmap.recycle()
                throw error
            }
        if (!unchanged) {
            bitmap.recycle()
            return null
        }
        val width = bitmap.width
        val height = bitmap.height
        Log.d("enco.device", "主屏观察来源：无障碍，控件数=${nodes.size}")
        return ShellFrame().apply {
            // 仅读取截图与控件，动作需由 Shizuku 重新生成有效帧。
            id = 0
            packageName = window.packageName
            this.width = width
            this.height = height
            this.nodes = nodes
            image = bitmap.toMainScreenPreview()
        }
    }

    @Suppress("DEPRECATION")
    private fun mainScreenRoot(): AccessibilityNodeInfo? {
        val windows = windowsOnAllDisplays[Display.DEFAULT_DISPLAY].orEmpty()
        if (windows.containsEncoWindow()) return null
        val root = rootInActiveWindow ?: return null
        if (root.packageName.isNullOrBlank() || root.packageName?.toString() == packageName || windows.none { it.id == root.windowId }) {
            root.recycle()
            return null
        }
        return root
    }

    private fun AccessibilityNodeInfo.identity(): WindowIdentity = WindowIdentity(windowId, packageName?.toString(), className?.toString())

    private data class WindowIdentity(
        val id: Int,
        val packageName: String?,
        val className: String?,
    )

    internal suspend fun capture(): Bitmap =
        suspendCancellableCoroutine { continuation ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                Dispatchers.Default.asExecutor(),
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val bitmap =
                            try {
                                screenshot.hardwareBuffer.use { buffer ->
                                    val hardware = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace))
                                    try {
                                        checkNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
                                    } finally {
                                        hardware.recycle()
                                    }
                                }
                            } catch (error: RuntimeException) {
                                continuation.resumeWithException(error)
                                return
                            }
                        continuation.resume(bitmap) { _, unused, _ -> unused.recycle() }
                    }

                    override fun onFailure(errorCode: Int) {
                        continuation.resumeWithException(IllegalStateException("无障碍截图失败，系统错误 $errorCode"))
                    }
                },
            )
        }

    internal companion object {
        private val connected = MutableStateFlow<ScreenCaptureAccessibilityService?>(null)
        val service = connected.asStateFlow()
    }
}
