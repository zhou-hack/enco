package xyz.her3.enco.device.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import xyz.her3.enco.BuildConfig
import xyz.her3.enco.core.agent.GmailAction
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.device.MAX_MAIN_SCREEN_NODE_DEPTH
import xyz.her3.enco.device.containsEncoWindow
import xyz.her3.enco.device.exposesTextEditor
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
                            } == IEncoShellService.TEXT_INPUT_SUCCEEDED
                        pasted && isGmailActive(automation) && injectKey(automation, KeyEvent.KEYCODE_ENTER)
                    }
                }
            }
        } ?: false
    }

    @Suppress("DEPRECATION")
    private fun <T> useGmail(action: (UiAutomation, AccessibilityNodeInfo) -> T): T? =
        useAutomation(null) { automation ->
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
            val root = awaitRoot(automation) ?: return@useAutomation null
            try {
                if (root.packageName?.toString() == SETTINGS_PACKAGE) action(root) else null
            } finally {
                root.recycle()
            }
        }

    fun capture(): ScreenFrame? {
        target = null
        return useAutomation(null, keepForAction = true) { automation ->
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
        return useAutomation(null, keepForAction = true) { automation ->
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

    @Suppress("DEPRECATION")
    fun performNodeAction(
        id: Long,
        path: IntArray,
        action: Int,
    ): Int {
        val accessibilityAction =
            when (action) {
                IEncoShellService.NODE_ACTION_TAP -> AccessibilityNodeInfo.ACTION_CLICK
                IEncoShellService.NODE_ACTION_LONG_PRESS -> AccessibilityNodeInfo.ACTION_LONG_CLICK
                IEncoShellService.NODE_ACTION_SCROLL_FORWARD -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                IEncoShellService.NODE_ACTION_SCROLL_BACKWARD -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> return IEncoShellService.ACTION_FAILED
            }
        val expected = target
        if (id != frameId || expected?.windowPackage == null || path.size > MAX_MAIN_SCREEN_NODE_DEPTH) {
            return IEncoShellService.ACTION_TARGET_CHANGED
        }
        return useAutomation(IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE, keepForAction = true) { automation ->
            if (awaitTarget(automation) != expected) return@useAutomation IEncoShellService.ACTION_TARGET_CHANGED
            val root = awaitRoot(automation) ?: return@useAutomation IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE
            try {
                if (root.windowId != expected.windowId || root.packageName?.toString() != expected.windowPackage ||
                    root.className?.toString() != expected.windowClass
                ) {
                    return@useAutomation IEncoShellService.ACTION_TARGET_CHANGED
                }
                var result = IEncoShellService.ACTION_TARGET_CHANGED
                withNode(root, path.toList()) { node ->
                    if (!node.isVisibleToUser || !node.isEnabled) return@withNode false
                    val supported =
                        when (action) {
                            IEncoShellService.NODE_ACTION_TAP -> {
                                node.isClickable
                            }

                            IEncoShellService.NODE_ACTION_LONG_PRESS -> {
                                node.isLongClickable
                            }

                            else -> {
                                node.isScrollable &&
                                    node.actionList.any { it.id == accessibilityAction }
                            }
                        }
                    if (!supported) return@withNode false
                    val performed = node.performAction(accessibilityAction)
                    if (performed && action == IEncoShellService.NODE_ACTION_TAP && node.exposesTextEditor() &&
                        awaitTarget(automation) == expected
                    ) {
                        focusEditor(automation, node) { awaitTarget(automation) == expected }
                    }
                    if (performed) target = null
                    result =
                        if (performed) {
                            IEncoShellService.ACTION_DISPATCHED
                        } else {
                            IEncoShellService.ACTION_INJECTION_FAILED
                        }
                    performed
                }
                result
            } finally {
                root.recycle()
            }
        }
    }

    fun longPress(
        id: Long,
        x: Int,
        y: Int,
    ): Int = touch(id, x, y, x, y, swipe = false, holdMs = LONG_PRESS_MS)

    fun touch(
        id: Long,
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
        swipe: Boolean,
        holdMs: Long = 0,
    ): Int {
        require(listOf(fromX, fromY, toX, toY).all { it in 0..1000 })
        val expected = target
        target = null
        if (id != frameId || expected == null) return IEncoShellService.ACTION_TARGET_CHANGED

        return useAutomation(IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE) { automation ->
            val current = awaitTarget(automation)
            if (expected.windowPackage == null || expected != current) {
                Log.i("enco.device", "窗口复核不一致，取消触摸注入：$expected -> $current")
                return@useAutomation IEncoShellService.ACTION_TARGET_CHANGED
            }
            val startX = toScreen(fromX, expected.size.x)
            val startY = toScreen(fromY, expected.size.y)
            val endX = toScreen(toX, expected.size.x)
            val endY = toScreen(toY, expected.size.y)
            val downTime = SystemClock.uptimeMillis()
            if (!sendTouch(automation, downTime, MotionEvent.ACTION_DOWN, startX, startY)) {
                return@useAutomation IEncoShellService.ACTION_INJECTION_FAILED
            }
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
                            return@useAutomation IEncoShellService.ACTION_UNKNOWN
                        }
                    }
                }
                completed = sendTouch(automation, downTime, MotionEvent.ACTION_UP, currentX, currentY)
                if (completed) IEncoShellService.ACTION_DISPATCHED else IEncoShellService.ACTION_UNKNOWN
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

    fun backOnFrame(id: Long): Int {
        val expected = target
        target = null
        if (id != frameId || expected?.windowPackage == null) return IEncoShellService.ACTION_TARGET_CHANGED
        return useAutomation(IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE) { automation ->
            if (awaitTarget(automation) != expected) {
                IEncoShellService.ACTION_TARGET_CHANGED
            } else {
                injectKeyResult(automation, KeyEvent.KEYCODE_BACK)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun performImeAction(automation: UiAutomation): Boolean {
        windows(automation).forEach { window ->
            if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) return@forEach
            val root = window.root ?: return@forEach
            try {
                if (clickImeAction(automation, root, null)) return true
            } finally {
                root.recycle()
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun clickImeAction(
        automation: UiAutomation,
        node: AccessibilityNodeInfo,
        clickableAncestor: AccessibilityNodeInfo?,
    ): Boolean {
        val clickable = if (node.isEnabled && node.isClickable) node else clickableAncestor
        val actionLabel =
            listOf(node.text, node.contentDescription).firstNotNullOfOrNull { label ->
                label?.toString()?.trim()?.takeIf { value -> IME_ACTION_LABELS.any { it.equals(value, ignoreCase = true) } }
            }
        if (clickable != null && clickable.isVisibleToUser && actionLabel != null) {
            val bounds = Rect()
            clickable.getBoundsInScreen(bounds)
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val downTime = SystemClock.uptimeMillis()
            Log.i("enco.device", "输入法动作按钮：$actionLabel，区域=$bounds")
            if (!sendTouch(automation, downTime, MotionEvent.ACTION_DOWN, x, y)) return false
            SystemClock.sleep(50)
            val completed = sendTouch(automation, downTime, MotionEvent.ACTION_UP, x, y)
            if (!completed) sendTouch(automation, downTime, MotionEvent.ACTION_CANCEL, x, y)
            return completed
        }
        repeat(node.childCount) { index ->
            val child = node.getChild(index) ?: return@repeat
            try {
                if (clickImeAction(automation, child, clickable)) return true
            } finally {
                child.recycle()
            }
        }
        return false
    }

    private fun injectKey(
        automation: UiAutomation,
        key: Int,
    ): Boolean = injectKeyResult(automation, key) == IEncoShellService.ACTION_DISPATCHED

    private fun injectKeyResult(
        automation: UiAutomation,
        key: Int,
    ): Int {
        val time = SystemClock.uptimeMillis()
        val down =
            KeyEvent(time, time, KeyEvent.ACTION_DOWN, key, 0).apply {
                source = InputDevice.SOURCE_KEYBOARD
                targetDisplay(displayId)
            }
        val pressed = automation.injectInputEvent(down, true)
        val up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP).apply { targetDisplay(displayId) }
        val released = automation.injectInputEvent(up, true)
        return when {
            !pressed -> IEncoShellService.ACTION_INJECTION_FAILED
            released -> IEncoShellService.ACTION_DISPATCHED
            else -> IEncoShellService.ACTION_UNKNOWN
        }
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
                pasteFromClipboard(automation, text, editable) { awaitTarget(automation) == expected } ==
                    IEncoShellService.TEXT_INPUT_SUCCEEDED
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
        allowUnpreserved: Boolean = true,
    ): Int {
        if (text.length !in 1..500 || text.any { it.isISOControl() && it != '\n' }) {
            return IEncoShellService.TEXT_INPUT_FAILED
        }
        val expected = target
        target = null
        if (id != frameId || expected?.windowPackage == null || path.size > MAX_MAIN_SCREEN_NODE_DEPTH) {
            Log.w("enco.device", "输入复核失败：帧或路径已失效")
            return IEncoShellService.TEXT_INPUT_TARGET_CHANGED
        }
        return useAutomation(IEncoShellService.TEXT_INPUT_AUTOMATION_UNAVAILABLE) { automation ->
            if (awaitTarget(automation) != expected) {
                Log.w("enco.device", "输入复核失败：目标窗口已变化")
                return@useAutomation IEncoShellService.TEXT_INPUT_TARGET_CHANGED
            }
            val root = awaitRoot(automation) ?: return@useAutomation IEncoShellService.TEXT_INPUT_AUTOMATION_UNAVAILABLE
            try {
                if (root.windowId != expected.windowId || root.packageName?.toString() != expected.windowPackage ||
                    root.className?.toString() != expected.windowClass
                ) {
                    return@useAutomation IEncoShellService.TEXT_INPUT_TARGET_CHANGED
                }
                var result = IEncoShellService.TEXT_INPUT_TARGET_CHANGED
                withNode(root, path.toList()) { node ->
                    if (!node.isVisibleToUser || !node.isEnabled || !node.exposesTextEditor() || node.isPassword) {
                        Log.w("enco.device", "输入复核失败：目标不是可见可写编辑框")
                        return@withNode false
                    }
                    if (!focusEditor(automation, node, { awaitTarget(automation) == expected })) {
                        // WebView 可能把输入焦点保留在容器上，后续只允许目标节点粘贴，不向其他控件发粘贴键。
                        Log.w("enco.device", "编辑框焦点未确认，改用目标节点粘贴")
                    }
                    val pasted =
                        pasteFromClipboard(
                            automation,
                            text,
                            node,
                            replaceExisting = true,
                            displayId = displayId,
                            allowUnpreserved = allowUnpreserved,
                        ) {
                            awaitTarget(automation) == expected
                        }
                    if (pasted != IEncoShellService.TEXT_INPUT_SUCCEEDED) {
                        result = pasted
                        return@withNode false
                    }
                    if (!submit) {
                        result = IEncoShellService.TEXT_INPUT_SUCCEEDED
                        return@withNode true
                    }
                    if (awaitTarget(automation) != expected || !node.refresh() ||
                        node.isPassword || node.text?.toString() != text
                    ) {
                        result = IEncoShellService.TEXT_INPUT_UNKNOWN
                        return@withNode false
                    }
                    val focusConfirmed = node.isFocused
                    val imeVisible = windows(automation).any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    val semanticSubmit =
                        (!focusConfirmed || !imeVisible) &&
                            node.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER) &&
                            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    val imeSubmit = !semanticSubmit && focusConfirmed && performImeAction(automation)
                    val channel =
                        when {
                            imeSubmit -> "输入法按钮"
                            semanticSubmit -> "编辑器动作"
                            !focusConfirmed -> "焦点未确认"
                            imeVisible -> "输入法无提交按钮"
                            else -> "Enter 键"
                        }
                    Log.i("enco.device", "通用提交通道：$channel")
                    val submitted =
                        when {
                            imeSubmit || semanticSubmit -> true
                            !focusConfirmed || imeVisible -> false
                            else -> injectKey(automation, KeyEvent.KEYCODE_ENTER)
                        }
                    result =
                        if (submitted) {
                            IEncoShellService.TEXT_INPUT_SUCCEEDED
                        } else {
                            IEncoShellService.TEXT_INPUT_UNKNOWN
                        }
                    submitted
                }
                result
            } finally {
                root.recycle()
            }
        }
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
        val expectedPackage = launchedPackage ?: return null
        val available = windows(automation)
        var selected: AccessibilityNodeInfo? = null
        var selectedRank = -1
        var selectedLayer = Int.MIN_VALUE
        available.forEach { window ->
            val root = window.root ?: return@forEach
            if (root.packageName?.toString() != expectedPackage) {
                root.recycle()
                return@forEach
            }
            val rank =
                when {
                    window.isActive -> 3
                    window.isFocused -> 2
                    else -> 1
                }
            if (selected == null || rank > selectedRank || (rank == selectedRank && window.layer >= selectedLayer)) {
                selected?.recycle()
                selected = root
                selectedRank = rank
                selectedLayer = window.layer
            } else {
                root.recycle()
            }
        }
        if (available.size > 1 && selected != null) {
            Log.d("enco.device", "虚拟屏 ${available.size} 个窗口，选择 rank=$selectedRank layer=$selectedLayer")
        }
        return selected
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
            } catch (error: InvocationTargetException) {
                val cause = error.targetException
                if (cause !is IllegalStateException || cause.message?.contains("already registered") != true) throw error
                // 另一个 UiAutomation 客户端释放连接后，系统才允许注册。
                if (attempt < AUTOMATION_CONNECT_ATTEMPTS - 1) SystemClock.sleep(AUTOMATION_CONNECT_RETRY_MS)
                return@repeat
            }
            try {
                val info = automation.serviceInfo
                info.flags =
                    info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                automation.serviceInfo = info
                return automation
            } catch (error: Exception) {
                disconnectAutomation(automation)
                throw error
            }
        }
        Log.w("enco.device", "UiAutomation 正被占用，暂时无法读取或操作主屏")
        return null
    }

    private fun <T> useAutomation(
        unavailable: T,
        keepForAction: Boolean = false,
        action: (UiAutomation) -> T,
    ): T {
        try {
            val automation = retainedAutomation ?: connectAutomation() ?: return unavailable
            retainedAutomation = automation
            return action(automation)
        } catch (error: Exception) {
            releaseAutomation()
            Log.w("enco.device", "主屏操作失败", error)
            throw IllegalStateException("主屏操作失败", error)
        } finally {
            // 澎湃 OS 在重新连接时会重分配窗口 ID，读帧与动作复核需要共用连接。
            if (virtualScreen == null && (!keepForAction || target == null)) releaseAutomation()
        }
    }

    fun expireFrame(id: Long) {
        if (id == frameId && target != null) releaseAutomation()
    }

    private fun releaseAutomation() {
        target = null
        retainedAutomation?.let(::disconnectAutomation)
        retainedAutomation = null
    }

    fun close() {
        releaseAutomation()
        virtualScreen?.close()
    }

    private fun disconnectAutomation(automation: UiAutomation) {
        try {
            UiAutomation::class.java.getMethod("destroy").invoke(automation)
        } catch (error: ReflectiveOperationException) {
            Log.w("enco.device", "释放 UiAutomation 失败", error)
        }
    }

    private fun focusEditor(
        automation: UiAutomation,
        node: AccessibilityNodeInfo,
        targetUnchanged: () -> Boolean,
    ): Boolean {
        if (node.refresh() && node.isFocused) return true
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (node.refresh() && node.isFocused) return true
        if (node.isClickable) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            SystemClock.sleep(100)
            if (node.refresh() && node.isFocused) return true
        }

        // WebView 编辑器可能忽略语义焦点，中心和文字起始区也可能需要连续两次真实触摸。
        repeat(2) { attempt ->
            if (!targetUnchanged()) return false
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.isEmpty) return false
            val x = if (attempt == 0) bounds.exactCenterX() else bounds.left + bounds.width() / 8f
            val y = bounds.exactCenterY()
            val downTime = SystemClock.uptimeMillis()
            if (!sendTouch(automation, downTime, MotionEvent.ACTION_DOWN, x, y)) return false
            SystemClock.sleep(50)
            val completed = sendTouch(automation, downTime, MotionEvent.ACTION_UP, x, y)
            if (!completed) {
                sendTouch(automation, downTime, MotionEvent.ACTION_CANCEL, x, y)
                return false
            }
            SystemClock.sleep(150)
            val focused = node.refresh() && node.isFocused
            Log.i("enco.device", "编辑框触摸聚焦：尝试=${attempt + 1}，区域=$bounds，结果=$focused")
            if (focused) return true
        }
        return false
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
        val IME_ACTION_LABELS =
            setOf("搜索", "搜尋", "发送", "發送", "前往", "提交", "送出", "Go", "Search", "Send", "Submit")
        val ALLOWED_KEYS = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_ENTER)
    }
}
