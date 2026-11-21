package xyz.her3.enco.device.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.core.agent.AppPerformResult
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.ActionResult
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.stage.PhoneControlDevice
import xyz.her3.enco.device.stage.toObservation
import xyz.her3.enco.device.stage.toRawNode
import xyz.her3.enco.device.toMainScreenPreview
import kotlin.coroutines.resume

internal class AccessibilityDevice(
    private val service: ScreenCaptureAccessibilityService,
    private val fallback: GestureFallback?,
    private val launchPrivileged: suspend (String) -> Boolean = { false },
) : PhoneControlDevice {
    override val usesShizuku = false
    private var presented: Snapshot? = null
    private var checked: Snapshot? = null
    private var channel: String? = null

    override suspend fun launchApp(query: String): ActionResult =
        withContext(Dispatchers.Main.immediate) {
            presented = null
            checked = null
            if (!service.controlAvailable() || query == service.packageName) return@withContext ActionResult(false)
            if (isForeground(query)) return@withContext ActionResult(true)
            if (launchPrivileged(query) && awaitForeground(query, 2_000)) return@withContext ActionResult(true)
            if (!service.controlAvailable()) return@withContext ActionResult(false)
            if (isForeground(query)) return@withContext ActionResult(true)
            val intent = service.packageManager.getLaunchIntentForPackage(query) ?: return@withContext ActionResult(false)
            try {
                service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val opened = awaitForeground(query, 11_000)
                Log.i("enco.device", "启动目标应用，通道=android_intent，结果=$opened")
                ActionResult(opened)
            } catch (_: ActivityNotFoundException) {
                ActionResult(false)
            } catch (_: SecurityException) {
                ActionResult(false)
            }
        }

    private fun isForeground(packageName: String): Boolean = service.withControlWindow { _, window -> window.owner } == packageName

    private suspend fun awaitForeground(
        packageName: String,
        timeoutMs: Long,
    ): Boolean =
        withTimeoutOrNull(timeoutMs) {
            while (service.controlAvailable()) {
                if (isForeground(packageName)) return@withTimeoutOrNull true
                delay(100)
            }
            false
        } == true

    override suspend fun observeForModel(): Observation? {
        checked = null
        presented = read(includeImage = true)
        return presented?.screen
    }

    suspend fun previewLabels(): List<String>? {
        val frame = read(includeImage = false)?.screen ?: return null
        if (frame.requiresTakeover) return null
        return frame.elements.mapNotNull { it.label.takeIf(String::isNotBlank)?.take(60) }.take(50)
    }

    override suspend fun observeForAction(
        expected: Observation,
        action: Action,
    ): Observation? {
        val needsImage = action is Action.TapAt || action is Action.LongPressAt
        checked = read(includeImage = needsImage)
        return checked?.screen
    }

    override fun acceptsSnapshot(
        expected: Observation,
        current: Observation,
    ): Boolean {
        val previous = presented ?: return false
        val fresh = checked ?: return false
        return previous.screen.id == expected.id && fresh.screen.id == current.id &&
            previous.window == fresh.window && previous.screen.rawNodes == fresh.screen.rawNodes
    }

    private suspend fun read(includeImage: Boolean): Snapshot? =
        withContext(Dispatchers.IO) {
            val tree = service.readControlTree() ?: return@withContext null
            val screen = tree.frame.toObservation()
            if (screen.rawNodes.none {
                    it.visible && (it.canTap || it.canEdit || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
                }
            ) {
                return@withContext Snapshot(tree.window, screen.copy(requiresTakeover = true))
            }
            if (protected(screen)) return@withContext Snapshot(tree.window, screen.copy(requiresTakeover = true))
            if (!includeImage ||
                screen.rawNodes.any { node ->
                    listOfNotNull(node.text, node.hintText, node.contentDescription).any { REDACTED_ID in it }
                }
            ) {
                return@withContext Snapshot(tree.window, screen)
            }
            val frame =
                try {
                    PhoneTaskOverlayService.captureTaskFrame {
                        val bitmap = withTimeoutOrNull(1_500) { captureAfterInterval() } ?: return@captureTaskFrame null
                        val unchanged =
                            service.withControlWindow { _, window ->
                                window == tree.window && bitmap.width == window.width && bitmap.height == window.height
                            } == true
                        if (!unchanged) {
                            bitmap.recycle()
                            return@captureTaskFrame null
                        }
                        tree.frame.apply { image = bitmap.toMainScreenPreview() }
                    }
                } catch (error: AccessibilityCaptureException) {
                    if (error.code == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                        return@withContext Snapshot(tree.window, screen.copy(requiresTakeover = true))
                    }
                    return@withContext null
                }
            frame?.let { Snapshot(tree.window, it.toObservation()) }
        }

    private suspend fun captureAfterInterval() =
        try {
            service.capture()
        } catch (error: AccessibilityCaptureException) {
            if (error.code != AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) throw error
            delay(350)
            service.capture()
        }

    override suspend fun performDetailed(
        observation: Observation,
        action: Action,
    ): AppPerformResult {
        channel = null
        val snapshot = checked ?: return AppPerformResult.TARGET_CHANGED
        val previous = presented ?: return AppPerformResult.TARGET_CHANGED
        checked = null
        presented = null
        if (snapshot.screen.id != observation.id || previous.window != snapshot.window ||
            previous.screen.rawNodes != snapshot.screen.rawNodes
        ) {
            return AppPerformResult.TARGET_CHANGED
        }
        if ((action is Action.TapAt || action is Action.LongPressAt) && SystemClock.uptimeMillis() - previous.capturedAt > 30_000) {
            return AppPerformResult.IMAGE_CHANGED
        }
        val started = SystemClock.uptimeMillis()
        val outcome = executeChecked(snapshot, action)
        if (outcome == AppPerformResult.DISPATCHED && action !is Action.Wait) awaitQuiet(started)
        return outcome
    }

    private suspend fun executeChecked(
        snapshot: Snapshot,
        action: Action,
    ): AppPerformResult {
        val decision = AppActionGuard.decide(snapshot.screen, action, requireExternalConfirmation = true)
        if (protected(snapshot.screen) || decision != AppActionDecision.ALLOW) {
            return AppPerformResult.GUARD_REJECTED
        }
        if (action is Action.Wait) {
            delay(action.ms.toLong())
            return AppPerformResult.DISPATCHED
        }
        if (action is Action.Type) return type(snapshot, action)
        val result =
            withContext(Dispatchers.IO) {
                withVerifiedRoot(snapshot) { root ->
                    when (action) {
                        Action.Back -> {
                            channel = "accessibility_global"
                            if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) {
                                AppPerformResult.DISPATCHED
                            } else {
                                AppPerformResult.DEVICE_FAILED
                            }
                        }

                        else -> {
                            performNode(root, snapshot.screen, action)
                        }
                    }
                } ?: AppPerformResult.TARGET_CHANGED
            }
        if (result != AppPerformResult.INJECTION_FAILED) return result
        val touch = touchFor(snapshot, action) ?: return AppPerformResult.DEVICE_FAILED
        val coordinate = action is Action.TapAt || action is Action.LongPressAt
        val longPress = action is Action.LongPress || action is Action.LongPressAt
        val gesture =
            if (touch.isSwipe) {
                PhoneTaskOverlayService.withoutOverlay { gesture(snapshot, touch, longPress) }
            } else {
                var outcome = AppPerformResult.IMAGE_CHANGED
                PhoneTaskOverlayService.withTouchTarget(touch.x, touch.y, coordinate) {
                    outcome = gesture(snapshot, touch, longPress)
                    outcome == AppPerformResult.DISPATCHED
                }
                outcome
            }
        if (gesture != AppPerformResult.INJECTION_FAILED || fallback == null || coordinate) return gesture
        // 系统同步拒绝手势时才使用注入。取消回调、超时和已接受的动作都不能重放。
        channel = "privileged_injection"
        return fallback.inject(snapshot.screen, action, touch)
    }

    private fun performNode(
        root: AccessibilityNodeInfo,
        screen: Observation,
        action: Action,
    ): AppPerformResult {
        val (id, androidAction) =
            when (action) {
                is Action.Tap -> {
                    action.target to AccessibilityAction.ACTION_CLICK
                }

                is Action.LongPress -> {
                    action.target to AccessibilityAction.ACTION_LONG_CLICK
                }

                is Action.Scroll -> {
                    action.target to
                        if (action.forward) {
                            AccessibilityAction.ACTION_SCROLL_FORWARD
                        } else {
                            AccessibilityAction.ACTION_SCROLL_BACKWARD
                        }
                }

                is Action.Swipe -> {
                    val id = action.target ?: return AppPerformResult.INJECTION_FAILED
                    val direction =
                        when (action.direction) {
                            "up" -> AccessibilityAction.ACTION_SCROLL_DOWN
                            "down" -> AccessibilityAction.ACTION_SCROLL_UP
                            "left" -> AccessibilityAction.ACTION_SCROLL_RIGHT
                            "right" -> AccessibilityAction.ACTION_SCROLL_LEFT
                            else -> return AppPerformResult.DEVICE_FAILED
                        }
                    id to direction
                }

                else -> {
                    return AppPerformResult.INJECTION_FAILED
                }
            }
        val path = screen.elements.firstOrNull { it.id == id }?.nodePath ?: return AppPerformResult.TARGET_CHANGED
        return root.withNode(path) { node ->
            if (node.isEnabled && node.isVisibleToUser && androidAction in node.actionList) {
                if (node.performAction(androidAction.id)) {
                    channel = "accessibility_node"
                    return@withNode AppPerformResult.DISPATCHED
                }
                return@withNode AppPerformResult.INJECTION_FAILED
            }
            if (action is Action.Tap && clickAncestor(node, screen, path)) {
                channel = "accessibility_ancestor"
                return@withNode AppPerformResult.DISPATCHED
            }
            AppPerformResult.INJECTION_FAILED
        } ?: AppPerformResult.TARGET_CHANGED
    }

    private suspend fun type(
        snapshot: Snapshot,
        action: Action.Type,
    ): AppPerformResult =
        withContext(Dispatchers.IO) {
            val path =
                AppActionGuard.target(snapshot.screen, action)?.editPath
                    ?: return@withContext AppPerformResult.TARGET_CHANGED
            val original =
                snapshot.screen.rawNodes.firstOrNull { it.nodePath == path }
                    ?: return@withContext AppPerformResult.TARGET_CHANGED
            val fields = listOfNotNull(original.hintText, original.resourceId, original.contentDescription)
            if (action.submit && fields.none(search::containsMatchIn)) {
                return@withContext AppPerformResult.GUARD_REJECTED
            }
            val sent =
                withVerifiedRoot(snapshot) { root ->
                    root.withNode(path) { node ->
                        !node.isPassword && node.isEnabled && node.isVisibleToUser &&
                            node.performAction(
                                AccessibilityAction.ACTION_SET_TEXT.id,
                                Bundle().apply {
                                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text)
                                },
                            )
                    }
                } ?: return@withContext AppPerformResult.TARGET_CHANGED
            channel = "accessibility_text"
            if (!sent) return@withContext AppPerformResult.INJECTION_FAILED
            val verified =
                withTimeoutOrNull(1_500) {
                    while (isActive) {
                        val result =
                            service.withControlWindow { root, window ->
                                if (window.id != snapshot.window.id || window.owner != snapshot.window.owner) {
                                    return@withControlWindow AppPerformResult.DEVICE_UNKNOWN
                                }
                                root.withNode(path) { node ->
                                    if (node.isPassword || node.viewIdResourceName != original.resourceId ||
                                        node.className?.toString() != original.className ||
                                        !node.isVisibleToUser || !node.isEnabled
                                    ) {
                                        return@withNode AppPerformResult.DEVICE_UNKNOWN
                                    }
                                    if (node.text?.toString().orEmpty() != action.text) return@withNode null
                                    val enter = AccessibilityAction.ACTION_IME_ENTER
                                    val submitted =
                                        !action.submit ||
                                            (node.isFocused && enter in node.actionList && node.performAction(enter.id))
                                    if (submitted) {
                                        AppPerformResult.DISPATCHED
                                    } else {
                                        AppPerformResult.DEVICE_UNKNOWN
                                    }
                                }
                            }
                        if (result != null) return@withTimeoutOrNull result
                        delay(80)
                    }
                    AppPerformResult.DEVICE_UNKNOWN
                }
            verified ?: AppPerformResult.DEVICE_UNKNOWN
        }

    private suspend fun gesture(
        snapshot: Snapshot,
        touch: Touch,
        longPress: Boolean,
    ): AppPerformResult =
        withContext(Dispatchers.IO) {
            channel = "accessibility_gesture"
            withTimeoutOrNull(2_000) {
                suspendCancellableCoroutine { continuation ->
                    var accepted = false
                    val result =
                        withVerifiedRoot(snapshot) {
                            val window = snapshot.window
                            val x = (touch.x * window.width / 1000).coerceIn(0, window.width - 1)
                            val y = (touch.y * window.height / 1000).coerceIn(0, window.height - 1)
                            val endX = (touch.toX * window.width / 1000).coerceIn(0, window.width - 1)
                            val endY = (touch.toY * window.height / 1000).coerceIn(0, window.height - 1)
                            val covered = window.occluders.any { it.contains(x, y) || it.contains(endX, endY) }
                            if (covered || !window.bounds.contains(x, y) || !window.bounds.contains(endX, endY)) {
                                return@withVerifiedRoot AppPerformResult.TARGET_CHANGED
                            }
                            val path =
                                Path().apply {
                                    moveTo(x.toFloat(), y.toFloat())
                                    if (touch.isSwipe) lineTo(endX.toFloat(), endY.toFloat())
                                }
                            val duration =
                                when {
                                    longPress -> ViewConfiguration.getLongPressTimeout().toLong() + 100
                                    touch.isSwipe -> 280L
                                    else -> 50L
                                }
                            val gesture =
                                GestureDescription
                                    .Builder()
                                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                                    .build()
                            if (!continuation.isActive) return@withVerifiedRoot AppPerformResult.DEVICE_UNKNOWN
                            accepted =
                                service.dispatchGesture(
                                    gesture,
                                    object : AccessibilityService.GestureResultCallback() {
                                        override fun onCompleted(gestureDescription: GestureDescription) {
                                            continuation.resume(AppPerformResult.DISPATCHED)
                                        }

                                        override fun onCancelled(gestureDescription: GestureDescription) {
                                            continuation.resume(AppPerformResult.DEVICE_UNKNOWN)
                                        }
                                    },
                                    null,
                                )
                            if (accepted) null else AppPerformResult.INJECTION_FAILED
                        }
                    // null 表示回调将结束等待。窗口核对失败时明确返回未执行。
                    if (!accepted && continuation.isActive) continuation.resume(result ?: AppPerformResult.TARGET_CHANGED)
                }
            } ?: AppPerformResult.DEVICE_UNKNOWN
        }

    private fun <T> withVerifiedRoot(
        snapshot: Snapshot,
        block: (AccessibilityNodeInfo) -> T,
    ): T? =
        service.withControlWindow { root, window ->
            if (snapshot.window != window || snapshot.screen.rawNodes != root.readControlNodes().map { it.toRawNode() }) {
                null
            } else {
                block(root)
            }
        }

    private suspend fun awaitQuiet(started: Long) {
        val firstEventDeadline = started + 1_500
        val deadline = started + 2_500
        while (service.controlAvailable()) {
            val now = SystemClock.uptimeMillis()
            val lastEvent = service.lastUiEvent
            if (now >= deadline || (lastEvent >= started && now - lastEvent >= 300) ||
                (lastEvent < started && now >= firstEventDeadline)
            ) {
                return
            }
            delay(50)
        }
    }

    override fun consumeActionChannel(): String? = channel.also { channel = null }

    private data class Snapshot(
        val window: ControlWindow,
        val screen: Observation,
        val capturedAt: Long = SystemClock.uptimeMillis(),
    )

    internal data class Touch(
        val x: Int,
        val y: Int,
        val toX: Int = x,
        val toY: Int = y,
    ) {
        val isSwipe get() = x != toX || y != toY
    }

    private fun touchFor(
        snapshot: Snapshot,
        action: Action,
    ): Touch? {
        val box = AppActionGuard.target(snapshot.screen, action)?.bounds
        val x = box?.let { (it.left + it.right) / 2 } ?: 500
        val y = box?.let { (it.top + it.bottom) / 2 } ?: 500
        return when (action) {
            is Action.TapAt -> {
                Touch(action.x, action.y)
            }

            is Action.LongPressAt -> {
                Touch(action.x, action.y)
            }

            is Action.Tap, is Action.LongPress -> {
                box?.let { Touch(x, y) }
            }

            is Action.Scroll, is Action.Swipe -> {
                val direction =
                    when (action) {
                        is Action.Swipe -> action.direction
                        is Action.Scroll -> if (action.forward) "up" else "down"
                        else -> error("预期为滚动动作")
                    }
                val distance = if (action is Action.Swipe) action.distance else 500
                val dx = minOf(distance / 2, box?.let { (it.right - it.left) / 3 } ?: 250)
                val dy = minOf(distance / 2, box?.let { (it.bottom - it.top) / 3 } ?: 250)
                val left = (x - dx).coerceIn(35, 965)
                val right = (x + dx).coerceIn(35, 965)
                val top = (y - dy).coerceIn(60, 940)
                val bottom = (y + dy).coerceIn(60, 940)
                when (direction) {
                    "up" -> Touch(x, bottom, x, top)
                    "down" -> Touch(x, top, x, bottom)
                    "left" -> Touch(right, y, left, y)
                    "right" -> Touch(left, y, right, y)
                    else -> null
                }?.takeIf { it.isSwipe }
            }

            else -> {
                null
            }
        }
    }

    private fun protected(screen: Observation): Boolean {
        if (AppActionGuard.protectedScreen(screen) || screen.packageName in protectedPackages) return true
        return screen.rawNodes.any { node ->
            if (!node.visible) return@any false
            val inputLabels = listOfNotNull(node.hintText, node.resourceId, node.contentDescription)
            val settingLabels = listOfNotNull(node.text, node.contentDescription)
            (node.canEdit && inputLabels.any(credential::containsMatchIn)) ||
                (screen.packageName == "com.android.settings" && settingLabels.any(protectedSetting::containsMatchIn))
        }
    }

    private companion object {
        val protectedPackages =
            setOf(
                "com.android.permissioncontroller",
                "com.google.android.permissioncontroller",
                "com.android.packageinstaller",
                "com.google.android.packageinstaller",
                "com.miui.securitycenter",
            )
        val credential =
            Regex("密码|密碼|验证码|驗證碼|password|passcode|passkey|verification.?code|\\botp\\b|\\bcvv\\b", RegexOption.IGNORE_CASE)
        val search = Regex("搜索|搜尋|搜寻|查找|search|query", RegexOption.IGNORE_CASE)
        val protectedSetting =
            Regex(
                "无障碍|無障礙|開發人員選項|开发者选项|无线调试|無線偵錯|设备管理|權限|权限|密码|密碼|指纹|指紋|" +
                    "accessibility|developer options|wireless debugging|permission|password|fingerprint",
                RegexOption.IGNORE_CASE,
            )
    }
}

internal fun interface GestureFallback {
    suspend fun inject(
        screen: Observation,
        action: Action,
        touch: AccessibilityDevice.Touch,
    ): AppPerformResult
}

@Suppress("DEPRECATION")
private fun <T> AccessibilityNodeInfo.withNode(
    path: List<Int>,
    block: (AccessibilityNodeInfo) -> T,
): T? {
    var node = this
    try {
        for (index in path) {
            val next = node.getChild(index) ?: return null
            if (node !== this) node.recycle()
            node = next
        }
        return block(node)
    } finally {
        if (node !== this) node.recycle()
    }
}

@Suppress("DEPRECATION")
private fun clickAncestor(
    node: AccessibilityNodeInfo,
    screen: Observation,
    path: List<Int>,
): Boolean {
    val target = Rect().also(node::getBoundsInScreen)
    var candidate = node.parent
    try {
        repeat(minOf(path.size, 4)) { depth ->
            val parent = candidate ?: return false
            val bounds = Rect().also(parent::getBoundsInScreen)
            if (parent.isVisibleToUser && parent.isEnabled && AccessibilityAction.ACTION_CLICK in parent.actionList &&
                bounds.contains(target.centerX(), target.centerY())
            ) {
                val parentPath = path.dropLast(depth + 1)
                val element = screen.elements.firstOrNull { it.nodePath == parentPath && it.canTap } ?: return false
                val decision = AppActionGuard.decide(screen, Action.Tap(element.id), requireExternalConfirmation = true)
                return decision == AppActionDecision.ALLOW && parent.performAction(AccessibilityAction.ACTION_CLICK.id)
            }
            candidate = parent.parent
            parent.recycle()
        }
        return false
    } finally {
        candidate?.recycle()
    }
}
