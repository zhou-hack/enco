package xyz.her3.enco.core.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.Skill

class SkillSelectorTest {
    @Test
    fun offersSkillWhenMostTriggerWordsMatch() {
        val skill = skill("查看学习通未交作业", "学习通 作业 未交", "com.chaoxing.mobile")

        val guides = SkillSelector.select("看看学习通有没有没交的作业", listOf("com.chaoxing.mobile"), listOf(skill))

        assertEquals(listOf("查看学习通未交作业"), guides.map { it.name })
        assertEquals(skill.steps, guides.single().steps)
    }

    @Test
    fun withholdsSkillWhenLessThanHalfOfTriggerWordsMatch() {
        // 4 个触发词只命中 1 个，不到一半，不提供。
        val skill = skill("查看学习通未交作业", "学习通 作业 未交 截止", "com.chaoxing.mobile")

        val guides = SkillSelector.select("打开学习通", listOf("com.chaoxing.mobile"), listOf(skill))

        assertTrue(guides.isEmpty())
    }

    @Test
    fun matchingByWordsAloneCannotTellSimilarTasksApart() {
        // 词频匹配只知道哪些词命中了，分不清「提交作业」和「查看未交作业」。
        // 这里命中 2 个，正好过半，所以技能会被提供；是否适用要由操作者对照画面判断。
        val skill = skill("查看学习通未交作业", "学习通 作业 未交 截止", "com.chaoxing.mobile")

        val guides = SkillSelector.select("在学习通提交作业", listOf("com.chaoxing.mobile"), listOf(skill))

        assertEquals(1, guides.size)
    }

    @Test
    fun withholdsSkillWhenNoTriggerWordMatches() {
        val skill = skill("查看成绩", "成绩 查询", "com.chaoxing.mobile")

        assertTrue(SkillSelector.select("打开设置调低亮度", listOf("com.chaoxing.mobile"), listOf(skill)).isEmpty())
    }

    @Test
    fun withholdsSkillForAnotherApp() {
        val skill = skill("查看成绩", "成绩 查询", "com.other.app")

        assertTrue(SkillSelector.select("查询成绩", listOf("com.chaoxing.mobile"), listOf(skill)).isEmpty())
    }

    @Test
    fun acceptsSingleWordTriggerWhenThatWordMatches() {
        val skill = skill("查成绩", "成绩", "com.chaoxing.mobile")

        assertEquals(1, SkillSelector.select("帮我查一下成绩", listOf("com.chaoxing.mobile"), listOf(skill)).size)
    }

    @Test
    fun skipsSkillWithoutSteps() {
        val skill = skill("空技能", "成绩 查询", "com.chaoxing.mobile").copy(steps = emptyList())

        assertTrue(SkillSelector.select("查询成绩", listOf("com.chaoxing.mobile"), listOf(skill)).isEmpty())
    }

    @Test
    fun skipsSkillWithBlankTrigger() {
        val skill = skill("无触发词", "  ", "com.chaoxing.mobile")

        assertTrue(SkillSelector.select("查询成绩", listOf("com.chaoxing.mobile"), listOf(skill)).isEmpty())
    }

    @Test
    fun prefersTheMoreRelevantSkillAndCapsTheCount() {
        val first = skill("查作业", "作业 未交", PACKAGE)
        val second = skill("查成绩", "成绩 查询", PACKAGE)
        val third = skill("查课表", "课表 查看", PACKAGE)

        val goals = SkillSelector.select("作业 成绩 课表 都看看", listOf(PACKAGE), listOf(first, second, third))

        assertEquals(SkillSelector.MAX_SKILLS, goals.size)
    }

    @Test
    fun truncatesLongSteps() {
        val skill = skill("长步骤", "成绩 查询", PACKAGE, steps = listOf("很".repeat(300)))

        val steps = SkillSelector.select("查询成绩", listOf(PACKAGE), listOf(skill)).single().steps

        assertEquals(120, steps.single().length)
    }

    @Test
    fun matchesTriggerWordsIgnoringCase() {
        val skill = skill("Gmail 回复", "Gmail reply", "com.google.android.gm")

        assertEquals(1, SkillSelector.select("reply in gmail", listOf("com.google.android.gm"), listOf(skill)).size)
    }

    private fun skill(
        name: String,
        trigger: String,
        appPackage: String,
        steps: List<String> = listOf("点击「我的」", "点击「成绩」"),
    ): Skill = Skill(name = name, trigger = trigger, appPackage = appPackage, steps = steps)

    private companion object {
        const val PACKAGE = "com.example.app"
    }
}
