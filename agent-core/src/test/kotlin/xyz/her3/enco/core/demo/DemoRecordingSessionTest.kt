package xyz.her3.enco.core.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoRecordingSessionTest {
    @Test
    fun recordsActionsAndMarksTheOnesThatChangedTheScreen() {
        val session = session()

        assertTrue(session.tap("我的", page = "首页", now = 1_000))
        assertTrue(session.screenChanged("我的页面", now = 1_100))
        assertTrue(session.tap("作业", page = "我的页面", now = 1_500))
        assertTrue(session.screenChanged("作业列表", now = 1_600))

        assertEquals(listOf("我的", "作业"), session.events.map { it.label })
        assertEquals(listOf(true, true), session.events.map { it.changedScreen })
    }

    @Test
    fun anActionIsNotConfirmedByTheScreenItWasAlreadyShowing() {
        val session = session()

        session.tap("点空了", page = "首页", now = 1_000)

        // 动作之后页面没有变化。这里再报告一次同样的页面，不能把它当成生效。
        assertFalse("页面和动作时相同，不应标记为生效", session.screenChanged("首页", now = 1_100))
        assertFalse(session.screenChanged("首页", now = 1_300))
        assertFalse(session.events.single().changedScreen)
    }

    @Test
    fun anUnrelatedAnimationDoesNotConfirmAnAction() {
        val session = session()

        session.tap("点空了", page = "首页", now = 1_000)
        session.screenChanged("首页", now = 1_100)
        session.screenChanged("首页", now = 1_400)

        assertEquals(listOf(false), session.events.map { it.changedScreen })
    }

    @Test
    fun aLaterChangeIsNotAttributedToAnEarlierAction() {
        val session = session()

        session.tap("点空了", page = "首页", now = 1_000)
        session.screenChanged("首页", now = 1_100)
        session.tap("我的", page = "首页", now = 1_500)
        session.screenChanged("我的页面", now = 1_600)

        assertEquals(listOf(false, true), session.events.map { it.changedScreen })
    }

    @Test
    fun eachActionIsComparedWithTheScreenAtItsOwnTime() {
        val session = session()

        session.tap("我的", page = "首页", now = 1_000)
        session.screenChanged("我的页面", now = 1_100)
        session.tap("作业", page = "我的页面", now = 1_500)

        // 第二个动作之后页面仍是动作时的样子，不能因为上一个动作让页面变过就算它生效。
        assertFalse(session.screenChanged("我的页面", now = 1_600))
        assertEquals(listOf(true, false), session.events.map { it.changedScreen })
    }

    @Test
    fun actionsOnAPasswordPageAreNotRecorded() {
        val session = session()
        session.tap("登录", page = "首页", now = 1_000)

        session.pauseForSensitivePage()
        assertTrue(session.isPaused)
        assertFalse("密码页上的点击不应记下来", session.tap("显示密码", page = "密码页", now = 1_200))
        assertFalse("密码页上的输入不应记下来", session.type("密码", page = "密码页", now = 1_250))

        assertEquals(listOf("登录"), session.events.map { it.label })
    }

    @Test
    fun leavingThePasswordPageDoesNotConfirmTheActionFromBeforeIt() {
        // 进入密码页之前点过的「登录」还没被确认。离开密码页造成的页面变化不能算在它头上。
        val session = session()
        session.tap("登录", page = "首页", now = 1_000)
        session.pauseForSensitivePage()

        session.resumeAfterSensitivePage("登录后的页面")
        assertFalse("离开密码页后的变化不应记到之前的动作上", session.screenChanged("又一个新页面", now = 1_200))
        assertFalse(session.events.single().changedScreen)
    }

    @Test
    fun actionsStayDroppedUntilThePasswordPageIsLeft() {
        val session = session()
        session.pauseForSensitivePage()

        assertFalse(session.tap("我的", page = "密码页", now = 2_000))
        assertEquals(0, session.events.size)
    }

    @Test
    fun stepsAfterALoginAreRecordedFromThePageTheyStartOn() {
        // 登录发生在密码页，不录。登录之后的操作才是技能的内容。
        val session = session()
        session.pauseForSensitivePage()
        assertFalse(session.tap("登录", page = "密码页", now = 1_000))

        session.resumeAfterSensitivePage("已登录的首页")
        assertTrue(session.tap("我的", page = "已登录的首页", now = 2_000))
        // 登录后的页面和登录前不同，这不能让之后任何一步被误判。
        assertFalse(session.screenChanged("已登录的首页", now = 2_100))
        assertTrue(session.screenChanged("我的页面", now = 2_600))

        assertEquals(listOf("我的"), session.events.map { it.label })
        assertTrue(session.events.single().changedScreen)
    }

    @Test
    fun recordingContinuesNormallyAfterLeavingThePasswordPage() {
        val session = session()
        session.pauseForSensitivePage()
        session.resumeAfterSensitivePage("首页")

        assertTrue(session.tap("我的", page = "首页", now = 2_000))
        assertTrue(session.screenChanged("我的页面", now = 2_100))

        assertTrue(session.events.single().changedScreen)
    }

    @Test
    fun rapidDuplicateClicksAreRecordedOnce() {
        val session = session()
        val base = 1_000L

        assertTrue(session.tap("我的", page = "首页", now = base))
        assertFalse("系统对同一次点按发出的重复事件不应再记一次", session.tap("我的", page = "首页", now = base + 50))
        assertFalse(session.tap("我的", page = "首页", now = base + 299))
        assertTrue("间隔足够久的点击是用户真的又点了一次", session.tap("我的", page = "首页", now = base + 300))

        assertEquals(2, session.events.size)
    }

    @Test
    fun debouncingOnlyAppliesToClicks() {
        val session = session()

        assertTrue(session.scroll(now = 1_000))
        assertTrue("两次滚动间隔很近也应分别记下来，由整理步骤时合并", session.scroll(now = 1_050))

        assertEquals(2, session.events.size)
    }

    @Test
    fun contentChangesAreIgnoredWhileNothingIsPending() {
        val session = session()

        assertFalse(session.shouldInspectContentChange(now = 1_000))
        session.tap("我的", page = "首页", now = 1_000)
        session.screenChanged("我的页面", now = 1_100)

        assertFalse("动作确认之后不再需要读取页面", session.shouldInspectContentChange(now = 2_000))
    }

    @Test
    fun contentChangesAreThrottledWhileAnActionIsPending() {
        val session = session()
        session.tap("我的", page = "首页", now = 1_000)

        // 节流从动作发生那一刻开始，点击动画引起的内容变化不会被处理。
        assertFalse("动作之后立刻到来的变化先不处理", session.shouldInspectContentChange(now = 1_000))
        assertFalse(session.shouldInspectContentChange(now = 1_100))
        assertFalse(session.shouldInspectContentChange(now = 1_299))
        assertTrue(session.shouldInspectContentChange(now = 1_300))
        assertFalse("每次检查之后重新开始计算间隔", session.shouldInspectContentChange(now = 1_400))
    }

    @Test
    fun aThrottledContentChangeDoesNotHideTheRealChange() {
        val session = session()
        session.tap("我的", page = "首页", now = 1_000)

        // 被节流挡住的那一次不更新签名，所以之后仍然能看到真正的变化。
        assertFalse(session.shouldInspectContentChange(now = 1_100))
        assertTrue(session.screenChanged("我的页面", now = 1_600))
        assertTrue(session.events.single().changedScreen)
    }

    @Test
    fun stopsAtTheEventLimit() {
        val session = session()
        var time = 0L

        repeat(250) { index ->
            time += 1_000
            session.tap("第 $index 步", page = "首页", now = time)
        }

        assertEquals(200, session.events.size)
    }

    @Test
    fun typingIsRecordedWithoutItsContent() {
        val session = session()

        session.type("搜索框", page = "首页", now = 1_000)

        val event = session.events.single()
        assertEquals(DemoActionKind.TYPE, event.kind)
        assertEquals("搜索框", event.label)
    }

    @Test
    fun finishRejectsRecordingWithFewerThanTwoActions() {
        val tooShort = session()
        tooShort.tap("只有一步", page = "首页", now = 1_000)
        assertNull(tooShort.finish())

        assertNull(session().finish())
    }

    @Test
    fun finishReturnsTheRecordingWithItsPackage() {
        val session = DemoRecordingSession(PACKAGE)
        session.tap("我的", page = "首页", now = 1_000)
        session.tap("作业", page = "我的页面", now = 2_000)

        val recording = checkNotNull(session.finish())

        assertEquals(PACKAGE, recording.packageName)
        assertEquals(2, recording.events.size)
        assertTrue(recording.events.all { it.packageName == PACKAGE })
    }

    @Test
    fun aFullRecordingCanBeCompressedIntoSteps() {
        val session = session()
        session.tap("我的", page = "首页", now = 1_000)
        session.screenChanged("我的页面", now = 1_100)
        session.tap("作业", page = "我的页面", now = 1_500)
        session.screenChanged("作业列表", now = 1_600)
        session.tap("点空了", page = "作业列表", now = 1_700)
        session.screenChanged("作业列表", now = 1_800)
        session.tap("未完成", page = "作业列表", now = 1_900)
        session.screenChanged("筛选结果", now = 2_000)

        val steps = DemoCompressor.describe(DemoCompressor.compress(checkNotNull(session.finish())))

        assertEquals(listOf("点击「我的」", "点击「作业」", "点击「未完成」"), steps)
    }

    private fun DemoRecordingSession.tap(
        label: String,
        page: String,
        now: Long,
    ): Boolean = action(DemoActionKind.TAP, label, page, now = now)

    private fun DemoRecordingSession.type(
        label: String,
        page: String,
        now: Long,
    ): Boolean = action(DemoActionKind.TYPE, label, page, now = now)

    private fun DemoRecordingSession.scroll(now: Long): Boolean = action(DemoActionKind.SCROLL_DOWN, "列表", "首页", now = now)

    private fun session(): DemoRecordingSession = DemoRecordingSession(PACKAGE)

    private companion object {
        const val PACKAGE = "com.example.app"
    }
}
