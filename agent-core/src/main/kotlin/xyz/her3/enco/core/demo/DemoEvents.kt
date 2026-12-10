package xyz.her3.enco.core.demo

import kotlinx.serialization.Serializable

/** 录制过程中记录下的一个动作。 */
enum class DemoActionKind {
    TAP,
    LONG_PRESS,
    SCROLL_UP,
    SCROLL_DOWN,
    SCROLL_LEFT,
    SCROLL_RIGHT,
    TYPE,
    NAVIGATE_BACK,
}

/** 示教时录到的一个动作。只保存定位控件需要的信息，不保存输入的文字。 */
@Serializable
data class DemoEvent(
    val kind: DemoActionKind,
    /** 控件上的文字、内容描述或提示文字，用来给人和模型看懂这一步点了什么。 */
    val label: String,
    /** 控件的资源 ID 和类名，只作为定位的辅助证据。 */
    val resourceId: String? = null,
    val className: String? = null,
    /** 动作发生时所在的应用包名。 */
    val packageName: String,
    /** 动作发生后，屏幕上的主要文字有没有变化。用来判断这一步是否真的让页面前进。 */
    val changedScreen: Boolean = false,
)

/** 一段示教录制的原始结果。 */
@Serializable
data class DemoRecording(
    val packageName: String,
    val events: List<DemoEvent>,
)

/**
 * 把录制到的动作整理成步骤。
 *
 * 用户在演示时会多点、误点和反复滚动。这里只做确定性的整理，不调用模型：
 * - 连续同方向滚动合并成一次；
 * - 同一个控件上紧跟的重复点击只保留一次；
 * - 没有让屏幕变化的点击去掉，它多半是点空了；
 * - 输入动作只保留“在这里要输入”这一步，不保留内容。
 */
object DemoCompressor {
    const val MAX_EVENTS = 60

    fun compress(recording: DemoRecording): List<DemoEvent> {
        val merged = ArrayList<DemoEvent>()
        for (event in recording.events) {
            if (event.kind.isScroll()) {
                val last = merged.lastOrNull()
                if (last != null && last.kind == event.kind && last.label == event.label) continue
            }
            merged.add(event)
        }
        val kept = ArrayList<DemoEvent>()
        var index = 0
        while (index < merged.size) {
            val event = merged[index]
            if (!event.kind.isClick()) {
                kept.add(event)
                index++
                continue
            }
            // 同一控件上连续的点击归为一组，只保留让屏幕发生变化的那一次。
            var end = index
            while (end + 1 < merged.size && sameTarget(merged[end + 1], event)) end++
            val group = merged.subList(index, end + 1)
            group.firstOrNull { it.changedScreen }?.let(kept::add)
            index = end + 1
        }
        return kept.take(MAX_EVENTS)
    }

    private fun sameTarget(
        first: DemoEvent,
        second: DemoEvent,
    ): Boolean = first.kind == second.kind && first.label == second.label && first.packageName == second.packageName

    private fun DemoActionKind.isScroll(): Boolean =
        this == DemoActionKind.SCROLL_UP || this == DemoActionKind.SCROLL_DOWN ||
            this == DemoActionKind.SCROLL_LEFT || this == DemoActionKind.SCROLL_RIGHT

    private fun DemoActionKind.isClick(): Boolean = this == DemoActionKind.TAP || this == DemoActionKind.LONG_PRESS

    /**
     * 把整理后的动作写成人和模型都能读懂的步骤。
     *
     * 步骤只描述“在哪里做什么”，不包含输入的文字。输入步骤写成“在【提示文字】中输入任务指定的内容”，
     * 这样同一个技能可以用在不同的具体内容上。
     */
    fun describe(events: List<DemoEvent>): List<String> =
        events.map { event ->
            when (event.kind) {
                DemoActionKind.TAP -> {
                    "点击「${event.label}」"
                }

                DemoActionKind.LONG_PRESS -> {
                    "长按「${event.label}」"
                }

                DemoActionKind.SCROLL_UP -> {
                    "在「${event.label}」向上滚动"
                }

                DemoActionKind.SCROLL_DOWN -> {
                    "在「${event.label}」向下滚动"
                }

                DemoActionKind.SCROLL_LEFT -> {
                    "在「${event.label}」向左滚动"
                }

                DemoActionKind.SCROLL_RIGHT -> {
                    "在「${event.label}」向右滚动"
                }

                DemoActionKind.TYPE -> {
                    if (event.label == "输入框" || event.label.isBlank()) {
                        "在当前输入框中输入任务指定的内容"
                    } else {
                        "在「${event.label}」中输入任务指定的内容"
                    }
                }

                DemoActionKind.NAVIGATE_BACK -> {
                    "返回上一页"
                }
            }
        }
}
