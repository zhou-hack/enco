package xyz.her3.enco.core.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.DeviceController
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.guard.SettingsGuard
import xyz.her3.enco.core.protocol.parseAction

sealed interface TaskResult {
    data class Finished(
        val success: Boolean,
        val summary: String,
    ) : TaskResult

    data object TakeOver : TaskResult

    data object ScreenUnavailable : TaskResult

    data object InvalidReply : TaskResult

    data object Stalled : TaskResult

    data object DeviceTimeout : TaskResult

    data object StepLimit : TaskResult
}

class PhoneOperator(
    private val device: DeviceController,
) {
    suspend fun run(
        goal: String,
        decide: suspend (system: String, input: String) -> String,
        onStep: (Int) -> Unit = {},
        afterAction: suspend () -> Unit = {},
        onAction: (targetLabel: String?) -> Unit = {},
    ): TaskResult = Orchestrator(device).run(goal, decide, onStep, afterAction, onAction)

    internal suspend fun choose(
        screen: Observation,
        goal: String,
        subgoal: Subgoal,
        feedback: String,
        decide: suspend (String, String) -> String,
    ): Action? {
        var note = feedback
        repeat(3) {
            val input =
                buildJsonObject {
                    put("task_goal", goal)
                    put("goal", subgoal.goal)
                    put("evidence_expected", subgoal.evidence)
                    put("previous_step", note)
                    put(
                        "screen_data",
                        JsonArray(
                            screen.elements.map { element ->
                                buildJsonObject {
                                    put("id", element.id)
                                    put("label", JsonPrimitive(element.label.takeIf(::isSettingsEvidence).orEmpty()))
                                    put("tap", element.canTap && SettingsGuard.canTap(element.label))
                                    put("scroll_forward", element.canScrollForward)
                                    put("scroll_backward", element.canScrollBackward)
                                }
                            },
                        ),
                    )
                }
            parseAction(decide(prompt, input.toString()))?.let { return it }
            note = "上次回复不符合动作协议。请只返回一个合法的 JSON 对象。"
        }
        return null
    }

    internal fun allows(
        screen: Observation,
        action: Action,
    ): Boolean =
        when (action) {
            is Action.Tap -> {
                screen.elements.any {
                    it.id == action.target && it.canTap && SettingsGuard.canTap(it.label)
                }
            }

            is Action.Scroll -> {
                screen.elements.any {
                    it.id == action.target && if (action.forward) it.canScrollForward else it.canScrollBackward
                }
            }

            else -> {
                false
            }
        }

    private companion object {
        val prompt =
            checkNotNull(PhoneOperator::class.java.getResource("/prompts/phone-operator.md"))
                .readText()
    }
}
