package xyz.her3.enco.device.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Point
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import xyz.her3.enco.BuildConfig
import xyz.her3.enco.core.agent.GmailAction
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.device.MAX_MAIN_SCREEN_NODE_DEPTH
import xyz.her3.enco.device.containsEncoWindow
import xyz.her3.enco.device.readMainScreenNodes
import xyz.her3.enco.device.toMainScreenPreview
import java.lang.reflect.InvocationTargetException
import kotlin.math.abs

internal class MainScreenAutomation(
    private val virtualScreen: ShellVirtualDisplay? = null,
) {
    private val displayId = virtualScreen?.display?.displayId ?: Display.DEFAULT_DISPLAY
    private var launchedPackage: String? = null
    private var retainedAutomation: UiAutomation? = null
    private var gmailReader: GmailScreenReader? = null

    fun observeGmail(): String? =
        useGmail { _, root ->
            val reader = GmailScreenReader(root, ++frameId)
            gmailReader = reader
            encoJson.encodeToString(reader.screen)
        }

    @Suppress("DEPRECATION")
    fun actInGmail(
        id: Long,
        control: Int,
        query: String?,
    ): Boolean {
        val previous = gmailReader
        gmailReader = null
        if (id != frameId || previous == null) return false
        val entry = previous.entry(control) ?: return false
        if ((query != null) != (entry.action == GmailAction.SEARCH) ||
            (query != null && (query.isBlank() || query.length > 160 || query.any(Char::isISOControl)))
        ) {
            return false
        }
        return useGmail { automation, root ->
            if (GmailScreenReader(root, id).entry(control) != entry) return@useGmail false
            withNode(root, entry.path) { node ->
                when (entry.action) {
                    GmailAction.TAP, GmailAction.BACK, GmailAction.OPEN_MESSAGE -> {
                        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }

                    GmailAction.SCROLL_FORWARD -> {
                        node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    }

                    GmailAction.SCROLL_BACKWARD -> {
                        node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    }

                    GmailAction.SEARCH -> {
                        val pasted =
                            pasteFromClipboard(automation, checkNotNull(query), node, replaceExisting = true) {
                                isGmailActive(automation)
                            }
                        pasted && isGmailActive(automation) && injectKey(automation, KeyEvent.KEYCODE_ENTER)
                    }
                }
            }
        } ?: false
    }

    @Suppress("DEPRECATION")
    private fun <T> useGmail(action: (UiAutomation, AccessibilityNodeInfo) -> T): T? =
        useAutomation(null) { automation ->
            val info = automation.serviceInfo
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            automation.serviceInfo = info
            val root = awaitRoot(automation) ?: return@useAutomation null
            try {
                if (root.packageName?.toString() == GmailScreenReader.PACKAGE) action(automation, root) else null
            } finally {
                root.recycle()
            }
        }

    @Suppress("DEPRECATION")
    private fun isGmailActive(automation: UiAutomation): Boolean {
        val root = awaitRoot(automation) ?: return false
        return try {
            root.packageName?.toString() == GmailScreenReader.PACKAGE
        } finally {
            root.recycle()
        }
    }

    private data class Target(
        val size: Point,
        val rotation: Int,
        val windowPackage: String?,
        val windowClass: String?,
        val windowId: Int?,
    )

    private var frameId = 0L
    private var target: Target? = null
    private var settingsId = 0L
    private var settingsEntries: List<SettingsTree.Entry> = emptyList()

    fun observeSettings(): SettingsFrame? {
        settingsEntries = emptyList()
        return useSettingsRoot { root ->
            val tree = SettingsTree(root)
            if (!tree.blocked) settingsEntries = tree.entries
            SettingsFrame().apply {
                id = ++settingsId
                requiresTakeover = tree.blocked
                elements =
                    settingsEntries
                        .mapIndexed { index, entry ->
                            SettingsElement().apply {
                                this.id = index + 1
                                label = entry.label
                                canTap = entry.tap
                                canScrollForward = entry.forward
                                canScrollBackward = entry.backward
                            }
                        }.toTypedArray()
            }
        }
    }

    fun performSettingsAction(
        id: Long,
        element: Int,
        command: Int,
    ): Boolean {
        if (id != settingsId) return false
        val expected = settingsEntries
        settingsEntries = emptyList()
        val entry = expected.getOrNull(element - 1) ?: return false
        return useSettingsRoot { root ->
            val current = SettingsTree(root)
            current.entries == expected && current.perform(entry, command)
        } ?: false
    }

    @Suppress("DEPRECATION")
    private fun <T> useSettingsRoot(action: (AccessibilityNodeInfo) -> T): T? =
        useAutomation(null) { automation ->
            val info = automation.serviceInfo
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            automation.serviceInfo = info
            val root = awaitRoot(automation) ?: return@useAutomation null
            try {
                if (root.packageName?.toString() == SETTINGS_PACKAGE) action(root) else null
            } finally {
                root.recycle()
            }
        }

    fun capture(): ScreenFrame? {
        target = null
        return useAutomation(null) { automation ->
            val snapshot = captureSnapshot(automation, includeNodes = false) ?: return@useAutomation null
            ScreenFrame().apply {
                id = ++frameId
                image = snapshot.image
                packageName = snapshot.target.windowPackage
            }
        }
    }

    fun observe(): ShellFrame? {
        target = null
        return useAutomation(null) { automation ->
            val snapshot = captureSnapshot(automation, includeNodes = true) ?: return@useAutomation null
            ShellFrame().apply {
                id = ++frameId
                image = snapshot.image
                packageName = snapshot.target.windowPackage
                width = snapshot.target.size.x
                height = snapshot.target.size.y
                rotation = snapshot.target.rotation
                nodes = snapshot.nodes
            }
        }
    }

    private data class Snapshot(
        val target: Target,
        val image: Bitmap,
        val nodes: Array<ShellNode>,
    )

    private fun captureSnapshot(
        automation: UiAutomation,
        includeNodes: Boolean,
    ): Snapshot? {
        val info = automation.serviceInfo
        info.flags =
            info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = info
        val current = awaitTarget(automation)
        if (current.windowPackage == null || current.windowPackage == BuildConfig.APPLICATION_ID ||
            windows(automation).containsEncoWindow()
        ) {
            if (virtualScreen != null) Log.w("enco.device", "虚拟屏 $displayId 暂无可观察的目标窗口")
            return null
        }
        val nodes = if (includeNodes) readActiveWindow(automation, current) ?: return null else emptyArray()
        val bitmap = takeScreenshotWithRetry(automation)
        if (bitmap == null) {
            if (virtualScreen != null) Log.w("enco.device", "虚拟屏 $displayId 暂无图像帧")
            return null
        }
        try {
            val after = awaitTarget(automation)
            val screenshotRatio = bitmap.width.toFloat() / bitmap.height
            val displayRatio = current.size.x.toFloat() / current.size.y
            if (current != after || abs(screenshotRatio - displayRatio) >= 0.01f || windows(automation).containsEncoWindow()) {
                bitmap.recycle()
                return null
            }
        } catch (error: Exception) {
            bitmap.recycle()
            throw error
        }
        val preview = bitmap.toMainScreenPreview()
        target = current
        return Snapshot(current, preview, nodes)
    }

    private fun takeScreenshotWithRetry(automation: UiAutomation): Bitmap? {
        // 页面切换期间系统可能暂时返回空截图，给合成器几次补齐帧的机会。
        repeat(SCREENSHOT_ATTEMPTS) { attempt ->
            val image = if (virtualScreen == null) automation.takeScreenshot() else virtualScreen.screenshot()
            if (image != null) return image
            if (attempt < SCREENSHOT_ATTEMPTS - 1) SystemClock.sleep(SCREENSHOT_RETRY_MS)
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun readActiveWindow(
        automation: UiAutomation,
        expected: Target,
    ): Array<ShellNode>? {
        val root = awaitRoot(automation) ?: return null
        try {
            if (root.windowId != expected.windowId ||
                root.packageName?.toString() != expected.windowPackage ||
                root.className?.toString() != expected.windowClass
            ) {
                return null
            }
            return root.readMainScreenNodes()
        } finally {
            root.recycle()
        }
    }

    fun longPress(
        id: Long,
        x: Int,
        y: Int,
    ): Boolean = touch(id, x, y, x, y, swipe = false, holdMs = LONG_PRESS_MS)

    fun touch(
        id: Long,
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
        swipe: Boolean,
        holdMs: Long = 0,
    ): Boolean {
        require(listOf(fromX, fromY, toX, toY).all { it in 0..1000 })
        val expected = target
        target = null
        if (id != frameId || expected == null) return false

        return useAutomation(false) { automation ->
            val current = awaitTarget(automation)
            if (expected.windowPackage == null || expected != current) {
                Log.i("enco.device", "主屏窗口已变化，取消触摸注入")
                return@useAutomation false
            }
            val startX = toScreen(fromX, expected.size.x)
            val startY = toScreen(fromY, expected.size.y)
            val endX = toScreen(toX, expected.size.x)
            val endY = toScreen(toY, expected.size.y)
            val downTime = SystemClock.uptimeMillis()
            if (!sendTouch(automation, downTime, MotionEvent.ACTION_DOWN, startX, startY)) return@useAutomation false
            if (holdMs > 0) SystemClock.sleep(holdMs)

            var completed = false
            var currentX = startX
            var currentY = startY
            try {
                if (swipe) {
                    repeat(SWIPE_STEPS) { step ->
                        val fraction = (step + 1f) / SWIPE_STEPS
                        currentX = startX + (endX - startX) * fraction
                        currentY = startY + (endY - startY) * fraction
                        SystemClock.sleep(SWIPE_STEP_MS)
                        if (!sendTouch(automation, downTime, MotionEvent.ACTION_MOVE, currentX, currentY)) {
                            return@useAutomation false
                        }
                    }
                }
                completed = sendTouch(automation, downTime, MotionEvent.ACTION_UP, currentX, currentY)
                completed
            } finally {
                if (!completed) sendTouch(automation, downTime, MotionEvent.ACTION_CANCEL, currentX, currentY)
            }
        }
    }

    fun pressKey(key: Int): Boolean {
        if (key !in ALLOWED_KEYS) return false
        return useAutomation(false) { automation ->
            target = null
            injectKey(automation, key)
        }
    }

    fun backOnFrame(id: Long): Boolean {
        val expected = target
        target = null
        if (id != frameId || expected?.windowPackage == null) return false
        return useAutomation(false) { automation ->
            awaitTarget(automation) == expected && injectKey(automation, KeyEvent.KEYCODE_BACK)
        }
    }

    private fun injectKey(
        automation: UiAutomation,
        key: Int,
    ): Boolean {
        val time = SystemClock.uptimeMillis()
        val down =
            KeyEvent(time, time, KeyEvent.ACTION_DOWN, key, 0).apply {
                source = InputDevice.SOURCE_KEYBOARD
                targetDisplay(displayId)
            }
        val pressed = automation.injectInputEvent(down, true)
        val up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP).apply { targetDisplay(displayId) }
        return automation.injectInputEvent(up, true) && pressed
    }

    @Suppress("DEPRECATION")
    fun pasteWeChatText(
        id: Long,
        text: String,
    ): Boolean {
        if (text.length !in 1..500 || text.any { it.isISOControl() && it != '\n' }) return false
        val expected = target
        target = null
        if (id != frameId || expected?.windowPackage != "com.tencent.mm") return false
        return useAutomation(false) { automation ->
            if (awaitTarget(automation) != expected) return@useAutomation false
            val root = awaitRoot(automation) ?: return@useAutomation false
            val field =
                try {
                    root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                } finally {
                    root.recycle()
                }
            try {
                if (field?.isPassword == true) return@useAutomation false
                val editable = field?.takeIf { it.packageName?.toString() == expected.windowPackage && it.isEditable }
                if (editable != null && !editable.text.isNullOrEmpty() && !editable.isShowingHintText) return@useAutomation false
                pasteFromClipboard(automation, text, editable) { awaitTarget(automation) == expected }
            } finally {
                field?.recycle()
            }
        }
    }

    fun launchPackage(packageName: String): Boolean {
        target = null
        virtualScreen?.prepareForLaunch()
        val launched = ShellAppLauncher.launchPackage(packageName, virtualScreen?.display?.displayId)
        launchedPackage = packageName.takeIf { launched }
        return launched
    }

    @Suppress("DEPRECATION")
    fun setText(
        id: Long,
        path: IntArray,
        text: String,
        submit: Boolean = false,
    ): Boolean {
        if (text.length !in 1..500 || text.any { it.isISOControl() && it != '\n' }) return false
        val expected = target
        target = null
        if (id != frameId || expected?.windowPackage == null || path.size > MAX_MAIN_SCREEN_NODE_DEPTH) return false
        return useAutomation(false) { automation ->
            if (awaitTarget(automation) != expected) return@useAutomation false
            val root = awaitRoot(automation) ?: return@useAutomation false
            try {
                if (root.windowId != expected.windowId || root.packageName?.toString() != expected.windowPackage ||
                    root.className?.toString() != expected.windowClass
                ) {
                    return@useAutomation false
                }
                withNode(root, path.toList()) { node ->
                    if (!node.isVisibleToUser || !node.isEnabled || !node.isEditable || node.isPassword || !node.isFocused) {
                        return@withNode false
                    }
                    val entered =
                        if (AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT in node.actionList) {
                            val args =
                                Bundle().apply {
                                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                                }
                            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                            awaitText(node, text)
                        } else {
                            pasteFromClipboard(automation, text, node, replaceExisting = true, displayId = displayId) {
                                awaitTarget(automation) == expected
                            }
                        }
                    entered && (
                        !submit || (
                            awaitTarget(automation) == expected && node.refresh() && node.isFocused &&
                                !node.isPassword && node.text?.toString() == text && injectKey(automation, KeyEvent.KEYCODE_ENTER)
                        )
                    )
                }
            } finally {
                root.recycle()
            }
        }
    }

    private fun awaitText(
        node: AccessibilityNodeInfo,
        expected: String,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + 600
        do {
            if (!node.refresh() || !node.isFocused || node.isPassword) return false
            if (node.text?.toString() == expected && !node.isShowingHintText) return true
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        return false
    }

    @Suppress("DEPRECATION")
    private fun withNode(
        root: AccessibilityNodeInfo,
        path: List<Int>,
        action: (AccessibilityNodeInfo) -> Boolean,
    ): Boolean {
        var node = root
        try {
            for (index in path) {
                if (index !in 0 until node.childCount) return false
                val child = node.getChild(index) ?: return false
                if (node !== root) node.recycle()
                node = child
            }
            return action(node)
        } finally {
            if (node !== root) node.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun awaitTarget(automation: UiAutomation): Target {
        val root = awaitRoot(automation)
        val windowPackage = root?.packageName?.toString()
        val windowClass = root?.className?.toString()
        val windowId = root?.windowId
        root?.recycle()

        val display =
            virtualScreen?.display ?: run {
                val displayManagerType = Class.forName("android.hardware.display.DisplayManagerGlobal")
                val manager = displayManagerType.getMethod("getInstance").invoke(null)
                displayManagerType
                    .getMethod("getRealDisplay", Int::class.javaPrimitiveType)
                    .invoke(manager, Display.DEFAULT_DISPLAY) as Display
            }
        val size = Point().also(display::getRealSize)
        return Target(size, display.rotation, windowPackage, windowClass, windowId)
    }

    private fun awaitRoot(automation: UiAutomation): AccessibilityNodeInfo? {
        // UiAutomation 刚连接时，活动窗口可能还没同步。
        val deadline = SystemClock.uptimeMillis() + 500
        var root = readRoot(automation)
        while (root == null && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(30)
            root = readRoot(automation)
        }
        return root
    }

    private fun windows(automation: UiAutomation) =
        if (virtualScreen == null) automation.windows else automation.windowsOnAllDisplays[displayId].orEmpty()

    @Suppress("DEPRECATION")
    private fun readRoot(automation: UiAutomation): AccessibilityNodeInfo? {
        if (virtualScreen == null) return automation.rootInActiveWindow
        val root = windows(automation).firstOrNull()?.root ?: return null
        if (root.packageName?.toString() == launchedPackage && launchedPackage != null) return root
        root.recycle()
        return null
    }

    private fun connectAutomation(): UiAutomation? {
        val connectionType = Class.forName("android.app.IUiAutomationConnection")
        val connectionConstructor = Class.forName("android.app.UiAutomationConnection").getConstructor()
        val automationConstructor = UiAutomation::class.java.getConstructor(Looper::class.java, connectionType)
        val connect = UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
        repeat(AUTOMATION_CONNECT_ATTEMPTS) { attempt ->
            val automation = automationConstructor.newInstance(Looper.getMainLooper(), connectionConstructor.newInstance())
            try {
                connect.invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                return automation
            } catch (error: InvocationTargetException) {
                val cause = error.targetException
                if (cause !is IllegalStateException || cause.message?.contains("already registered") != true) throw error
                // 另一个 UiAutomation 客户端释放连接后，系统才允许注册。
                if (attempt < AUTOMATION_CONNECT_ATTEMPTS - 1) SystemClock.sleep(AUTOMATION_CONNECT_RETRY_MS)
            }
        }
        Log.w("enco.device", "UiAutomation 正被占用，暂时无法读取或操作主屏")
        return null
    }

    private fun <T> useAutomation(
        unavailable: T,
        action: (UiAutomation) -> T,
    ): T {
        try {
            val automation = retainedAutomation ?: connectAutomation() ?: return unavailable
            if (virtualScreen != null) retainedAutomation = automation
            try {
                return action(automation)
            } finally {
                if (virtualScreen == null) disconnectAutomation(automation)
            }
        } catch (error: Exception) {
            retainedAutomation?.let(::disconnectAutomation)
            retainedAutomation = null
            Log.w("enco.device", "主屏操作失败", error)
            throw IllegalStateException("主屏操作失败", error)
        }
    }

    fun close() {
        retainedAutomation?.let(::disconnectAutomation)
        retainedAutomation = null
        virtualScreen?.close()
    }

    private fun disconnectAutomation(automation: UiAutomation) {
        try {
            UiAutomation::class.java.getMethod("destroy").invoke(automation)
        } catch (error: ReflectiveOperationException) {
            Log.w("enco.device", "释放 UiAutomation 失败", error)
        }
    }

    private fun sendTouch(
        automation: UiAutomation,
        downTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ): Boolean {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            event.targetDisplay(displayId)
            return automation.injectInputEvent(event, true)
        } finally {
            event.recycle()
        }
    }

    private fun toScreen(
        value: Int,
        size: Int,
    ): Float = value * (size - 1) / 1000f

    private companion object {
        const val LONG_PRESS_MS = 600L
        const val SCREENSHOT_ATTEMPTS = 3
        const val SCREENSHOT_RETRY_MS = 160L
        const val AUTOMATION_CONNECT_ATTEMPTS = 3
        const val AUTOMATION_CONNECT_RETRY_MS = 450L
        const val SWIPE_STEPS = 12
        const val SWIPE_STEP_MS = 20L
        val ALLOWED_KEYS = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_ENTER)
    }
}
