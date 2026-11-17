package xyz.her3.enco.device.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class GmailSubjectTest {
    @Test
    fun readsFullSubjectFromStructuredRowAnnouncement() {
        assertEquals("订阅提醒：免费试用即将到期", subjectFromRow("示例服务", "免费试用即将到期", "示例服务、订阅提醒：免费试用即将到期、摘要、昨天"))
        assertEquals(
            "Update: Trial ends tomorrow",
            subjectFromRow("Example", "Trial ends tomorrow", "Example, Update: Trial ends tomorrow, Preview, Yesterday"),
        )
    }

    @Test
    fun doesNotUseSnippetWhenSubjectFieldDoesNotMatch() {
        assertEquals("出行提醒", subjectFromRow("示例服务", "出行提醒", "示例服务、订阅提醒、正文提到了出行提醒、昨天"))
    }
}
