package xyz.her3.enco.core.agent

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.protocol.encoJson

enum class PhoneTaskKind(
    internal val toolValue: String,
) {
    SETTINGS("settings"),
    WECHAT_NAVIGATION("wechat_navigation"),
    WECHAT_MESSAGE("wechat_message"),
    GMAIL_INBOX("gmail_inbox"),
    APP_CONTROL("app_control"),
}

enum class PhoneTaskPermission { FULL, IMPORTANT_ONLY }

data class PhoneTaskRequest(
    val kind: PhoneTaskKind,
    val goal: String,
    val apps: List<String> = emptyList(),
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
                    put(
                        "kind",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { PhoneTaskKind.entries.forEach { add(JsonPrimitive(it.toolValue)) } })
                        },
                    )
                    put("goal", buildJsonObject { put("type", "string") })
                    put(
                        "apps",
                        buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("description", "app_control 要操作的 App 名称或包名，按打开顺序列出。其他类型省略。")
                        },
                    )
                },
            )
            put(
                "required",
                buildJsonArray {
                    add(JsonPrimitive("kind"))
                    add(JsonPrimitive("goal"))
                },
            )
            put("additionalProperties", false)
        }

    fun parse(
        name: String,
        arguments: String,
        userText: String = "",
    ): PhoneTaskRequest? {
        if (name != NAME) return null
        val input =
            try {
                encoJson.parseToJsonElement(arguments) as? JsonObject ?: return null
            } catch (_: SerializationException) {
                return null
            }
        if (input.keys.any { it !in setOf("kind", "goal", "apps") }) return null
        val value = (input["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val kind = PhoneTaskKind.entries.firstOrNull { it.toolValue == value } ?: return null
        val goal = (input["goal"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        if (!validGoal(goal)) return null
        val apps =
            if (kind == PhoneTaskKind.APP_CONTROL) {
                val values = input["apps"] as? JsonArray ?: return null
                if (values.size !in 1..6) return null
                values
                    .map { value ->
                        (value as? JsonPrimitive)
                            ?.takeIf { it.isString }
                            ?.content
                            ?.trim()
                            ?.takeIf { it.length in 1..120 && it.none(Char::isISOControl) } ?: return null
                    }.distinct()
            } else {
                if ("apps" in input && (input["apps"] as? JsonArray)?.isEmpty() != true) return null
                emptyList()
            }
        val explicitGoal = userText.trim()
        val taskGoal =
            when {
                kind == PhoneTaskKind.SETTINGS && validGoal(explicitGoal) && SettingsPage.fromGoal(explicitGoal) != null -> {
                    explicitGoal
                }

                kind == PhoneTaskKind.GMAIL_INBOX && gmailTitlesOnly(explicitGoal) && !gmailTitlesOnly(goal) -> {
                    "$goal\n只看邮件标题。".takeIf(::validGoal) ?: goal
                }

                else -> {
                    goal
                }
            }
        return PhoneTaskRequest(kind, taskGoal, apps)
    }

    fun validGoal(goal: String): Boolean =
        goal.isNotBlank() && goal.length <= MAX_GOAL_LENGTH && goal.none { it.isISOControl() && it != '\n' }
}
