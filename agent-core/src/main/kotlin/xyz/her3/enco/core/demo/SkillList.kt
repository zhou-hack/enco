package xyz.her3.enco.core.demo

import kotlinx.serialization.Serializable
import xyz.her3.enco.core.api.Skill
import xyz.her3.enco.core.protocol.encoJson

/** 技能列表在磁盘上的存放形式。实现方决定存在哪里。 */
interface SkillStorage {
    /**
     * 读取保存的内容。没有保存过、或者内容读不懂时返回 null。
     */
    fun read(): String?

    /** 写入内容。 */
    fun write(value: String)
}

/** 保存到磁盘上的技能。 */
@Serializable
private data class StoredSkills(
    val nextId: Long,
    val skills: List<Skill>,
)

/**
 * 保存在本机的技能列表，不依赖 Android。
 *
 * 每个技能的编号只增不减：删除技能不会让它的编号被之后保存的技能重新使用。
 */
class SkillList(
    private val storage: SkillStorage,
) {
    private var state = load()

    /** 当前保存的全部技能。 */
    val skills: List<Skill> get() = state.skills

    /**
     * 新增一个技能，返回带新编号的技能。
     *
     * 名称或触发词为空、步骤少于一步时不保存，返回 null。
     */
    fun add(
        name: String,
        trigger: String,
        appPackage: String,
        steps: List<String>,
        notes: String = "",
    ): Skill? {
        val trimmedName = name.trim()
        val trimmedTrigger = trigger.trim()
        val cleanedSteps = steps.map(String::trim).filter(String::isNotEmpty)
        if (trimmedName.isEmpty() || trimmedTrigger.isEmpty() || cleanedSteps.isEmpty()) return null
        val skill =
            Skill(
                id = state.nextId,
                name = trimmedName,
                trigger = trimmedTrigger,
                appPackage = appPackage,
                steps = cleanedSteps,
                notes = notes.trim(),
            )
        commit(state.copy(nextId = state.nextId + 1, skills = state.skills + skill))
        return skill
    }

    /** 删除一个技能。编号不存在时返回 false。 */
    fun delete(id: Long): Boolean {
        val remaining = state.skills.filterNot { it.id == id }
        if (remaining.size == state.skills.size) return false
        commit(state.copy(skills = remaining))
        return true
    }

    /** 找出适用于某个应用的技能。 */
    fun forPackage(appPackage: String): List<Skill> =
        state.skills.filter { it.appPackage == appPackage && it.steps.isNotEmpty() && it.trigger.isNotBlank() }

    private fun commit(next: StoredSkills) {
        state = next
        storage.write(encoJson.encodeToString(next))
    }

    private fun load(): StoredSkills =
        try {
            val stored = storage.read() ?: return StoredSkills(1, emptyList())
            // 最初的版本只保存技能数组，没有记录下一个编号。这些数据要能继续使用。
            val storedFormat = runCatching { encoJson.decodeFromString<StoredSkills>(stored) }.getOrNull()
            storedFormat ?: legacySkills(stored)
        } catch (error: Exception) {
            StoredSkills(1, emptyList())
        }

    /** 读取最初版本保存的格式：只有技能数组。下一个编号接在已有编号之后。 */
    private fun legacySkills(stored: String): StoredSkills {
        val skills = encoJson.decodeFromString<List<Skill>>(stored)
        return StoredSkills((skills.maxOfOrNull { it.id } ?: 0L) + 1L, skills)
    }
}
