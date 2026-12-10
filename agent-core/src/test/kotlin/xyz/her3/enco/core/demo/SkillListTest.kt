package xyz.her3.enco.core.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.Skill

class SkillListTest {
    @Test
    fun savesASkillAndGivesItTheFirstNumber() {
        val list = SkillList(MemoryStorage())

        val skill = list.add("查看未交作业", "学习通 作业 未交", PACKAGE, listOf("点击「我的」", "点击「作业」"))

        assertNotNull(skill)
        assertEquals(1L, skill!!.id)
        assertEquals(listOf(skill), list.skills)
    }

    @Test
    fun numbersIncreaseAndAreNeverReusedAfterADelete() {
        val list = SkillList(MemoryStorage())
        val first = checkNotNull(list.add("一", "一", PACKAGE, STEP))
        val second = checkNotNull(list.add("二", "二", PACKAGE, STEP))
        assertEquals(2L, second.id)

        // 删除编号最大的那个，再保存：新技能不能沿用被删掉的编号。
        assertTrue(list.delete(second.id))
        val third = checkNotNull(list.add("三", "三", PACKAGE, STEP))

        assertEquals("编号最大的技能被删掉后，新技能仍然拿到新的编号", 3L, third.id)
        assertEquals(2, list.skills.size)
        assertEquals(listOf(first.id, third.id), list.skills.map { it.id })
    }

    @Test
    fun deletingAnUnknownNumberReportsFailureAndChangesNothing() {
        val list = SkillList(MemoryStorage())
        list.add("一", "一", PACKAGE, STEP)

        assertFalse(list.delete(99))
        assertEquals(1, list.skills.size)
    }

    @Test
    fun skillsSurviveBeingReloadedFromStorage() {
        // 用同一个存储再打开一次，相当于应用重启之后。
        val storage = MemoryStorage()
        val saved =
            checkNotNull(SkillList(storage).add("查看未交作业", "学习通 作业 未交", PACKAGE, listOf("点击「我的」", "点击「作业」"), "首次有更新提示"))

        val reloaded = SkillList(storage)

        assertEquals(listOf(saved), reloaded.skills)
        assertEquals("首次有更新提示", reloaded.skills.single().notes)
    }

    @Test
    fun aSkillSavedAfterAReloadStillGetsAFreshNumber() {
        val storage = MemoryStorage()
        val first = checkNotNull(SkillList(storage).add("一", "一", PACKAGE, STEP))
        val second = checkNotNull(SkillList(storage).add("二", "二", PACKAGE, STEP))

        assertEquals(first.id + 1, second.id)
        assertEquals(2, SkillList(storage).skills.size)
    }

    @Test
    fun trimsTheTextAndDropsEmptySteps() {
        val list = SkillList(MemoryStorage())

        val skill =
            checkNotNull(
                list.add("  查看成绩  ", "  成绩 查询  ", PACKAGE, listOf("  点击「我的」  ", "   ", ""), "  注意弹窗  "),
            )

        assertEquals("查看成绩", skill.name)
        assertEquals("成绩 查询", skill.trigger)
        assertEquals(listOf("点击「我的」"), skill.steps)
        assertEquals("注意弹窗", skill.notes)
    }

    @Test
    fun refusesToSaveASkillThatCannotBeUsed() {
        val list = SkillList(MemoryStorage())

        assertNull("没有名称", list.add("   ", "触发词", PACKAGE, STEP))
        assertNull("没有触发词", list.add("名称", "   ", PACKAGE, STEP))
        assertNull("没有步骤", list.add("名称", "触发词", PACKAGE, emptyList()))
        assertNull("步骤全是空白", list.add("名称", "触发词", PACKAGE, listOf("   ")))

        assertTrue(list.skills.isEmpty())
    }

    @Test
    fun aRefusedSaveDoesNotConsumeANumber() {
        val list = SkillList(MemoryStorage())

        assertNull(list.add("名称", "   ", PACKAGE, STEP))
        val skill = checkNotNull(list.add("名称", "触发词", PACKAGE, STEP))

        assertEquals(1L, skill.id)
    }

    @Test
    fun findsOnlyTheSkillsForThatApp() {
        val list = SkillList(MemoryStorage())
        val ours = checkNotNull(list.add("一", "一", PACKAGE, STEP))
        list.add("二", "二", "com.other.app", STEP)

        assertEquals(listOf(ours), list.forPackage(PACKAGE))
        assertTrue(list.forPackage("com.not.installed").isEmpty())
    }

    @Test
    fun savedSkillsAreOfferedToTheTaskThatMatchesThem() {
        val list = SkillList(MemoryStorage())
        list.add("查看学习通未交作业", "学习通 作业 未交", PACKAGE, listOf("点击「我的」", "点击「作业」", "点击「未完成」"))

        val guides = SkillSelector.select("看看学习通有没有没交的作业", listOf(PACKAGE), list.skills)

        assertEquals(listOf("查看学习通未交作业"), guides.map { it.name })
        assertEquals(listOf("点击「我的」", "点击「作业」", "点击「未完成」"), guides.single().steps)
    }

    @Test
    fun aDeletedSkillIsNoLongerOffered() {
        val list = SkillList(MemoryStorage())
        val skill = checkNotNull(list.add("查看成绩", "成绩 查询", PACKAGE, STEP))

        list.delete(skill.id)

        assertTrue(SkillSelector.select("查询成绩", listOf(PACKAGE), list.skills).isEmpty())
    }

    @Test
    fun unreadableStorageStartsEmptyInsteadOfCrashing() {
        val list = SkillList(MemoryStorage(initial = "这不是技能列表的内容"))

        assertTrue(list.skills.isEmpty())
        val skill = checkNotNull(list.add("一", "一", PACKAGE, STEP))
        assertEquals(1L, skill.id)
    }

    @Test
    fun emptyStorageStartsEmpty() {
        assertTrue(SkillList(MemoryStorage(initial = null)).skills.isEmpty())
    }

    @Test
    fun skillsWrittenByAnOlderVersionWithoutTheNextNumberAreStillRead() {
        // 最初版本的存储只有技能数组，没有下一个编号。
        val legacy = """[{"id":1,"name":"旧技能","trigger":"成绩 查询","appPackage":"$PACKAGE","steps":["点击「我的」"],"notes":""}]"""
        val storage = MemoryStorage(initial = legacy)

        val list = SkillList(storage)

        assertEquals(1, list.skills.size)
        assertEquals("旧技能", list.skills.single().name)
        // 旧数据没有记录下一个编号，按已有编号之后继续，不能与旧技能重复。
        val added = checkNotNull(list.add("新技能", "新", PACKAGE, STEP))
        assertTrue(added.id > list.skills.first().id)
    }

    @Test
    fun writingHappensOnEveryChange() {
        val storage = MemoryStorage()
        val list = SkillList(storage)

        list.add("一", "一", PACKAGE, STEP)
        list.add("二", "二", PACKAGE, STEP)
        list.delete(1)

        assertEquals(3, storage.writes)
        assertEquals(listOf(2L), SkillList(storage).skills.map { it.id })
    }

    private class MemoryStorage(
        initial: String? = null,
    ) : SkillStorage {
        private var value = initial
        var writes = 0

        override fun read(): String? = value

        override fun write(value: String) {
            writes++
            this.value = value
        }
    }

    private companion object {
        const val PACKAGE = "com.example.app"
        val STEP = listOf("点击「我的」")
    }
}
