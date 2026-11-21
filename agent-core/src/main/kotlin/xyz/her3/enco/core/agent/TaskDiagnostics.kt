package xyz.her3.enco.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.protocol.encoJson

/** 单个阶段只记录结构化结果，不包含屏幕文字或模型原始回复。 */
data class TaskDiagnosticEvent(
    val step: Int,
    val stage: String,
    val outcome: String,
    val durationMillis: Long,
    val detail: String? = null,
)

class TaskRunDiagnostics {
    private val events = mutableListOf<TaskDiagnosticEvent>()

    fun record(event: TaskDiagnosticEvent) {
        events += event
    }

    fun summary(
        runId: String,
        goal: String,
        apps: Map<String, String>,
        stage: String,
        steps: Int,
        totalMillis: Long,
        endReason: String,
        lastAction: String?,
    ): String {
        val phaseDurations =
            events
                // 首块事件是延迟采样，end 才包含一次请求的完整耗时，不能重复累加。
                .filterNot { it.stage == "model" && it.outcome == "first_chunk" }
                .groupBy { it.stage }
                .mapValues { (_, values) -> values.sumOf { it.durationMillis } }
        val phaseOutcomes =
            events
                .groupBy { it.stage }
                .mapValues { (_, values) -> values.groupingBy { it.outcome }.eachCount() }
        return buildJsonObject {
            put("run_id", runId)
            put("goal", goal)
            put("apps", encoJson.encodeToJsonElement(apps))
            put("stage", stage)
            put("steps", steps)
            put("total_ms", totalMillis)
            put("phase_ms", JsonObject(phaseDurations.mapValues { (_, value) -> encoJson.encodeToJsonElement(value) }))
            put(
                "phase_outcomes",
                JsonObject(
                    phaseOutcomes.mapValues { (_, outcomes) ->
                        JsonObject(outcomes.mapValues { (_, count) -> encoJson.encodeToJsonElement(count) })
                    },
                ),
            )
            put("end_reason", endReason)
            put("last_action", lastAction)
            put("event_count", events.size)
        }.toString()
    }
}
