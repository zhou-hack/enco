package xyz.her3.enco.device.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.device.containsEncoWindow
import xyz.her3.enco.device.demo.DemoRecorder
import xyz.her3.enco.device.demo.DemoRecordingState
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.readMainScreenNodes
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.toMainScreenPreview
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException

class ScreenCaptureAccessibilityService : AccessibilityService() {
    private val frameIds = AtomicLong()

    @Volatile
    internal var lastUiEvent = 0L
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo =
            serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
        connected.value = this
        PhoneTaskOverlayService.startIfAllowed(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.packageName?.toString() != packageName) lastUiEvent = SystemClock.uptimeMillis()
        forwardToRecorder(event)
    }

    /** 录制示教时把事件交给录制器。没有在录制时不做任何额外工作。 */
    private fun forwardToRecorder(event: AccessibilityEvent) {
        if (DemoRecorder.state.value !is DemoRecordingState.Recording &&
            DemoRecorder.state.value !is DemoRecordingState.Paused
        ) {
            return
        }
        val root = recorderRoot() ?: return
        try {
            DemoRecorder.onEvent(event, root)
        } catch (error: RuntimeException) {
            Log.w("enco.demo", "示教录制处理事件失败：${error.javaClass.simpleName}")
        } finally {
            root.recycle()
        }
    }

    /** 录制时读取当前应用窗口的根节点；enco 在前台时返回 null。 */
    private fun recorderRoot(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() == packageName) {
            root.recycle()
            return null
        }
        return root
    }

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

    internal fun controlAvailable(): Boolean =
        service.value === this &&
            getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    @Suppress("DEPRECATION")
    internal fun <T> withControlWindow(block: (AccessibilityNodeInfo, ControlWindow) -> T): T? {
        if (!controlAvailable()) return null
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val size = Point().also(display::getRealSize)
        if (size.x <= 0 || size.y <= 0) return null
        val windows = windowsOnAllDisplays[Display.DEFAULT_DISPLAY].orEmpty()
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val window = apps.firstOrNull { it.isActive } ?: apps.firstOrNull { it.isFocused } ?: return null
        val root = window.root ?: return null
        try {
            if (!root.refresh()) return null
            val owner = root.packageName?.toString()?.takeIf { it.isNotBlank() && it != packageName } ?: return null
            val bounds = Rect().also(window::getBoundsInScreen)
            val occluders =
                windows
                    .filter {
                        it.layer > window.layer && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    }.map { above -> Rect().also(above::getBoundsInScreen) }
            return block(root, ControlWindow(window.id, owner, size.x, size.y, display.rotation, bounds, occluders))
        } finally {
            root.recycle()
        }
    }

    internal fun readControlTree(): ControlTree? =
        withControlWindow { root, window ->
            ControlTree(
                window,
                ShellFrame().apply {
                    id = frameIds.incrementAndGet()
                    packageName = window.owner
                    width = window.width
                    height = window.height
                    nodes = root.readControlNodes()
                },
            )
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
                        continuation.resumeWithException(AccessibilityCaptureException(errorCode))
                    }
                },
            )
        }

    internal companion object {
        private val connected = MutableStateFlow<ScreenCaptureAccessibilityService?>(null)
        val service = connected.asStateFlow()
    }
}

internal data class ControlWindow(
    val id: Int,
    val owner: String,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val bounds: Rect,
    val occluders: List<Rect>,
)

internal data class ControlTree(
    val window: ControlWindow,
    val frame: ShellFrame,
)

internal class AccessibilityCaptureException(
    val code: Int,
) : IllegalStateException("无障碍截图失败，系统错误 $code")

internal const val REDACTED_ID = "〔号码已隐藏〕"
private val privateNumber = Regex("""(?<!\p{Nd})(?:\p{Nd}[ -]?){14,18}[\p{Nd}Xx](?!\p{Nd})""")

internal fun AccessibilityNodeInfo.readControlNodes() =
    readMainScreenNodes().onEach { node ->
        node.text = node.text?.replace(privateNumber, REDACTED_ID)
        node.contentDescription = node.contentDescription?.replace(privateNumber, REDACTED_ID)
        node.hintText = node.hintText?.replace(privateNumber, REDACTED_ID)
    }
