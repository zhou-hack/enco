package xyz.her3.enco.core.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.protocol.encoJson

@Serializable
data class AppPlan(
    val subgoals: List<AppSubgoal>,
)

@Serializable
data class AppSubgoal(
    val goal: String,
    val evidence: String,
)

class AppPlanner(
    private val model: LlmClient,
) {
    suspend fun plan(
        goal: String,
        apps: Map<String, String>,
    ): AppPlan? {
        val input =
            buildJsonObject {
                put("goal", goal)
                put("approved_apps", encoJson.encodeToJsonElement(apps))
            }.toString()
        var correction = ""
        repeat(3) {
            val reply = model.agentReply(prompt, input + correction)
            val plan = decodeAgentReply<AppPlan>(reply)
            if (plan != null && plan.subgoals.size in 1..4 && plan.subgoals.distinct().size == plan.subgoals.size &&
                plan.subgoals.all {
                    it.goal.isNotBlank() && it.goal.length <= 240 && it.evidence.isNotBlank() && it.evidence.length <= 240
                }
            ) {
                return plan
            }
            correction = "\n上次回复无效。只返回一个 plan JSON 对象，包含 1 到 4 个不同的 subgoals；每项只有 goal 和 evidence。"
        }
        return null
    }

    private companion object {
        val prompt = checkNotNull(AppPlanner::class.java.getResource("/prompts/app-planner.md")).readText()
    }
}
