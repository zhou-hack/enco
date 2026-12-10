package xyz.her3.enco.core.demo

import kotlinx.serialization.Serializable
import xyz.her3.enco.core.api.Skill

/** 交给操作者的技能参考。 */
@Serializable
data class SkillGuide(
    val name: String,
    val trigger: String,
    val steps: List<String>,
    val notes: String,
)

/**
 * 为一次手机任务挑选可以参考的技能。
 *
 * 技能按触发词和任务目标的相关程度挑选：触发词在目标里出现得越多越靠前。
 * 一个触发词都没命中的技能不提供，避免把无关步骤塞进上下文。
 */
object SkillSelector {
    /** 最多提供的技能数，控制每次请求的上下文长度。 */
    const val MAX_SKILLS = 2

    private const val MAX_STEP_LENGTH = 120
    private const val MAX_STEPS = 30

    fun select(
        goal: String,
        appPackages: Collection<String>,
        skills: List<Skill>,
    ): List<SkillGuide> =
        skills
            .asSequence()
            .filter { it.appPackage in appPackages && it.steps.isNotEmpty() }
            .mapNotNull { skill ->
                val hits = relevance(goal, skill.trigger)
                val required = if (keywords(skill.trigger).size <= 1) 1 else (keywords(skill.trigger).size + 1) / 2
                if (hits >= maxOf(1, required)) skill to hits else null
            }.sortedByDescending { it.second }
            .take(MAX_SKILLS)
            .map { (skill, _) ->
                SkillGuide(
                    name = skill.name,
                    trigger = skill.trigger,
                    steps = skill.steps.map { it.take(MAX_STEP_LENGTH) }.take(MAX_STEPS),
                    notes = skill.notes.take(300),
                )
            }.toList()

    /** 触发词在目标里命中的个数。触发词用空白或逗号分隔。 */
    internal fun relevance(
        goal: String,
        trigger: String,
    ): Int {
        val keywords = keywords(trigger)
        if (keywords.isEmpty()) return 0
        return keywords.count { goal.contains(it, ignoreCase = true) }
    }

    private fun keywords(trigger: String): List<String> =
        trigger
            .split(Regex("[\\s,，、;；]+"))
            .map(String::trim)
            .filter { it.length >= 2 }
}
