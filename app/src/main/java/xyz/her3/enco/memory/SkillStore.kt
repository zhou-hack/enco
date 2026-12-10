package xyz.her3.enco.memory

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import xyz.her3.enco.core.api.Skill
import xyz.her3.enco.core.protocol.encoJson

/** 保存在本机的技能。 */
internal class SkillStore(
    context: Context,
) {
    private val preferences = context.applicationContext.getSharedPreferences("skills", Context.MODE_PRIVATE)
    private val mutableSkills = MutableStateFlow(load())

    /** 当前保存的全部技能。 */
    val skills = mutableSkills.asStateFlow()

    /** 新增一个技能，返回带新编号的技能。 */
    suspend fun save(
        name: String,
        trigger: String,
        appPackage: String,
        steps: List<String>,
        notes: String = "",
    ): Skill =
        withContext(Dispatchers.IO) {
            val current = mutableSkills.value
            val skill =
                Skill(
                    id = (current.maxOfOrNull { it.id } ?: 0L) + 1L,
                    name = name.trim(),
                    trigger = trigger.trim(),
                    appPackage = appPackage,
                    steps = steps,
                    notes = notes.trim(),
                )
            val updated = current + skill
            persist(updated)
            skill
        }

    suspend fun delete(id: Long): Boolean =
        withContext(Dispatchers.IO) {
            val current = mutableSkills.value
            val updated = current.filterNot { it.id == id }
            if (updated.size == current.size) return@withContext false
            persist(updated)
            true
        }

    /** 找出适用于某个应用的技能。 */
    fun forPackage(appPackage: String): List<Skill> =
        mutableSkills.value.filter {
            it.appPackage == appPackage && it.steps.isNotEmpty() && it.trigger.isNotBlank()
        }

    private fun persist(skills: List<Skill>) {
        preferences.edit().putString(KEY, encoJson.encodeToString(skills)).commit()
        mutableSkills.value = skills
    }

    private fun load(): List<Skill> =
        try {
            preferences.getString(KEY, null)?.let { encoJson.decodeFromString<List<Skill>>(it) }.orEmpty()
        } catch (error: Exception) {
            emptyList()
        }

    private companion object {
        const val KEY = "skills"
    }
}
