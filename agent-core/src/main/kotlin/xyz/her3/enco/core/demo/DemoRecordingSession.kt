package xyz.her3.enco.core.demo

/**
 * 录制示教时的状态机。不依赖 Android，决定一个事件要不要记下来。
 *
 * 调用方把系统事件翻译成下面几种输入：
 * - [action]：用户做了一个动作，例如点击、滚动或聚焦到输入框。
 * - [screenChanged]：页面内容发生了变化，用来确认上一个动作是否生效。
 * - [sensitivePage]：当前页面有密码框或验证码输入框。
 *
 * 所有判断都在这里完成，所以可以在电脑上用测试跑完整条流程。
 */
class DemoRecordingSession(
    val packageName: String,
) {
    private val recorded = ArrayList<DemoEvent>()
    private var paused = false
    private var lastClickAt: Long? = null
    private var lastContentCheckAt: Long? = null
    private var signature: String? = null
    private var awaitingChange = false

    /** 目前录到的动作。 */
    val events: List<DemoEvent> get() = recorded

    /** 是否因为当前页面有密码或验证码输入框而暂停。 */
    val isPaused: Boolean get() = paused

    /** 是否已经有动作在等待页面变化。 */
    val isAwaitingChange: Boolean get() = awaitingChange

    /**
     * 进入有密码框或验证码输入框的页面，暂停录制。
     *
     * 之前等待确认的动作保持未确认：它之后的页面变化是用户离开这个页面造成的，不能算在它头上。
     */
    fun pauseForSensitivePage() {
        paused = true
        awaitingChange = false
    }

    /**
     * 离开敏感页面，恢复录制。[pageSignature] 是当前页面的文字摘要，作为之后比较的基准。
     */
    fun resumeAfterSensitivePage(pageSignature: String) {
        paused = false
        signature = pageSignature
    }

    /**
     * 用户做了一个动作。
     *
     * @param pageSignature 做这个动作时页面的文字摘要，之后用它判断这个动作有没有让页面变化。
     * @param now 事件发生的时间，单位是毫秒。
     * @return 这个动作是否被记下来。
     */
    fun action(
        kind: DemoActionKind,
        label: String,
        pageSignature: String,
        resourceId: String? = null,
        className: String? = null,
        now: Long,
    ): Boolean {
        if (paused) return false
        if (kind.isClick() && lastClickAt?.let { now - it < CLICK_DEBOUNCE_MS } == true) return false
        if (kind.isClick()) lastClickAt = now
        if (recorded.size >= MAX_EVENTS) return false
        signature = pageSignature
        recorded.add(DemoEvent(kind, label, resourceId, className, packageName, changedScreen = false))
        awaitingChange = true
        // 动作刚发生时的点击动画也会触发内容变化，从这一刻起开始节流。
        lastContentCheckAt = now
        return true
    }

    /**
     * 页面内容发生了变化。
     *
     * @param pageSignature 当前页面的文字摘要。
     * @param now 事件发生的时间，单位是毫秒。
     * @return 上一个动作是否因为这次变化被标记为生效。
     */
    fun screenChanged(
        pageSignature: String,
        now: Long,
    ): Boolean {
        // 没有动作等待确认时不读取页面，也不更新签名。
        if (!awaitingChange) return false
        if (pageSignature == signature) return false
        signature = pageSignature
        awaitingChange = false
        val last = recorded.lastOrNull() ?: return false
        if (last.changedScreen) return false
        recorded[recorded.size - 1] = last.copy(changedScreen = true)
        return true
    }

    /**
     * 页面内容变化事件是否值得处理。
     *
     * 滚动和动画会让这类事件每秒触发几十次，只在有动作等待确认时处理，并限制频率。
     */
    fun shouldInspectContentChange(now: Long): Boolean {
        if (!awaitingChange) return false
        if (lastContentCheckAt?.let { now - it < CONTENT_CHECK_INTERVAL_MS } == true) return false
        lastContentCheckAt = now
        return true
    }

    /** 停止录制。录到的动作少于两步时结果作废。 */
    fun finish(): DemoRecording? {
        val recording = DemoRecording(packageName, recorded.toList())
        return recording.takeIf { it.events.size >= 2 }
    }

    private fun DemoActionKind.isClick(): Boolean = this == DemoActionKind.TAP || this == DemoActionKind.LONG_PRESS

    private companion object {
        const val CLICK_DEBOUNCE_MS = 300L
        const val CONTENT_CHECK_INTERVAL_MS = 300L
        const val MAX_EVENTS = 200
    }
}
