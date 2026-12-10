package xyz.her3.enco.core.demo

import org.junit.Assert.assertEquals
import org.junit.Test

class DemoCompressorTest {
    @Test
    fun keepsMeaningfulStepsInOrder() {
        val events =
            listOf(
                tap("我的", changed = true),
                tap("作业", changed = true),
                tap("未完成", changed = true),
            )

        assertEquals(events, compress(events))
    }

    @Test
    fun mergesRepeatedScrollsInSameDirection() {
        val events =
            listOf(
                scroll(DemoActionKind.SCROLL_UP),
                scroll(DemoActionKind.SCROLL_UP),
                scroll(DemoActionKind.SCROLL_UP),
                tap("作业", changed = true),
                scroll(DemoActionKind.SCROLL_DOWN),
            )

        assertEquals(
            listOf(scroll(DemoActionKind.SCROLL_UP), tap("作业", changed = true), scroll(DemoActionKind.SCROLL_DOWN)),
            compress(events),
        )
    }

    @Test
    fun keepsSeparateScrollsOfDifferentDirections() {
        val events =
            listOf(
                scroll(DemoActionKind.SCROLL_UP),
                scroll(DemoActionKind.SCROLL_DOWN),
            )

        assertEquals(events, compress(events))
    }

    @Test
    fun dropsTapsThatChangedNothing() {
        val events =
            listOf(
                tap("点空了", changed = false),
                tap("我的", changed = true),
            )

        assertEquals(listOf(tap("我的", changed = true)), compress(events))
    }

    @Test
    fun keepsTheRetryThatWorkedWhenFirstTapDidNothing() {
        val events =
            listOf(
                tap("作业", changed = false),
                tap("作业", changed = true),
            )

        assertEquals(listOf(tap("作业", changed = true)), compress(events))
    }

    @Test
    fun dropsDuplicateTapWhenFirstOneAlreadyWorked() {
        val events =
            listOf(
                tap("作业", changed = true),
                tap("作业", changed = false),
            )

        assertEquals(listOf(tap("作业", changed = true)), compress(events))
    }

    @Test
    fun dropsDoubleTapOnSameControl() {
        val events =
            listOf(
                tap("提交", changed = true),
                tap("提交", changed = true),
            )

        assertEquals(listOf(tap("提交", changed = true)), compress(events))
    }

    @Test
    fun keepsTapOnSameLabelLaterInTheFlow() {
        val events =
            listOf(
                tap("我的", changed = true),
                tap("设置", changed = true),
                tap("我的", changed = true),
            )

        assertEquals(events, compress(events))
    }

    @Test
    fun treatsSameLabelInDifferentAppsAsDifferentSteps() {
        val first = tap("确定", changed = true).copy(packageName = "com.example.one")
        val second = tap("确定", changed = true).copy(packageName = "com.example.two")

        assertEquals(listOf(first, second), compress(listOf(first, second)))
    }

    @Test
    fun alwaysKeepsTypingAndBackWithoutContent() {
        val type = DemoEvent(DemoActionKind.TYPE, "搜索框", packageName = PACKAGE)
        val back = DemoEvent(DemoActionKind.NAVIGATE_BACK, "", packageName = PACKAGE)

        assertEquals(listOf(type, back), compress(listOf(type, back)))
    }

    @Test
    fun limitsRecordedSteps() {
        val events = (1..100).map { tap("第 $it 步", changed = true) }

        assertEquals(DemoCompressor.MAX_EVENTS, compress(events).size)
    }

    @Test
    fun handlesEmptyRecording() {
        assertEquals(emptyList<DemoEvent>(), compress(emptyList()))
    }

    @Test
    fun describesStepsWithoutTypedContent() {
        val events =
            listOf(
                tap("搜索", changed = true),
                DemoEvent(DemoActionKind.TYPE, "输入关键词", packageName = PACKAGE),
                DemoEvent(DemoActionKind.TYPE, "输入框", packageName = PACKAGE),
                scroll(DemoActionKind.SCROLL_DOWN),
                DemoEvent(DemoActionKind.NAVIGATE_BACK, "", packageName = PACKAGE),
                DemoEvent(DemoActionKind.LONG_PRESS, "会话", packageName = PACKAGE, changedScreen = true),
            )

        assertEquals(
            listOf(
                "点击「搜索」",
                "在「输入关键词」中输入任务指定的内容",
                "在当前输入框中输入任务指定的内容",
                "在「列表」向下滚动",
                "返回上一页",
                "长按「会话」",
            ),
            DemoCompressor.describe(events),
        )
    }

    private fun compress(events: List<DemoEvent>): List<DemoEvent> = DemoCompressor.compress(DemoRecording(PACKAGE, events))

    private fun tap(
        label: String,
        changed: Boolean,
    ): DemoEvent = DemoEvent(DemoActionKind.TAP, label, packageName = PACKAGE, changedScreen = changed)

    private fun scroll(kind: DemoActionKind): DemoEvent = DemoEvent(kind, "列表", packageName = PACKAGE, changedScreen = true)

    private companion object {
        const val PACKAGE = "com.example.app"
    }
}
