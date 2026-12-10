package xyz.her3.enco.core.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.her3.enco.core.api.IntRect

class RedactionTallyTest {
    private val phone = listOf(IntRect(100, 200, 400, 260))
    private val idNumber = listOf(IntRect(100, 300, 500, 360))

    @Test
    fun addsUpRedactionsOnDifferentScreens() {
        val tally = RedactionTally()

        assertEquals(1, tally.record(phone))
        assertEquals(2, tally.record(idNumber))
        assertEquals(2, tally.total)
    }

    @Test
    fun onePhoneNumberSeenThroughoutATaskCountsOnce() {
        // 页面上有一个手机号。任务执行了五步，每步前后各观察两次，这十次观察的遮盖区域完全相同。
        val tally = RedactionTally()

        repeat(10) { tally.record(phone) }

        assertEquals("同一个画面上的同一处只应算一次", 1, tally.total)
    }

    @Test
    fun repeatedObservationOfTheSameScreenIsNotCountedAgain() {
        val tally = RedactionTally()
        assertEquals(1, tally.record(phone))

        assertNull("动作之后为了确认结果再看到同一个画面，不应重复计数", tally.record(phone))
        assertNull(tally.record(phone))
        assertEquals(1, tally.total)
    }

    @Test
    fun aChangedScreenIsCounted() {
        val tally = RedactionTally()
        tally.record(phone)

        // 用户滚动后手机号换了位置，这是一次新的遮盖。
        assertEquals(2, tally.record(listOf(IntRect(100, 600, 400, 660))))
    }

    @Test
    fun moreRedactionsOnTheNextScreenAreCounted() {
        val tally = RedactionTally()
        tally.record(phone)

        assertEquals(3, tally.record(phone + idNumber))
    }

    @Test
    fun screensWithoutRedactionsDoNotAffectTheCount() {
        val tally = RedactionTally()

        assertNull(tally.record(emptyList()))
        assertEquals(0, tally.total)
    }

    @Test
    fun anUnredactedScreenInBetweenDoesNotMakeTheSameScreenCountAgain() {
        val tally = RedactionTally()
        tally.record(phone)

        assertNull(tally.record(emptyList()))
        // 没有遮盖的观察不改变比较的基准：它上面没有东西可数。
        assertNull("中间隔着一个没有遮盖的画面，之后同一个画面仍不重复计数", tally.record(phone))
        assertEquals(1, tally.total)
    }

    @Test
    fun knownLimitSwitchingBackAndForthCountsEachReturn() {
        // 已知局限：在两个页面之间来回时，每次回到同一个页面都会重新计一次。
        val tally = RedactionTally()
        tally.record(phone)
        tally.record(idNumber)

        assertEquals(3, tally.record(phone))
    }

    @Test
    fun resetStartsANewTask() {
        val tally = RedactionTally()
        tally.record(phone)

        tally.reset()

        assertEquals(0, tally.total)
        assertEquals(1, tally.record(phone))
    }
}
