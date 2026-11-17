package xyz.her3.enco.core.agent

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.protocol.encoJson

data class PhoneTaskRequest(
    val goal: String,
    val apps: List<String>,
) : java.io.Serializable

object PhoneTaskTool {
    const val NAME = "phone_control"
    const val MAX_GOAL_LENGTH = 500
    val prompt: String =
        checkNotNull(PhoneTaskTool::class.java.getResource("/prompts/chat.md")).readText()

    val parameters: JsonObject =
        buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("goal", buildJsonObject { put("type", "string") })
                    put(
                        "apps",
                        buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("description", "本次要操作的已安装应用名称或包名，按打开顺序列出。")
                        },
                    )
                },
            )
            put(
                "required",
                buildJsonArray {
                    add(JsonPrimitive("apps"))
                    add(JsonPrimitive("goal"))
                },
            )
            put("additionalProperties", false)
        }

    fun parse(
        name: String,
        arguments: String,
    ): PhoneTaskRequest? {
        if (name != NAME) return null
        val input =
            try {
                encoJson.parseToJsonElement(arguments) as? JsonObject ?: return null
            } catch (_: SerializationException) {
                return null
            }
        if (input.keys != setOf("goal", "apps")) return null
        val goal = (input["goal"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        val values = input["apps"] as? JsonArray ?: return null
        val apps = values.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim() ?: return null }
        if (!validGoal(goal) || !validApps(apps)) return null
        return PhoneTaskRequest(goal, apps.distinct())
    }

    fun validApps(apps: List<String>): Boolean =
        apps.size in 1..6 && apps.all { it.isNotBlank() && it.length <= 120 && it.none(Char::isISOControl) }

    fun validGoal(goal: String): Boolean =
        goal.isNotBlank() && goal.length <= MAX_GOAL_LENGTH && goal.none { it.isISOControl() && it != '\n' }
}
