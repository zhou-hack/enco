package xyz.her3.enco.memory

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import xyz.her3.enco.core.api.Skill
import xyz.her3.enco.core.demo.SkillList
import xyz.her3.enco.core.demo.SkillStorage

/**
 * 保存在本机的技能。
 *
 * 增删、编号和格式的逻辑在 [SkillList] 里，那部分不依赖 Android，并有测试覆盖。
 * 这里只负责把 SharedPreferences 提供给它，以及在每次改动后更新对外发布的列表。
 */
internal class SkillStore(
    context: Context,
) {
    private val preferences = context.applicationContext.getSharedPreferences("skills", Context.MODE_PRIVATE)
    private val list =
        SkillList(
            object : SkillStorage {
                override fun read(): String? = preferences.getString(KEY, null)

                override fun write(value: String) {
                    if (!preferences.edit().putString(KEY, value).commit()) {
                        Log.w("enco.memory", "技能写入磁盘失败")
                    }
                }
            },
        )
    private val mutableSkills = MutableStateFlow(list.skills)

    /** 当前保存的全部技能。 */
    val skills = mutableSkills.asStateFlow()

    /**
     * 新增一个技能，返回带新编号的技能。
     *
     * 名称或触发词为空、步骤少于一步时不保存，返回 null。
     */
    suspend fun save(
        name: String,
        trigger: String,
        appPackage: String,
        steps: List<String>,
        notes: String = "",
    ): Skill? =
        withContext(Dispatchers.IO) {
            list.add(name, trigger, appPackage, steps, notes).also { refresh() }
        }

    /** 删除一个技能。编号不存在时返回 false。 */
    suspend fun delete(id: Long): Boolean =
        withContext(Dispatchers.IO) {
            list.delete(id).also { refresh() }
        }

    /** 找出适用于某个应用的技能。 */
    fun forPackage(appPackage: String): List<Skill> = list.forPackage(appPackage)

    private fun refresh() {
        mutableSkills.value = list.skills
        changes.update { it + 1 }
    }

    companion object {
        val changes = MutableStateFlow(0)
        private const val KEY = "skills"
    }
}
