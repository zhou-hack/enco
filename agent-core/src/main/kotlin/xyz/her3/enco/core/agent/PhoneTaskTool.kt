package xyz.her3.enco.core.agent

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.core.protocol.encoJson

data class PhoneTaskRequest(
    val goal: String,
    val apps: List<String>,
) : java.io.Serializable

object PhoneTaskTool {
    const val NAME = "phone_control"
    const val MAX_GOAL_LENGTH = 500
    private val preamble = Regex("^(?:(?:请(?:你)?|帮我|麻烦(?:你)?|给我|please\\b)\\s*)+", RegexOption.IGNORE_CASE)
    private val requiresExplicitApproval =
        Regex(
            "发送|傳送|提交|删除|刪除|清空|清除|重置|发布|發布|付款|支付|购买|購買|转账|轉帳|授权|授權|安装|安裝|卸载|卸載|密码|密碼|验证码|驗證碼|" +
                "\\b(?:send|submit|delete|erase|reset|publish|pay|purchase|transfer|grant|install|uninstall|password|passcode|otp)\\b",
            RegexOption.IGNORE_CASE,
        )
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

    fun countdownSeconds(
        goal: String,
        packageName: String,
        appLabel: String,
    ): Int? {
        val target = listOf(packageName, appLabel).distinct().joinToString("|", transform = Regex::escape)
        val openPrefix = Regex("^(?:打开|開啟|open)\\s*(?:$target)\\s*[,，]\\s*", RegexOption.IGNORE_CASE)
        val appSuffix = Regex("\\s+(?:in|using)\\s+(?:$target)$", RegexOption.IGNORE_CASE)
        val command =
            goal
                .trim()
                .trimEnd('。', '.', '！', '!')
                .trimEnd()
                .replaceFirst(preamble, "")
                .replaceFirst(openPrefix, "")
                .replace(appSuffix, "")
        val duration = chineseCountdown.matchEntire(command) ?: englishCountdown.matchEntire(command) ?: return null
        val multiplier =
            when (duration.groupValues[2].lowercase()) {
                "小时", "小時", "hour", "hours" -> 3_600
                "分钟", "分鐘", "分", "minute", "minutes" -> 60
                else -> 1
            }
        return (duration.groupValues[1].toInt() * multiplier).takeIf { it in 1..86_400 }
    }

    private val chineseCountdown =
        Regex(
            """(?:设置并启动|设定并启动|启动|啟動|开启|開啟|开始|開始|开|開)\s*(?:一个|一個)?\s*([0-9]{1,5})\s*(小时|小時|分钟|分鐘|分|秒钟|秒鐘|秒)\s*(?:的)?\s*(?:倒计时|倒計時|计时器|計時器)""",
        )
    private val englishCountdown =
        Regex("""start\s+(?:an?\s+|one\s+)?([0-9]{1,5})[\s-]+(hours?|minutes?|seconds?)\s+(?:countdown|timer)""", RegexOption.IGNORE_CASE)

    fun automaticStartGoal(
        original: String,
        request: PhoneTaskRequest,
    ): String? {
        val goal = original.trim()
        val target = request.apps.singleOrNull()?.let { Regex.escape(it) } ?: return null
        if (!validGoal(goal) || '\n' in goal || AppActionGuard.prohibited(goal) ||
            requiresExplicitApproval.containsMatchIn(goal)
        ) {
            return null
        }
        val command = goal.replaceFirst(preamble, "")
        val matchesTarget =
            Regex(
                "^(?:(?:打开|開啟|启动|啟動)\\s*$target(?=\\s|[，,。.!、；;：:]|$|的|搜索|搜尋|查|看|进入|切换)|" +
                    "(?:open|launch|start)\\s+$target(?![\\p{L}\\p{N}_.])|" +
                    "(?:在|用)\\s*$target\\s*(?:里|中|上)?\\s*(?:搜索|搜尋|查找|查詢|查询|查看|看看|计算|計算))",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(command)
        return goal.takeIf { matchesTarget }
    }
}
