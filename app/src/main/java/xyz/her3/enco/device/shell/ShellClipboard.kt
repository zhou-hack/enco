package xyz.her3.enco.device.shell

import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipDescription
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.UUID

@Suppress("DEPRECATION")
internal fun pasteFromClipboard(
    automation: UiAutomation,
    text: String,
    field: AccessibilityNodeInfo?,
    replaceExisting: Boolean = false,
    displayId: Int = Display.DEFAULT_DISPLAY,
    allowUnpreserved: Boolean = true,
    targetUnchanged: () -> Boolean,
): Int {
    fun rejected(
        reason: String,
        unsafe: Boolean = false,
    ): Int {
        Log.w("enco.device", "通用输入取消：$reason")
        return if (unsafe) IEncoShellService.TEXT_INPUT_CLIPBOARD_UNSAFE else IEncoShellService.TEXT_INPUT_FAILED
    }
    val clipboard = ShellClipboard()
    val previousDescription = clipboard.description()
    val hasPreviousClip = clipboard.hasClip()
    val previous = clipboard.read()
    val preservationIssue =
        when {
            previousDescription == null && hasPreviousClip -> "无法读取原剪贴板描述"
            previousDescription != null && !previousDescription.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) -> "原剪贴板不是纯文本"
            previousDescription != null && previous == null -> "无法读取原剪贴板正文"
            previous != null && (0 until previous.itemCount).any { previous.getItemAt(it).uri != null } -> "原剪贴板包含 URI"
            else -> null
        }
    if (preservationIssue != null && !allowUnpreserved) return rejected(preservationIssue, unsafe = true)
    val preservable = preservationIssue == null
    if (!preservable) Log.w("enco.device", "按默认策略覆盖剪贴板；原内容无法保全")
    val token = UUID.randomUUID().toString()
    val clip =
        ClipData.newPlainText("enco", text).apply {
            description.extras =
                PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                    putString("xyz.her3.enco.clipboard_token", token)
                }
        }

    fun ownsClipboard() = clipboard.description()?.extras?.getString("xyz.her3.enco.clipboard_token") == token
    return try {
        clipboard.write(clip)
        // 给前台编辑器留出处理焦点与剪贴板更新的时间。
        SystemClock.sleep(250)
        if (!ownsClipboard()) {
            Log.w("enco.device", "临时剪贴板已被替换，取消粘贴")
            return IEncoShellService.TEXT_INPUT_FAILED
        }
        if (!targetUnchanged()) {
            Log.w("enco.device", "粘贴前目标窗口已变化")
            return IEncoShellService.TEXT_INPUT_TARGET_CHANGED
        }
        if (field != null && (
                !field.refresh() || field.isPassword ||
                    (!replaceExisting && !field.text.isNullOrEmpty() && !field.isShowingHintText)
            )
        ) {
            return IEncoShellService.TEXT_INPUT_FAILED
        }
        if (replaceExisting && field != null && !field.text.isNullOrEmpty() && !field.isShowingHintText &&
            field.text?.toString() != field.hintText?.toString()
        ) {
            val selection =
                android.os.Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, field.text.length)
                }
            if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)) {
                Log.w("enco.device", "通用输入取消：无法选中编辑框旧内容")
                return IEncoShellService.TEXT_INPUT_FAILED
            }
        }
        val focusConfirmed = field == null || (field.refresh() && field.isFocused)
        val keyApplied = focusConfirmed && injectPasteKey(automation, displayId)
        var nodeApplied =
            if (!keyApplied && field?.actionList?.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE) == true) {
                field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } else {
                false
            }
        val applied = keyApplied || nodeApplied
        var contextApplied = false
        Log.i(
            "enco.device",
            "通用输入通道：${if (keyApplied) {
                "粘贴键"
            } else if (nodeApplied) {
                "节点粘贴"
            } else {
                "失败"
            }}",
        )
        SystemClock.sleep(700)
        if (field != null && field.refresh()) {
            var exact = field.text?.toString() == text
            if (!exact && keyApplied && (field.text.isNullOrEmpty() || field.isShowingHintText) &&
                field.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE) && targetUnchanged()
            ) {
                nodeApplied = field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                SystemClock.sleep(700)
                exact = field.refresh() && field.text?.toString() == text
            }
            if (!exact && (field.text.isNullOrEmpty() || field.isShowingHintText) && targetUnchanged() && ownsClipboard()) {
                contextApplied = pasteThroughContextMenu(automation, field, displayId, targetUnchanged)
                if (contextApplied) {
                    SystemClock.sleep(700)
                    exact = field.refresh() && field.text?.toString() == text
                }
            }
            Log.i("enco.device", "通用输入复核：粘贴键=$keyApplied，节点=$nodeApplied，上下文=$contextApplied，核对=$exact")
            if (!exact) Log.w("enco.device", "粘贴后输入框内容未能核对")
            when {
                exact -> IEncoShellService.TEXT_INPUT_SUCCEEDED
                applied || contextApplied -> IEncoShellService.TEXT_INPUT_UNKNOWN
                else -> IEncoShellService.TEXT_INPUT_INJECTION_FAILED
            }
        } else {
            if (applied) {
                Log.w("enco.device", "粘贴已派发，但输入框无法刷新核对")
                IEncoShellService.TEXT_INPUT_UNKNOWN
            } else {
                IEncoShellService.TEXT_INPUT_INJECTION_FAILED
            }
        }
    } finally {
        if (ownsClipboard()) {
            if (preservable) {
                clipboard.write(previous)
            } else {
                clipboard.write(null)
                Log.w("enco.device", "原剪贴板无法恢复，已清除本次临时内容")
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun pasteThroughContextMenu(
    automation: UiAutomation,
    field: AccessibilityNodeInfo,
    displayId: Int,
    targetUnchanged: () -> Boolean,
): Boolean {
    if (!targetUnchanged()) return false
    val bounds = Rect()
    field.getBoundsInScreen(bounds)
    val x = bounds.exactCenterX()
    val y = bounds.exactCenterY()
    val downTime = SystemClock.uptimeMillis()
    if (!injectTouch(automation, displayId, downTime, MotionEvent.ACTION_DOWN, x, y)) return false
    SystemClock.sleep(600)
    if (!injectTouch(automation, displayId, downTime, MotionEvent.ACTION_UP, x, y)) {
        injectTouch(automation, displayId, downTime, MotionEvent.ACTION_CANCEL, x, y)
        return false
    }
    SystemClock.sleep(300)
    val windows = if (displayId == Display.DEFAULT_DISPLAY) automation.windows else automation.windowsOnAllDisplays[displayId].orEmpty()
    windows.forEach { window ->
        val root = window.root ?: return@forEach
        try {
            if (clickContextPaste(automation, displayId, root, null)) return true
        } finally {
            root.recycle()
        }
    }
    return false
}

@Suppress("DEPRECATION")
private fun clickContextPaste(
    automation: UiAutomation,
    displayId: Int,
    node: AccessibilityNodeInfo,
    clickableAncestor: AccessibilityNodeInfo?,
): Boolean {
    val clickable = if (node.isEnabled && node.isClickable) node else clickableAncestor
    val isPaste =
        listOf(node.text, node.contentDescription).any { label ->
            val value = label?.toString()?.trim()
            CONTEXT_PASTE_LABELS.any { it.equals(value, ignoreCase = true) }
        }
    if (clickable != null && clickable.isVisibleToUser && isPaste) {
        val bounds = Rect()
        clickable.getBoundsInScreen(bounds)
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        val downTime = SystemClock.uptimeMillis()
        Log.i("enco.device", "上下文粘贴区域=$bounds")
        if (!injectTouch(automation, displayId, downTime, MotionEvent.ACTION_DOWN, x, y)) return false
        SystemClock.sleep(50)
        val completed = injectTouch(automation, displayId, downTime, MotionEvent.ACTION_UP, x, y)
        if (!completed) injectTouch(automation, displayId, downTime, MotionEvent.ACTION_CANCEL, x, y)
        return completed
    }
    repeat(node.childCount) { index ->
        val child = node.getChild(index) ?: return@repeat
        try {
            if (clickContextPaste(automation, displayId, child, clickable)) return true
        } finally {
            child.recycle()
        }
    }
    return false
}

private fun injectTouch(
    automation: UiAutomation,
    displayId: Int,
    downTime: Long,
    action: Int,
    x: Float,
    y: Float,
): Boolean {
    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
    return try {
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        event.targetDisplay(displayId)
        automation.injectInputEvent(event, true)
    } finally {
        event.recycle()
    }
}

private val CONTEXT_PASTE_LABELS = setOf("粘贴", "貼上", "Paste")

private fun injectPasteKey(
    automation: UiAutomation,
    displayId: Int,
): Boolean {
    val time = SystemClock.uptimeMillis()
    val down =
        KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PASTE, 0).apply {
            source = InputDevice.SOURCE_KEYBOARD
            targetDisplay(displayId)
        }
    val pressed = automation.injectInputEvent(down, true)
    SystemClock.sleep(50)
    val up =
        KeyEvent.changeAction(down, KeyEvent.ACTION_UP).apply {
            source = InputDevice.SOURCE_KEYBOARD
            targetDisplay(displayId)
        }
    return automation.injectInputEvent(up, true) && pressed
}

private class ShellClipboard {
    private val api = Class.forName("android.content.IClipboard")
    private val binder =
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "clipboard") as IBinder
    private val service =
        Class
            .forName(
                "android.content.IClipboard\$Stub",
            ).getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
    private val packageName = "com.android.shell"
    private val user = Process.myUid() / 100_000

    fun read(): ClipData? = invoke("getPrimaryClip") as? ClipData

    fun description(): ClipDescription? = invoke("getPrimaryClipDescription") as? ClipDescription

    fun hasClip(): Boolean = invoke("hasPrimaryClip") == true

    fun write(clip: ClipData?) {
        if (clip == null) invoke("clearPrimaryClip") else invoke("setPrimaryClip", clip)
    }

    private fun invoke(
        name: String,
        clip: ClipData? = null,
    ): Any? {
        val signature = mutableListOf<Class<*>>()
        val args = mutableListOf<Any?>()
        if (clip != null) {
            signature.add(ClipData::class.java)
            args.add(clip)
        }
        signature.add(String::class.java)
        args.add(packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            signature.add(String::class.java)
            args.add(null)
        }
        signature.add(Int::class.javaPrimitiveType!!)
        args.add(user)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            signature.add(Int::class.javaPrimitiveType!!)
            args.add(0)
        }
        return api.getMethod(name, *signature.toTypedArray()).invoke(service, *args.toTypedArray())
    }
}
