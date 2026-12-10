package xyz.her3.enco.device.demo

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.her3.enco.core.demo.DemoActionKind
import xyz.her3.enco.core.demo.DemoEvent
import xyz.her3.enco.core.demo.DemoRecording

/** 录制的状态。 */
internal sealed interface DemoRecordingState {
    /** 没有在录制。 */
    data object Idle : DemoRecordingState

    /** 正在录制。[events] 是到目前为止录到的动作数。 */
    data class Recording(
        val packageName: String,
        val events: Int,
    ) : DemoRecordingState

    /** 当前页面有密码或验证码输入框，录制暂停，离开这个页面后自动继续。 */
    data class Paused(
        val packageName: String,
        val events: Int,
    ) : DemoRecordingState

    /** 用户停止录制后得到的结果，等待确认保存。 */
    data class Finished(
        val recording: DemoRecording,
    ) : DemoRecordingState
}

/** 从控件节点上复制出来的定位信息。节点本身在使用后立即释放。 */
internal data class DemoControlInfo(
    val label: String,
    val resourceId: String?,
    val className: String?,
) {
    companion object {
        val EMPTY = DemoControlInfo("", null, null)
    }
}

/**
 * 示教录制器。只在用户打开录制后工作，其余时间收到的事件全部丢弃。
 *
 * 录制的目的是让模型知道“该点哪里”，所以只保留控件的标签和定位信息，
 * 不保留用户输入的任何文字。当前页面出现密码框或验证码框时暂停录制。
 */
internal object DemoRecorder {
    private const val LABEL_LIMIT = 60
    private const val MAX_EVENTS = 200
    private const val CLICK_DEBOUNCE_MS = 300L
    private const val CONTENT_CHECK_INTERVAL_MS = 300L
    private const val MAX_TREE_DEPTH = 25
    private const val MAX_TREE_NODES = 400
    private const val MAX_SIGNATURE_LENGTH = 2000

    private val credential =
        Regex("密码|密碼|验证码|驗證碼|动态码|動態碼|password|passcode|verification.?code|\\botp\\b", RegexOption.IGNORE_CASE)

    private val mutableState = MutableStateFlow<DemoRecordingState>(DemoRecordingState.Idle)
    val state = mutableState.asStateFlow()

    private val events = ArrayList<DemoEvent>()
    private var packageName: String = ""
    private var paused = false
    private var lastClickAt = 0L
    private var lastContentCheckAt = 0L
    private var signature: String = ""
    private var awaitingChange = false

    /** 开始录制。[targetPackage] 是用户要演示的应用包名。 */
    fun start(targetPackage: String) {
        events.clear()
        packageName = targetPackage
        paused = false
        lastClickAt = 0L
        signature = ""
        awaitingChange = false
        mutableState.value = DemoRecordingState.Recording(targetPackage, 0)
    }

    /** 停止录制。录到的动作少于两步时结果作废，返回 false。 */
    fun stop(): Boolean {
        if (!isRecording()) return false
        val recording = DemoRecording(packageName, events.toList())
        val usable = recording.events.size >= 2
        mutableState.value = if (usable) DemoRecordingState.Finished(recording) else DemoRecordingState.Idle
        return usable
    }

    /** 用户放弃这次录制。 */
    fun discard() {
        events.clear()
        packageName = ""
        paused = false
        mutableState.value = DemoRecordingState.Idle
    }

    private fun isRecording(): Boolean =
        mutableState.value is DemoRecordingState.Recording || mutableState.value is DemoRecordingState.Paused

    /**
     * 由无障碍服务转交事件。[root] 是事件发生时的窗口根节点，用来读取控件信息和判断页面。
     * 调用方负责在返回后释放 [root]。
     */
    fun onEvent(
        event: AccessibilityEvent,
        root: AccessibilityNodeInfo?,
    ) {
        if (!isRecording() || root == null) return
        // 只录制目标应用里的操作。切到别的应用（包括回到 enco）时不记录。
        if (root.packageName?.toString().orEmpty() != packageName) return
        val now = SystemClock.uptimeMillis()
        // 页面内容变化的事件在滚动和动画时非常频繁，只在有动作待确认时才读取页面，
        // 并且限制频率，避免录制时拖慢手机。
        val contentChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        if (contentChanged && (!awaitingChange || now - lastContentCheckAt < CONTENT_CHECK_INTERVAL_MS)) return
        if (contentChanged) lastContentCheckAt = now
        // 每个参与处理的事件都检查敏感页面，输入密码时往往只有内容变化事件。
        if (containsCredentialField(root)) {
            paused = true
            publish()
            return
        }
        if (paused) {
            // 离开敏感页面后继续，这个事件照常处理。
            paused = false
            signature = screenSignature(root)
            publish()
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> recordClick(event, DemoActionKind.TAP)
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> recordClick(event, DemoActionKind.LONG_PRESS)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> recordScroll(event)
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> recordFocus(event)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> settleAction(root)
        }
    }

    private fun recordClick(
        event: AccessibilityEvent,
        kind: DemoActionKind,
    ) {
        val now = SystemClock.uptimeMillis()
        // 系统会对同一次点按发出多个事件，短时间内的重复只记一次。
        if (now - lastClickAt < CLICK_DEBOUNCE_MS) return
        lastClickAt = now
        val source = event.source
        val info = describe(source, event)
        if (info.label.isBlank()) return
        add(kind, info)
    }

    private fun recordScroll(event: AccessibilityEvent) {
        val source = event.source
        var info = describe(source, event)
        if (info.label.isBlank()) info = info.copy(label = "列表")
        // 滚动方向无法从事件可靠得知，统一记成一次翻页。
        add(DemoActionKind.SCROLL_DOWN, info)
    }

    private fun recordFocus(event: AccessibilityEvent) {
        val source = event.source
        if (source == null) return
        val hint =
            try {
                if (!source.exposesTextEditor()) return
                source.hintText
                    ?.toString()
                    ?.take(LABEL_LIMIT)
                    ?.trim()
                    .orEmpty()
            } finally {
                source.recycle()
            }
        // 只记录“在这里要输入”，不记录输入的文字。
        add(DemoActionKind.TYPE, DemoControlInfo(hint.ifBlank { "输入框" }, null, null))
    }

    /** 动作之后页面文字发生了变化，就把这个动作标记为有效。 */
    private fun settleAction(root: AccessibilityNodeInfo) {
        if (!awaitingChange) return
        val current = screenSignature(root)
        if (current == signature) return
        signature = current
        awaitingChange = false
        val last = events.lastOrNull() ?: return
        if (!last.changedScreen) events[events.size - 1] = last.copy(changedScreen = true)
        publish()
    }

    private fun add(
        kind: DemoActionKind,
        info: DemoControlInfo,
    ) {
        if (events.size >= MAX_EVENTS) return
        events.add(DemoEvent(kind, info.label, info.resourceId, info.className, packageName, changedScreen = false))
        awaitingChange = true
        publish()
    }

    /** 页面上有可见的密码框，或带验证码字样的输入框时，视为敏感页面。 */
    internal fun containsCredentialField(root: AccessibilityNodeInfo): Boolean {
        val budget = IntArray(1)
        return try {
            walkForCredential(root, 0, budget)
        } catch (error: RuntimeException) {
            // 读不到控件时无法确认页面是否安全，按敏感页面处理。
            true
        }
    }

    private fun walkForCredential(
        node: AccessibilityNodeInfo,
        depth: Int,
        budget: IntArray,
    ): Boolean {
        if (depth > MAX_TREE_DEPTH || budget[0]++ > MAX_TREE_NODES) return false
        try {
            if (node.isVisibleToUser) {
                if (node.isPassword) return true
                if (node.exposesTextEditor()) {
                    val hints = listOfNotNull(node.hintText?.toString(), node.contentDescription?.toString())
                    if (hints.any(credential::containsMatchIn)) return true
                }
            }
            repeat(node.childCount) { index ->
                val child = node.getChild(index) ?: return@repeat
                val found =
                    try {
                        walkForCredential(child, depth + 1, budget)
                    } finally {
                        child.recycle()
                    }
                if (found) return true
            }
            return false
        } finally {
        }
    }

    /** 读取控件的描述信息后立即释放事件自带的节点。之后只使用复制出来的字符串。 */
    private fun describe(
        source: AccessibilityNodeInfo?,
        event: AccessibilityEvent,
    ): DemoControlInfo {
        if (source == null) {
            return DemoControlInfo(
                event.text
                    ?.joinToString(" ")
                    ?.take(LABEL_LIMIT)
                    ?.trim()
                    .orEmpty(),
                null,
                null,
            )
        }
        return try {
            val eventText =
                event.text
                    ?.firstOrNull()
                    ?.toString()
                    ?.take(LABEL_LIMIT)
                    ?.trim()
                    .orEmpty()
            val description =
                source.contentDescription
                    ?.toString()
                    ?.take(LABEL_LIMIT)
                    ?.trim()
                    .orEmpty()
            val hint =
                source.hintText
                    ?.toString()
                    ?.take(LABEL_LIMIT)
                    ?.trim()
                    .orEmpty()
            DemoControlInfo(
                label = eventText.ifBlank { description }.ifBlank { hint },
                resourceId = source.viewIdResourceName,
                className = source.className?.toString(),
            )
        } finally {
            source.recycle()
        }
    }

    /** 页面上可见文字的摘要，用来判断一个动作之后页面有没有变化。 */
    internal fun screenSignature(root: AccessibilityNodeInfo): String {
        val builder = StringBuilder()
        val budget = IntArray(1)
        appendSignature(root, 0, builder, budget)
        return builder.toString()
    }

    private fun appendSignature(
        node: AccessibilityNodeInfo,
        depth: Int,
        builder: StringBuilder,
        budget: IntArray,
    ) {
        if (depth > MAX_TREE_DEPTH || builder.length > MAX_SIGNATURE_LENGTH || budget[0]++ > MAX_TREE_NODES) return
        if (node.isVisibleToUser && !node.isPassword) {
            val text = node.text?.toString()
            if (!text.isNullOrBlank()) builder.append(text.take(40)).append('\n')
        }
        repeat(node.childCount) { index ->
            val child = node.getChild(index) ?: return@repeat
            try {
                appendSignature(child, depth + 1, builder, budget)
            } finally {
                child.recycle()
            }
        }
    }

    private fun publish() {
        mutableState.value =
            if (paused) {
                DemoRecordingState.Paused(packageName, events.size)
            } else {
                DemoRecordingState.Recording(packageName, events.size)
            }
    }

    private fun AccessibilityNodeInfo.exposesTextEditor(): Boolean =
        isEditable || AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT in actionList
}
