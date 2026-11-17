package xyz.her3.enco.core.agent

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.core.protocol.parseAction
import java.util.Base64

class AppOperator(
    private val model: LlmClient,
) {
    suspend fun run(
        goal: String,
        apps: Map<String, String>,
        launch: suspend (String) -> Boolean,
        observe: suspend () -> Observation?,
        perform: suspend (Observation, Action, Boolean) -> Boolean,
        confirm: suspend (Observation, Action) -> Boolean,
        onStep: (Int) -> Unit = {},
        settle: suspend () -> Unit = { delay(650) },
        onReplan: (Int) -> Unit = {},
    ): TaskResult {
        if (AppActionGuard.prohibited(goal)) return TaskResult.TakeOver
        var active = apps.keys.firstOrNull() ?: return TaskResult.ScreenUnavailable
        if (!launch(active)) return TaskResult.ScreenUnavailable
        settle()
        var unavailable = 0
        var unchanged = 0
        var previous: List<AppElement>? = null
        var beforeChange: List<AppElement>? = null
        var previousAction: Action? = null
        var lastTargetLabel: String? = null
        var feedback = ""
        repeat(40) { index ->
            currentCoroutineContext().ensureActive()
            onStep(index + 1)
            val screen = observe()
            if (screen == null || screen.packageName != active) {
                if (++unavailable >= 3) return TaskResult.ScreenUnavailable
                settle()
                return@repeat
            }
            unavailable = 0
            if (AppActionGuard.protectedScreen(screen)) return TaskResult.TakeOver
            val elements = elements(screen)
            val sameScreen = elements.isNotEmpty() && elements == previous
            unchanged = if (sameScreen) unchanged + 1 else 0
            if (!sameScreen) beforeChange = previous
            previous = elements
            if (unchanged >= 3) {
                val result = choose(goal, apps, screen, elements, feedback, finalizing = true, beforeChange = beforeChange)
                return if (result is Action.Finish) TaskResult.Finished(result.success, result.summary) else TaskResult.Stalled
            }
            val reconsider = unchanged == 2
            val action =
                if (reconsider) {
                    onReplan(index + 1)
                    choose(goal, apps, screen, elements, feedback, replanning = true, lastTargetLabel = lastTargetLabel)
                } else {
                    choose(goal, apps, screen, elements, feedback)
                } ?: return TaskResult.InvalidReply
            val repeatedAction = sameScreen && action == previousAction
            previousAction = action
            if (
                repeatedAction &&
                action is Action.Tap &&
                screen.elements.firstOrNull { it.id == action.target }?.canEdit == true
            ) {
                feedback = "该输入框已点击且画面未变化，不要再次点击。现在直接使用 type 输入目标文字。"
                settle()
                return@repeat
            }
            when (action) {
                is Action.Finish -> {
                    return TaskResult.Finished(action.success, action.summary)
                }

                Action.TakeOver, is Action.TakeOverRequest -> {
                    return TaskResult.TakeOver
                }

                is Action.AskUser -> {
                    return TaskResult.Finished(false, action.question)
                }

                is Action.Wait -> {
                    delay(action.ms.coerceAtMost(2_000).toLong())
                }

                is Action.Launch -> {
                    if (action.app !in apps) {
                        feedback = "该应用未获本次授权。只可打开 approved_apps 列出的包名。"
                        return@repeat
                    }
                    if (action.app == active || !launch(action.app)) {
                        feedback = "未切换应用。查看当前画面后再选动作。"
                    } else {
                        active = action.app
                        previous = null
                        lastTargetLabel = null
                        feedback = "已切换应用，观察新画面。"
                    }
                }

                else -> {
                    val decision = AppActionGuard.decide(screen, action)
                    when (decision) {
                        AppActionDecision.TAKE_OVER -> {
                            return TaskResult.TakeOver
                        }

                        AppActionDecision.INVALID -> {
                            feedback = "动作不可用。请根据观察选择一个有效动作。"
                            return@repeat
                        }

                        AppActionDecision.REVIEW -> {
                            if (!confirm(screen, action)) return TaskResult.Finished(false, "已取消此操作。")
                        }

                        AppActionDecision.ALLOW -> {}
                    }
                    currentCoroutineContext().ensureActive()
                    val applied = perform(screen, action, decision == AppActionDecision.REVIEW)
                    lastTargetLabel = AppActionGuard.target(screen, action)?.label
                    feedback = if (applied) "上一步已执行，核对新画面。" else "上一步未执行或画面已变化，请重新观察。"
                }
            }
            settle()
        }
        return TaskResult.StepLimit
    }

    private suspend fun choose(
        goal: String,
        apps: Map<String, String>,
        screen: Observation,
        elements: List<AppElement>,
        feedback: String,
        finalizing: Boolean = false,
        beforeChange: List<AppElement>? = null,
        replanning: Boolean = false,
        lastTargetLabel: String? = null,
    ): Action? {
        val input =
            buildJsonObject {
                put("goal", goal)
                put("package", screen.packageName)
                put("approved_apps", encoJson.encodeToJsonElement(apps))
                put("screen_data", JsonArray(elements.map { encoJson.encodeToJsonElement(it) }))
                if (finalizing && beforeChange != null) {
                    put("screen_before_change", encoJson.encodeToJsonElement(beforeChange))
                }
                if (replanning) {
                    put("replan", true)
                    put("last_target_data", lastTargetLabel)
                }
                put("feedback", feedback)
            }.toString()
        val system = if (finalizing) resultPrompt else prompt
        var showImage = finalizing || replanning || elements.isEmpty()
        var correction = ""
        repeat(3) {
            val shot = screen.screenshot.takeIf { showImage }
            val parts =
                buildList {
                    add(LlmPart.Text(input + correction))
                    if (shot != null) {
                        val encoded = Base64.getEncoder().encodeToString(shot.bytes)
                        add(LlmPart.Image("data:${shot.mimeType};base64,$encoded"))
                    }
                }
            val reply = StringBuilder()
            model.stream(listOf(LlmMessage(LlmRole.SYSTEM, system), LlmMessage(LlmRole.USER, parts))).collect { chunk ->
                check(chunk.length <= 8192 - reply.length) { "手机动作回复长度超限" }
                reply.append(chunk)
            }
            val value = reply.toString()
            val action = parseAction(value)
            if (action != null && (!finalizing || action is Action.Finish)) return action
            if (!showImage && screen.screenshot != null && decodeAgentReply<Inspection>(value)?.action == "inspect_image") {
                showImage = true
            } else {
                correction =
                    if (finalizing) {
                        "\n请只返回一个 finish JSON 对象。"
                    } else {
                        "\n上次动作无效。只返回协议中的一个 JSON 对象。"
                    }
            }
        }
        return null
    }

    private fun elements(screen: Observation): List<AppElement> =
        screen.elements.map {
            AppElement(it.id, it.label, it.canTap, it.canEdit, it.canScrollForward, it.canScrollBackward, it.canLongPress)
        }

    @Serializable
    private data class AppElement(
        val id: Int,
        val label: String,
        val tap: Boolean,
        val edit: Boolean,
        val scrollForward: Boolean,
        val scrollBackward: Boolean,
        val longPress: Boolean,
    )

    @Serializable
    private data class Inspection(
        val action: String,
    )

    private companion object {
        val prompt = checkNotNull(AppOperator::class.java.getResource("/prompts/app-operator.md")).readText()
        val resultPrompt = checkNotNull(AppOperator::class.java.getResource("/prompts/app-result.md")).readText()
    }
}
