package xyz.her3.enco.core.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusDeleteGuardTest {
    @Test
    fun `允许明确的单项和批次删除请求`() {
        assertTrue(CampusDeleteGuard.allows("帮我把「小组讨论」删掉", null, null))
        assertTrue(CampusDeleteGuard.allows("添加明天的组会，再删除旧组会", null, null))
        assertTrue(CampusDeleteGuard.allows("Delete the old assignment from the board", null, null))
    }

    @Test
    fun `拒绝无目标删除引文询问和否定`() {
        for (request in listOf("", "删掉", "删一下", "如何删除组会", "不要删除组会", "添加名为「删除旧照片」的待办")) {
            assertFalse(request, CampusDeleteGuard.allows(request, null, null))
        }
    }

    @Test
    fun `允许补充已要求删除的目标并接受用户更改主意`() {
        val previous = "删掉实验报告"
        val question = "要删的是物理实验报告还是化学实验报告？"
        assertTrue(CampusDeleteGuard.allows("物理的那条", previous, question))
        assertFalse(CampusDeleteGuard.allows("不要删", previous, question))
        assertFalse(CampusDeleteGuard.allows("查询当前日程", previous, question))
        assertFalse(CampusDeleteGuard.allows("物理的那条", previous, null))
    }
}
