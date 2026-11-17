package xyz.her3.enco.core.agent

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.DeviceController
import xyz.her3.enco.core.api.ScreenElement

enum class TaskPhase {
    PLANNING,
    OPERATING,
    REFLECTING,
    REPLANNING,
}

class Orchestrator(
    private val device: DeviceController,
    private val planner: Planner? = null,
    private val reflector: Reflector = Reflector(),
) {
    suspend fun run(
        goal: String,
        decide: suspend (system: String, input: String) -> String,
        onStep: (Int) -> Unit = {},
        afterAction: suspend () -> Unit = {},
        onAction: (targetLabel: String?) -> Unit = {},
        onPhase: (TaskPhase, Int) -> Unit = { _, _ -> },
    ): TaskResult {
        val operator = PhoneOperator(device)
        var goals = emptyList<Subgoal>()
        var index = 0
        var replans = 0
        var planFeedback = ""
        var feedback = ""
        var previousAction: Boolean? = null
        var rejected = 0
        val recent = ArrayDeque<List<ScreenElement>>()
        repeat(40) { attempt ->
            currentCoroutineContext().ensureActive()
            val screen = device.observe() ?: return TaskResult.ScreenUnavailable
            if (screen.requiresTakeover) return TaskResult.TakeOver
            if (screen.elements.isEmpty()) return TaskResult.ScreenUnavailable

            val step = attempt + 1
            if (planner != null) {
                reflector.verifiedNavigation(goal, screen)?.let { title ->
                    onPhase(TaskPhase.REFLECTING, step)
                    return TaskResult.Finished(true, "已打开「$title」设置页面。")
                }
            }
            previousAction?.let { performed ->
                onPhase(TaskPhase.REFLECTING, step - 1)
                when (reflector.afterAction(performed, screen.elements, recent)) {
                    Reflection.STALLED -> {
                        planFeedback = "界面重复出现，当前路径没有进展。"
                    }

                    Reflection.REJECTED -> {
                        rejected++
                        if (rejected >= 3) planFeedback = "当前路径的动作多次未执行。"
                        feedback = "上一步未执行，目标可能已变化。请根据当前界面选择。"
                    }

                    Reflection.UNCHANGED -> {
                        rejected = 0
                    }

                    Reflection.CHANGED -> {
                        rejected = 0
                    }
                }
            }
            previousAction = null

            if (goals.isEmpty() || planFeedback.isNotEmpty()) {
                if (planFeedback.isNotEmpty()) {
                    if (planner == null || replans >= 2) return TaskResult.Stalled
                    replans++
                }
                onPhase(if (replans == 0) TaskPhase.PLANNING else TaskPhase.REPLANNING, step)
                goals =
                    if (planner == null) {
                        listOf(Subgoal(goal, ""))
                    } else {
                        planner.plan(goal, screen, planFeedback) ?: return TaskResult.InvalidReply
                    }
                index = 0
                recent.clear()
                rejected = 0
                feedback = planFeedback
                planFeedback = ""
            }

            val subgoal = goals[index]
            val final = index == goals.lastIndex
            onPhase(TaskPhase.OPERATING, step)
            onStep(step)
            when (val action = operator.choose(screen, goal, subgoal, feedback, decide) ?: return TaskResult.InvalidReply) {
                is Action.Finish -> {
                    if (!action.success && (planner == null || replans >= 2)) return TaskResult.Finished(false, action.summary)
                    if (action.success) {
                        onPhase(TaskPhase.REFLECTING, step)
                        if (reflector.verify(goal, subgoal, screen, final)) {
                            if (final) return TaskResult.Finished(true, action.summary)
                            index++
                            feedback = "上一个子目标已核验。继续当前子目标。"
                            recent.clear()
                            rejected = 0
                            return@repeat
                        }
                    }
                    planFeedback = if (action.success) "可见证据不足，无法核验刚才宣称的结果。" else "执行者未能完成当前子目标。"
                }

                Action.TakeOver -> {
                    return TaskResult.TakeOver
                }

                else -> {
                    if (!operator.allows(screen, action)) return TaskResult.TakeOver
                    val label = (action as? Action.Tap)?.let { tap -> screen.elements.first { it.id == tap.target }.label }
                    onAction(label)
                    currentCoroutineContext().ensureActive()
                    previousAction = device.perform(screen, action)
                    feedback =
                        if (label == null) {
                            "上一步已滚动。根据新界面检查结果。"
                        } else {
                            "上一步已点击「$label」。根据新界面检查结果。"
                        }
                    if (recent.size == 5) recent.removeFirst()
                    recent.addLast(screen.elements)
                    afterAction()
                }
            }
        }
        return TaskResult.StepLimit
    }
}
