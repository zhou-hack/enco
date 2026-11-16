package xyz.her3.enco.device.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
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
