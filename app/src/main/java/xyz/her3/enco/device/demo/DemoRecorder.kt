package xyz.her3.enco.device.demo

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.her3.enco.core.demo.DemoActionKind
import xyz.her3.enco.core.demo.DemoNode
import xyz.her3.enco.core.demo.DemoRecording
import xyz.her3.enco.core.demo.DemoRecordingSession
import xyz.her3.enco.core.demo.DemoTreeWalk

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

/**
 * 示教录制器。只在用户打开录制后工作，其余时间收到的事件全部丢弃。
 *
 * 这里只做两件事：把无障碍事件翻译成中性输入，以及读取控件树。
 * 一个事件要不要记下来，全部由 [DemoRecordingSession] 决定，那部分不依赖 Android，
 * 并有测试覆盖。
 *
 * 录制的目的是让模型知道“该点哪里”，所以只保留控件的标签和定位信息，
 * 不保留用户输入的任何文字。当前页面出现密码框或验证码框时暂停录制。
 */
internal object DemoRecorder {
    private const val LABEL_LIMIT = 60

    private val mutableState = MutableStateFlow<DemoRecordingState>(DemoRecordingState.Idle)
    val state = mutableState.asStateFlow()

    private var session: DemoRecordingSession? = null

    /** 开始录制。[targetPackage] 是用户要演示的应用包名。 */
    fun start(targetPackage: String) {
        session = DemoRecordingSession(targetPackage)
        publish()
    }

    /** 停止录制。录到的动作少于两步时结果作废，返回 false。 */
    fun stop(): Boolean {
        val current = session ?: return false
        val recording = current.finish()
        session = null
        mutableState.value = recording?.let { DemoRecordingState.Finished(it) } ?: DemoRecordingState.Idle
        return recording != null
    }

    /** 用户放弃这次录制。 */
    fun discard() {
        session = null
        mutableState.value = DemoRecordingState.Idle
    }

    /**
     * 由无障碍服务转交事件。[root] 是事件发生时的窗口根节点，用来读取控件信息和判断页面。
     * 调用方负责在返回后释放 [root]。
     */
    fun onEvent(
        event: AccessibilityEvent,
        root: AccessibilityNodeInfo?,
    ) {
        val current = session ?: return
        if (root == null) return
        // 只录制目标应用里的操作。切到别的应用（包括回到 enco）时不记录。
        if (root.packageName?.toString().orEmpty() != current.packageName) return
        val now = SystemClock.uptimeMillis()
        val contentChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        // 页面内容变化的事件在滚动和动画时非常频繁，只在有动作待确认时才读取页面。
        if (contentChanged && !current.shouldInspectContentChange(now)) return

        // 每个参与处理的事件都检查敏感页面，输入密码时往往只有内容变化事件。
        val sensitive = containsCredentialField(root)
        if (sensitive) {
            if (!current.isPaused) {
                current.pauseForSensitivePage()
                publish()
            }
            return
        }
        if (current.isPaused) {
            // 离开敏感页面后继续，这个事件照常处理。
            current.resumeAfterSensitivePage(screenSignature(root))
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                recordClick(event, current, DemoActionKind.TAP, root, now)
            }

            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                recordClick(event, current, DemoActionKind.LONG_PRESS, root, now)
            }

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                recordScroll(event, current, root, now)
            }

            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                recordFocus(event, current, root, now)
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                current.screenChanged(screenSignature(root), now)
            }
        }
        publish()
    }

    private fun recordClick(
        event: AccessibilityEvent,
        current: DemoRecordingSession,
        kind: DemoActionKind,
        root: AccessibilityNodeInfo,
        now: Long,
    ) {
        val source = event.source
        val info = describe(source, event)
        if (info.label.isBlank()) return
        current.action(kind, info.label, screenSignature(root), info.resourceId, info.className, now)
    }

    private fun recordScroll(
        event: AccessibilityEvent,
        current: DemoRecordingSession,
        root: AccessibilityNodeInfo,
        now: Long,
    ) {
        val source = event.source
        var info = describe(source, event)
        if (info.label.isBlank()) info = info.copy(label = "列表")
        // 滚动方向无法从事件可靠得知，统一记成一次翻页。
        current.action(DemoActionKind.SCROLL_DOWN, info.label, screenSignature(root), info.resourceId, info.className, now)
    }

    private fun recordFocus(
        event: AccessibilityEvent,
        current: DemoRecordingSession,
        root: AccessibilityNodeInfo,
        now: Long,
    ) {
        val source = event.source ?: return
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
        current.action(DemoActionKind.TYPE, hint.ifBlank { "输入框" }, screenSignature(root), now = now)
    }

    /**
     * 页面上有可见的密码框，或带验证码字样的输入框时，视为敏感页面。
     *
     * 这里只负责把 Android 的控件节点复制成不依赖系统的节点，判断交给 [DemoTreeWalk]。
     * 读不到控件，或控件太多没检查完时，都按敏感页面处理。
     */
    internal fun containsCredentialField(root: AccessibilityNodeInfo): Boolean =
        try {
            walkTree(root) { children -> DemoTreeWalk.containsCredential(root, ::nodeInfo, children) }
        } catch (error: RuntimeException) {
            // 读不到控件时无法确认页面是否安全，按敏感页面处理。
            true
        }

    /** 读取控件的描述信息后立即释放事件自带的节点。之后只使用复制出来的字符串。 */
    private fun describe(
        source: AccessibilityNodeInfo?,
        event: AccessibilityEvent,
    ): ControlInfo {
        if (source == null) {
            return ControlInfo(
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
            ControlInfo(
                label = eventText.ifBlank { description }.ifBlank { hint },
                resourceId = source.viewIdResourceName,
                className = source.className?.toString(),
            )
        } finally {
            source.recycle()
        }
    }

    /** 页面上可见文字的摘要，用来判断一个动作之后页面有没有变化。 */
    internal fun screenSignature(root: AccessibilityNodeInfo): String =
        walkTree(root) { children -> DemoTreeWalk.signature(root, ::nodeInfo, children) }

    /**
     * 遍历以 [root] 为根的控件树。[root] 由调用方持有，这里不释放它；
     * 遍历过程中取到的子节点在这里释放。
     */
    private fun <T> walkTree(
        root: AccessibilityNodeInfo,
        walk: (children: (AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>) -> T,
    ): T {
        val obtained = ArrayList<AccessibilityNodeInfo>()
        try {
            return walk { node ->
                (0 until node.childCount).mapNotNull { index -> node.getChild(index)?.also(obtained::add) }
            }
        } finally {
            obtained.forEach { it.recycle() }
        }
    }

    /** 读取一个控件节点上判断页面需要的属性。密码框里的文字不会被读出来。 */
    private fun nodeInfo(node: AccessibilityNodeInfo): DemoNode =
        DemoNode(
            visible = node.isVisibleToUser,
            password = node.isPassword,
            editable = node.exposesTextEditor(),
            hints =
                listOfNotNull(
                    node.hintText?.toString(),
                    node.contentDescription?.toString(),
                ),
            text = if (node.isVisibleToUser && !node.isPassword) node.text?.toString().orEmpty() else "",
        )

    private fun publish() {
        val current = session
        mutableState.value =
            when {
                current == null -> DemoRecordingState.Idle
                current.isPaused -> DemoRecordingState.Paused(current.packageName, current.events.size)
                else -> DemoRecordingState.Recording(current.packageName, current.events.size)
            }
    }

    /** 从控件节点上复制出来的定位信息。节点本身在使用后立即释放。 */
    private data class ControlInfo(
        val label: String,
        val resourceId: String?,
        val className: String?,
    )

    private fun AccessibilityNodeInfo.exposesTextEditor(): Boolean =
        isEditable || AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT in actionList
}
