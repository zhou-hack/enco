package xyz.her3.enco.core.agent

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.Screenshot
import xyz.her3.enco.core.demo.SkillGuide
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.core.privacy.PrivacyRedactor
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.core.protocol.parseAction
import java.util.Base64

enum class AppPerformResult {
    DISPATCHED,
    OBSERVE_FAILED,
    APP_CHANGED,
    GUARD_REJECTED,
    TARGET_CHANGED,
    TARGET_AMBIGUOUS,
    IMAGE_CHANGED,
    DEVICE_FAILED,
    AUTOMATION_UNAVAILABLE,
    INJECTION_FAILED,
    DEVICE_EXCEPTION,
    DEVICE_UNKNOWN,
    DEVICE_QUEUE_TIMEOUT,
    DEVICE_TIMEOUT,
}

class AppOperator(
    private val model: LlmClient,
    private val onDiagnostic: (TaskDiagnosticEvent) -> Unit = {},
    private val planner: AppPlanner? = null,
    private val verifyFinish: Boolean = false,
    private val postActionPolls: Int = 1,
    private val actionTimeoutMs: Long = 0,
    private val preferText: Boolean = false,
    private val requireExternalConfirmation: Boolean = false,
    private val observeDispatchedAction: Boolean = false,
    private val alwaysIncludeScreenshot: Boolean = false,
    /** 用户示教保存的技能，作为参考路径提供给模型。 */
    private val skillGuides: List<SkillGuide> = emptyList(),
) {
    private var diagnosticStep = 0
    private var activePlan: AppPlan? = null
    private var lastActionOutcome: ActionOutcome? = null
    private val evidenceHistory = ArrayDeque<Evidence>()

    suspend fun verifyResult(
        goal: String,
        apps: Map<String, String>,
        screen: Observation,
    ): TaskResult {
        if (screen.packageName !in apps) return TaskResult.ScreenUnavailable
        if (AppActionGuard.protectedScreen(screen)) return TaskResult.TakeOver
        val result = choose(goal, apps, screen, elements(screen), "", "", finalizing = true)?.action
        return if (result is Action.Finish) TaskResult.Finished(result.success, result.summary) else TaskResult.InvalidReply
    }

    private fun report(
        stage: String,
        outcome: String,
        startedAt: Long,
        detail: String? = null,
    ) {
        onDiagnostic(
            TaskDiagnosticEvent(
                diagnosticStep,
                stage,
                outcome,
                (System.nanoTime() - startedAt) / 1_000_000,
                detail,
            ),
        )
    }

    suspend fun run(
        goal: String,
        apps: Map<String, String>,
        launch: suspend (String) -> Boolean,
        observe: suspend () -> Observation?,
        perform: suspend (Observation, Action) -> AppPerformResult,
        onStep: (Int) -> Unit = {},
        settle: suspend () -> Unit = { delay(650) },
        onReplan: (Int) -> Unit = {},
        actionChannel: () -> String? = { null },
    ): TaskResult {
        if (AppActionGuard.prohibited(goal)) {
            report("guard", "prohibited_goal", System.nanoTime())
            return TaskResult.TakeOver
        }
        activePlan = null
        lastActionOutcome = null
        evidenceHistory.clear()
        planner?.let {
            val planStarted = System.nanoTime()
            activePlan = it.plan(goal, apps)
            report("planner", if (activePlan == null) "fallback" else "valid", planStarted)
        }
        var active = apps.keys.firstOrNull() ?: return TaskResult.ScreenUnavailable
        val launchStarted = System.nanoTime()
        val launched =
            try {
                deviceCall { launch(active) }
            } catch (_: TimeoutCancellationException) {
                report("device", "launch_timeout", launchStarted, active)
                return TaskResult.DeviceTimeout
            }
        report("device", if (launched) "launch" else "launch_failed", launchStarted, active)
        if (!launched) return TaskResult.ScreenUnavailable
        settle()
        val needsGmailBody = "com.google.android.gm" in apps && latestMailGoal.containsMatchIn(goal)
        var sawGmailBody = false
        var unavailable = 0
        var unchanged = 0
        var previous: List<AppElement>? = null
        var beforeChange: List<AppElement>? = null
        var previousAction: Action? = null
        var lastTargetLabel: String? = null
        var feedback = ""
        var workingNotes = ""
        var protocolFailures = 0
        var inputRecoveryUsed = false
        var inputAlternativeRecoveryUsed = false
        val sideEffects = mutableMapOf<String, Int>()
        val rejectedReturns = mutableSetOf<String>()
        val resetHistory = ArrayDeque<Boolean>()
        val searchSubmissions = mutableMapOf<String, Int>()
        var lastSwitchFrom: String? = null
        var inputPreparations = 0
        var forcedInputRecovery = false
        var actionsInApp = 0
        var pendingScreen: Observation? = null
        var uncertainAction: Action? = null
        repeat(120) { index ->
            currentCoroutineContext().ensureActive()
            diagnosticStep = index + 1
            onStep(diagnosticStep)
            val observeStarted = System.nanoTime()
            val screen =
                pendingScreen?.also { pendingScreen = null } ?: try {
                    deviceCall(observe)
                } catch (_: TimeoutCancellationException) {
                    report("observe", "timeout", observeStarted)
                    return TaskResult.DeviceTimeout
                }
            report(
                "observe",
                when {
                    screen == null -> "unavailable"
                    screen.packageName != active -> "app_changed"
                    else -> "ok"
                },
                observeStarted,
                screen?.let {
                    "elements=${it.elements.size},identified=${it.elements.count { element ->
                        !element.resourceId.isNullOrBlank()
                    }}"
                },
            )
            if (screen == null || screen.packageName != active) {
                if (++unavailable >= 3) return TaskResult.ScreenUnavailable
                settle()
                return@repeat
            }
            unavailable = 0
            if (AppActionGuard.protectedScreen(screen)) {
                report("guard", "protected_screen", observeStarted)
                return TaskResult.TakeOver
            }
            if (needsGmailBody && !sawGmailBody && screen.packageName == "com.google.android.gm") {
                sawGmailBody = hasGmailMessageBody(screen)
            }
            val mailEvidenceReady = !needsGmailBody || sawGmailBody
            val elements = elements(screen)
            val lastEvidence = evidenceHistory.lastOrNull()
            if (elements.isNotEmpty() &&
                (lastEvidence == null || lastEvidence.packageName != screen.packageName || lastEvidence.elements != elements)
            ) {
                evidenceHistory.addLast(Evidence(screen.packageName, elements))
                while (evidenceHistory.size > 6) evidenceHistory.removeFirst()
            }
            val sameScreen = elements.isNotEmpty() && elements == previous
            unchanged = if (sameScreen) unchanged + 1 else 0
            if (!sameScreen) {
                beforeChange = previous
                inputRecoveryUsed = false
            }
            previous = elements
            val readOnlyEvidence = elements.filter { !it.tap && !it.edit && !it.scrollForward && !it.scrollBackward && !it.longPress }
            val hasNewReadOnlyEvidence =
                !sameScreen && beforeChange != null && readOnlyEvidence.isNotEmpty() &&
                    readOnlyEvidence !=
                    beforeChange.filter {
                        !it.tap && !it.edit && !it.scrollForward && !it.scrollBackward && !it.longPress
                    }
            val forceImage =
                previousAction != null &&
                    (!preferText || elements.count { it.label.isNotBlank() } < 6 || lastActionOutcome?.dispatch == DispatchStatus.UNKNOWN)
            if (unchanged >= 3 && !inputRecoveryUsed && previousAction is Action.Tap && screen.elements.any { it.canEdit }) {
                inputRecoveryUsed = true
                feedback = "输入框或其容器已点击，画面不需要变化。type 会替换现有文字，无需先清空；现在直接向可编辑控件输入目标文字。"
                unchanged = 1
            }
            if (unchanged >= 3) {
                report("progress", "no_effect", observeStarted)
                if (!mailEvidenceReady) return TaskResult.Finished(false, MISSING_GMAIL_BODY)
                val result =
                    choose(
                        goal,
                        apps,
                        screen,
                        elements,
                        feedback,
                        workingNotes,
                        forceImage = forceImage,
                        finalizing = true,
                        beforeChange = beforeChange,
                    )?.action
                return if (result is Action.Finish) TaskResult.Finished(result.success, result.summary) else TaskResult.Stalled
            }
            val reconsider = unchanged == 2
            val choice =
                if (reconsider) {
                    onReplan(index + 1)
                    choose(
                        goal,
                        apps,
                        screen,
                        elements,
                        feedback,
                        workingNotes,
                        forceImage = forceImage,
                        replanning = true,
                        lastTargetLabel = lastTargetLabel,
                    )
                } else {
                    choose(goal, apps, screen, elements, feedback, workingNotes, forceImage = forceImage)
                }
            if (choice == null) {
                if (++protocolFailures >= 2) return TaskResult.InvalidReply
                feedback = "上一轮未得到有效的单个动作。已重新观察画面；不要输出思考过程、<system> 等系统标签或多个步骤，只返回一个符合协议的动作 JSON 对象。"
                settle()
                return@repeat
            }
            protocolFailures = 0
            val action = choice.action
            choice.note?.let { workingNotes = it }
            val resetAction =
                action is Action.Tap &&
                    AppActionGuard
                        .target(screen, action)
                        ?.label
                        ?.trim()
                        ?.let(resetActionLabel::matches) == true
            if (action !is Action.Finish && action !is Action.Wait) {
                if (resetAction && resetHistory.count { it } >= 2) {
                    report("progress", "reset_loop", observeStarted, action.javaClass.simpleName)
                    feedback = "最近已多次清除或重置，继续清空不会推进任务。禁止再次清除；请根据当前控件直接输入目标内容，或选择尚未执行的目标动作。"
                    return@repeat
                }
                resetHistory.addLast(resetAction)
                if (resetHistory.size > 4) resetHistory.removeFirst()
            }
            val priorAction = previousAction
            val repeatedAction = sameScreen && action == priorAction
            if (verifyFinish && mailEvidenceReady && action is Action.Tap && !repeatedAction && priorAction != null &&
                hasNewReadOnlyEvidence
            ) {
                val completionActionPending =
                    screen.elements.any { it.canEdit } &&
                        AppActionGuard
                            .target(screen, action)
                            ?.label
                            ?.trim()
                            ?.let(completionActionLabel::matches) == true
                val verificationStarted = System.nanoTime()
                val verification =
                    choose(
                        goal,
                        apps,
                        screen,
                        elements,
                        feedback,
                        workingNotes,
                        forceImage = true,
                        finalizing = true,
                        beforeChange = beforeChange,
                    )?.action
                report(
                    "completion_check",
                    when {
                        verification !is Action.Finish -> "invalid"
                        verification.success && completionActionPending -> "action_required"
                        verification.success -> "complete"
                        else -> "incomplete"
                    },
                    verificationStarted,
                )
                if (verification is Action.Finish && verification.success && !completionActionPending) {
                    return TaskResult.Finished(true, verification.summary)
                }
            }
            previousAction = action
            if (
                repeatedAction &&
                action is Action.Tap &&
                (screen.elements.firstOrNull { it.id == action.target }?.canEdit == true || elements.any { it.edit && it.focused })
            ) {
                feedback = "该控件已点击且画面未变化，不要再次点击或清空。type 会替换现有文字，现在直接输入目标文字。"
                settle()
                return@repeat
            }

            suspend fun verifyNow(): TaskResult {
                if (!mailEvidenceReady) return TaskResult.Finished(false, MISSING_GMAIL_BODY)
                val verificationStarted = System.nanoTime()
                val result =
                    choose(
                        goal,
                        apps,
                        screen,
                        elements,
                        feedback,
                        workingNotes,
                        forceImage = true,
                        finalizing = true,
                        beforeChange = beforeChange,
                    )?.action
                report("reflector", if (result is Action.Finish) "valid" else "invalid", verificationStarted)
                return if (result is Action.Finish) {
                    TaskResult.Finished(result.success, result.summary)
                } else {
                    TaskResult.InvalidReply
                }
            }
            if (uncertainAction == action) {
                report("progress", "unknown_repeat", System.nanoTime(), action.javaClass.simpleName)
                return if (verifyFinish) verifyNow() else TaskResult.Stalled
            }
            if (action !is Action.Wait && action !is Action.Finish) uncertainAction = null
            if (verifyFinish && action !is Action.Finish) {
                actionsInApp++
                if (actionsInApp > 16) {
                    report("progress", "app_action_limit", System.nanoTime(), action.javaClass.simpleName)
                    return verifyNow()
                }
                if (action is Action.Type && action.submit && searchSubmissions.getOrElse(active) { 0 } >= 2) {
                    report("progress", "search_submit_limit", System.nanoTime(), action.javaClass.simpleName)
                    return verifyNow()
                }
                if (inputPreparations >= 2 && action !is Action.Type) {
                    report("progress", "input_focus_limit", System.nanoTime(), action.javaClass.simpleName)
                    if (action is Action.Tap && !forcedInputRecovery) {
                        forcedInputRecovery = true
                        feedback = "已经连续两次准备输入，禁止继续点击、清空或切换。下一步必须使用 type 向编辑框输入目标原文；输入会替换旧内容。"
                        return@repeat
                    }
                    return verifyNow()
                }
            }
            if (
                verifyFinish &&
                action is Action.Launch &&
                action.app == lastSwitchFrom &&
                priorAction is Action.Launch
            ) {
                val returnKey = "$active->${action.app}"
                if (rejectedReturns.add(returnKey)) {
                    feedback = "刚从这个应用切出，不要立即返回重核已完成内容。先完成当前页面的子目标；确实需要取新数据时可再次选择返回。"
                    return@repeat
                }
            }
            val effectKey = sideEffectKey(screen, action)
            val repeatLimit = if (action is Action.Launch) 2 else 1
            if (verifyFinish && effectKey != null && sideEffects.getOrElse(effectKey) { 0 } >= repeatLimit) {
                report("progress", "repeated_side_effect", System.nanoTime(), action.javaClass.simpleName)
                val verified = verifyNow()
                if (verified is TaskResult.Finished && !verified.success && action is Action.Type && !action.submit &&
                    !inputAlternativeRecoveryUsed
                ) {
                    inputAlternativeRecoveryUsed = true
                    report("progress", "non_submit_input_recovery", System.nanoTime(), action.javaClass.simpleName)
                    feedback = "独立核验仍未完成，相同文字也已输入过，禁止再次粘贴。控件文字与业务状态可能未同步；请改用当前页面的可见功能按钮逐步完成，或根据现有证据结束。"
                    return@repeat
                }
                return verified
            }
            var actionObserved = false
            when (action) {
                is Action.Finish -> {
                    if (!mailEvidenceReady) {
                        if (!action.success) return TaskResult.Finished(false, MISSING_GMAIL_BODY)
                        feedback = "$MISSING_GMAIL_BODY 请继续从收件列表打开正确的原邮件并读取正文。"
                        return@repeat
                    }
                    return if (verifyFinish) verifyNow() else TaskResult.Finished(action.success, action.summary)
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
                        lastSwitchFrom = active
                        active = action.app
                        actionsInApp = 0
                        inputPreparations = 0
                        forcedInputRecovery = false
                        effectKey?.let { sideEffects[it] = sideEffects.getOrElse(it) { 0 } + 1 }
                        previous = null
                        lastTargetLabel = null
                        feedback = "已切换应用，观察新画面。"
                    }
                }

                else -> {
                    if (!mailEvidenceReady && action is Action.Type && screen.packageName == "com.google.android.gm" &&
                        screen.rawNodes.any { it.visible && it.resourceId == "com.google.android.gm:id/send" }
                    ) {
                        feedback = "$MISSING_GMAIL_BODY 请先核对来信，再起草回复。"
                        return@repeat
                    }
                    val guardStarted = System.nanoTime()
                    val decision = AppActionGuard.decide(screen, action, requireExternalConfirmation)
                    report("guard", decision.name, guardStarted, action.javaClass.simpleName)
                    when (decision) {
                        AppActionDecision.TAKE_OVER -> {
                            return TaskResult.TakeOver
                        }

                        AppActionDecision.INVALID -> {
                            feedback =
                                when {
                                    AppActionGuard.targetsSponsoredMail(screen, action) -> {
                                        "这个目标带广告标记。跳过整行，在收件列表找真实可回复的来信。"
                                    }

                                    action is Action.Tap && AppActionGuard.target(screen, action)?.canTap == false -> {
                                        "编号 ${action.target} 的 tap=false，不能按编号点击。若当前截图确认它属于可触摸的菜单行或滑块，" +
                                            "请根据截图使用 x、y 点按；否则换一个可操作的目标。"
                                    }

                                    else -> {
                                        "动作不可用。请根据观察选择一个有效动作。"
                                    }
                                }
                            return@repeat
                        }

                        AppActionDecision.ALLOW -> {}
                    }
                    currentCoroutineContext().ensureActive()
                    val performStarted = System.nanoTime()
                    val result =
                        if (actionTimeoutMs > 0) {
                            withTimeoutOrNull(actionTimeoutMs) { perform(screen, action) } ?: AppPerformResult.DEVICE_TIMEOUT
                        } else {
                            perform(screen, action)
                        }
                    report("device", result.name, performStarted, actionDescription(screen, action))
                    if (result == AppPerformResult.DEVICE_TIMEOUT) {
                        report("progress", "device_timeout", performStarted, action.javaClass.simpleName)
                        return TaskResult.DeviceTimeout
                    }
                    val outcomePossible =
                        result == AppPerformResult.DISPATCHED ||
                            result == AppPerformResult.DEVICE_UNKNOWN || result == AppPerformResult.DEVICE_EXCEPTION
                    if (outcomePossible) {
                        if (effectKey != null) sideEffects[effectKey] = sideEffects.getOrElse(effectKey) { 0 } + 1
                        when (action) {
                            is Action.Type -> {
                                inputPreparations = 0
                                forcedInputRecovery = false
                                if (action.submit) searchSubmissions[active] = searchSubmissions.getOrElse(active) { 0 } + 1
                            }

                            is Action.Tap -> {
                                if (screen.elements.firstOrNull { it.id == action.target }?.canEdit == true) inputPreparations++
                            }

                            else -> {}
                        }
                    }
                    val channel = actionChannel()
                    lastActionOutcome = outcomeFor(action, result, screen, null, channel)
                    uncertainAction =
                        action.takeIf { result == AppPerformResult.DEVICE_UNKNOWN || result == AppPerformResult.DEVICE_EXCEPTION }
                    lastTargetLabel = AppActionGuard.target(screen, action)?.label
                    feedback = performFeedback(result)
                    if ((postActionPolls > 1 || observeDispatchedAction) && outcomePossible) {
                        actionObserved = true
                        pendingScreen =
                            try {
                                observeActionResult(screen, observe, settle)
                            } catch (_: TimeoutCancellationException) {
                                report("post_action", "timeout", performStarted)
                                return TaskResult.DeviceTimeout
                            }
                        lastActionOutcome = outcomeFor(action, result, screen, pendingScreen, channel)
                    }
                    lastActionOutcome?.let(::reportActionOutcome)
                }
            }
            if (!actionObserved) settle()
        }
        return TaskResult.StepLimit
    }

    private fun sideEffectKey(
        screen: Observation,
        action: Action,
    ): String? =
        when (action) {
            is Action.Type -> {
                AppActionGuard.target(screen, action)?.label?.let { "type:$it:${action.text}:${action.submit}" }
            }

            is Action.Launch -> {
                "launch:${action.app}"
            }

            else -> {
                null
            }
        }

    private fun actionDescription(
        screen: Observation,
        action: Action,
    ): String {
        val name = action.javaClass.simpleName
        val target = AppActionGuard.target(screen, action) ?: return name
        return "$name target=${target.id} label=${target.label.take(40)} edit=${target.canEdit}"
    }

    private fun outcomeFor(
        action: Action,
        result: AppPerformResult,
        before: Observation,
        after: Observation?,
        channel: String?,
    ): ActionOutcome {
        val effect =
            when {
                after == null -> ActionEffect.UNKNOWN
                after.packageName != before.packageName -> ActionEffect.APP_CHANGED
                elements(after) != elements(before) || !sameFrame(before.screenshot, after.screenshot) -> ActionEffect.LOCAL_CHANGE
                else -> ActionEffect.NO_EFFECT
            }
        return ActionOutcome(
            dispatch = result.dispatchStatus,
            effect = effect,
            cause = result.actionCause,
            action = action.javaClass.simpleName,
            channel = channel,
            beforeSnapshotId = before.id,
            afterSnapshotId = after?.id,
        )
    }

    private fun reportActionOutcome(outcome: ActionOutcome) {
        report(
            "action_outcome",
            outcome.effect.name,
            System.nanoTime(),
            "dispatch=${outcome.dispatch},cause=${outcome.cause}," +
                "before=${outcome.beforeSnapshotId},after=${outcome.afterSnapshotId}" +
                outcome.channel?.let { ",channel=$it" }.orEmpty(),
        )
    }

    private fun performFeedback(result: AppPerformResult): String =
        when (result) {
            AppPerformResult.DISPATCHED -> "上一步已执行，核对新画面。"
            AppPerformResult.OBSERVE_FAILED -> "上一步未执行：执行前未能重新观察画面，请重新观察后再试。"
            AppPerformResult.APP_CHANGED -> "上一步未执行：当前应用或窗口已变化，请根据新画面重新选择动作。"
            AppPerformResult.GUARD_REJECTED -> "上一步未执行：安全复核未通过，请重新观察并选择允许的动作。"
            AppPerformResult.TARGET_CHANGED -> "上一步未执行：动作目标已变化，请根据新画面重新选择目标。"
            AppPerformResult.TARGET_AMBIGUOUS -> "上一步未执行：目标有多个候选，请结合父级上下文、资源 ID 和位置重新选择，不要猜第一个。"
            AppPerformResult.IMAGE_CHANGED -> "上一步未执行：坐标区域的图像已变化，请根据新画面重新选择动作。"
            AppPerformResult.DEVICE_FAILED -> "上一步未执行：设备返回执行失败，请重新观察后尝试其他方式。"
            AppPerformResult.AUTOMATION_UNAVAILABLE -> "上一步未执行：设备自动化连接暂不可用，请重新观察后决定是否重试。"
            AppPerformResult.INJECTION_FAILED -> "上一步未执行：设备拒绝了输入注入，请根据新画面选择其他安全通道。"
            AppPerformResult.DEVICE_EXCEPTION -> "上一步结果未知：设备执行异常。已重新观察，不要原样重发；根据新画面核验并选择其他安全动作。"
            AppPerformResult.DEVICE_UNKNOWN -> "上一步已派发但结果未确认。已重新观察，不要原样重发；根据新画面核验并选择其他安全动作。"
            AppPerformResult.DEVICE_QUEUE_TIMEOUT -> "上一步未执行：助手调用排队超时。已重新观察，可稍后重试或选择其他安全动作。"
            AppPerformResult.DEVICE_TIMEOUT -> "设备响应超时，任务已停止，未确认的动作不会自动重试。"
        }

    private suspend fun <T> deviceCall(block: suspend () -> T): T =
        if (actionTimeoutMs > 0) withTimeout(actionTimeoutMs) { block() } else block()

    private suspend fun observeActionResult(
        previous: Observation,
        observe: suspend () -> Observation?,
        settle: suspend () -> Unit,
    ): Observation? {
        val before = elements(previous)
        var latest: Observation? = null
        var transitionTree: List<AppElement>? = null
        var transitionFrame: Screenshot? = null
        repeat(postActionPolls.coerceIn(1, 4)) {
            settle()
            val started = System.nanoTime()
            val current = deviceCall(observe)
            val currentElements = current?.let(::elements)
            val treeChanged = currentElements != null && currentElements != before
            val frameChanged = current != null && !sameFrame(previous.screenshot, current.screenshot)
            report(
                "post_action",
                when {
                    current == null -> "unavailable"
                    current.packageName != previous.packageName -> "app_changed"
                    treeChanged && currentElements == transitionTree -> "tree_stable"
                    treeChanged && transitionTree == null -> "tree_changed"
                    treeChanged -> "tree_unstable"
                    !frameChanged -> "unchanged"
                    current.screenshot == null -> "frame_unavailable"
                    transitionFrame == null -> "frame_changed"
                    sameFrame(transitionFrame, current.screenshot) -> "frame_stable"
                    else -> "frame_unstable"
                },
                started,
                "tree=${if (treeChanged) "changed" else "unchanged"},frame=${if (frameChanged) "changed" else "unchanged"}",
            )
            if (current != null) {
                latest = current
                when {
                    current.packageName != previous.packageName -> {
                        return current
                    }

                    treeChanged -> {
                        if (currentElements == transitionTree) return current
                        transitionTree = currentElements
                        transitionFrame = null
                    }

                    frameChanged && current.screenshot != null -> {
                        transitionTree = null
                        if (sameFrame(transitionFrame, current.screenshot)) return current
                        transitionFrame = current.screenshot
                    }

                    else -> {
                        transitionTree = null
                        transitionFrame = null
                    }
                }
            }
        }
        return latest
    }

    private fun sameFrame(
        first: Screenshot?,
        second: Screenshot?,
    ): Boolean {
        if (first == null || second == null) return first == second
        return first.width == second.width &&
            first.height == second.height &&
            first.mimeType == second.mimeType &&
            first.bytes.contentEquals(second.bytes)
    }

    private suspend fun choose(
        goal: String,
        apps: Map<String, String>,
        screen: Observation,
        elements: List<AppElement>,
        feedback: String,
        workingNotes: String,
        forceImage: Boolean = false,
        finalizing: Boolean = false,
        beforeChange: List<AppElement>? = null,
        replanning: Boolean = false,
        lastTargetLabel: String? = null,
    ): Choice? {
        val input =
            buildJsonObject {
                put("goal", goal)
                put("package", screen.packageName)
                put("approved_apps", encoJson.encodeToJsonElement(apps))
                activePlan?.let { put("plan", encoJson.encodeToJsonElement(it)) }
                if (skillGuides.isNotEmpty()) put("skill_guides", encoJson.encodeToJsonElement(skillGuides))
                put("screen_data", JsonArray(elements.map { encoJson.encodeToJsonElement(it) }))
                lastActionOutcome?.let { put("last_action_outcome", encoJson.encodeToJsonElement(it)) }
                if (workingNotes.isNotEmpty()) put("working_notes", workingNotes)
                if (finalizing && beforeChange != null) {
                    put("screen_before_change", encoJson.encodeToJsonElement(beforeChange))
                }
                if (finalizing && evidenceHistory.isNotEmpty()) {
                    put("evidence_history", JsonArray(evidenceHistory.map { encoJson.encodeToJsonElement(it) }))
                }
                if (replanning) {
                    put("replan", true)
                    lastTargetLabel?.let { put("last_target_data", PrivacyRedactor.redactText(it).text) }
                }
                put("feedback", feedback)
            }.toString()
        val system = if (finalizing) resultPrompt else prompt
        var showImage =
            alwaysIncludeScreenshot || forceImage || finalizing || replanning || elements.isEmpty() ||
                (preferText && elements.count { it.label.isNotBlank() } < 6)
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
            var tooLong = false
            var receivedOutput = false
            val modelStarted = System.nanoTime()
            model
                .stream(listOf(LlmMessage(LlmRole.SYSTEM, system), LlmMessage(LlmRole.USER, parts)))
                .onEach {
                    if (!receivedOutput) {
                        receivedOutput = true
                        report("model", "first_chunk", modelStarted)
                    }
                }.takeWhile { chunk ->
                    (chunk.length <= 8192 - reply.length).also { fits ->
                        if (!fits) tooLong = true
                    }
                }.onCompletion { error ->
                    val outcome =
                        when {
                            error != null -> "error"
                            tooLong -> "too_long"
                            receivedOutput -> "end"
                            else -> "empty"
                        }
                    report("model", outcome, modelStarted)
                }.collect { chunk -> reply.append(chunk) }
            if (tooLong) {
                report("parse", "too_long", modelStarted, "reply_limit=8192")
                val expected = if (finalizing) "finish JSON 对象" else "动作 JSON 对象"
                correction = "\n上次回复超过 8192 字符，已取消本轮。不要输出思考过程，只返回一个简短的$expected。"
                return@repeat
            }
            val value = reply.toString()
            val parseStarted = System.nanoTime()
            val action = parseAction(value)
            val fields = decodeAgentReply<ReplyFields>(value)
            val needsCoordinateImage = preferText && shot == null && (action is Action.TapAt || action is Action.LongPressAt)
            val accepted = !needsCoordinateImage && action != null && (!finalizing || action is Action.Finish)
            val inspectImage = !showImage && screen.screenshot != null && fields?.action == "inspect_image"
            report(
                "parse",
                when {
                    accepted -> "valid"
                    inspectImage -> "inspect_image"
                    else -> "invalid"
                },
                parseStarted,
                "reply_length=${value.length}",
            )
            if (accepted) return Choice(checkNotNull(action), fields?.note?.take(3000))
            if (inspectImage || (needsCoordinateImage && screen.screenshot != null)) {
                showImage = true
                if (needsCoordinateImage) correction = "\n请根据这次附上的截图选择坐标，能够定位的控件请用编号。"
            } else {
                correction =
                    if (finalizing) {
                        "\n上次回复无效。不要输出思考过程、<system> 等系统标签或多个步骤，最终核验只返回一个 finish JSON 对象。"
                    } else {
                        "\n上次回复无效。不要输出思考过程、<system> 等系统标签或多个步骤，只返回一个符合协议的动作 JSON 对象。"
                    }
            }
        }
        return null
    }

    private fun elements(screen: Observation): List<AppElement> {
        val focused =
            screen.rawNodes
                .filter { it.focused && it.canEdit }
                .map { it.editPath ?: it.nodePath }
                .toSet()
        val codePaths =
            screen.rawNodes
                .filter { node ->
                    val labels = listOfNotNull(node.hintText, node.resourceId, node.contentDescription)
                    labels.any(codeField::containsMatchIn)
                }.map { it.nodePath }
                .toSet()
        return screen.elements.map {
            val node = screen.rawNodes.firstOrNull { candidate -> candidate.nodePath == it.nodePath }
            AppElement(
                it.id,
                PrivacyRedactor.redactText(it.label, node?.nodePath in codePaths).text,
                it.canTap,
                it.canEdit,
                it.canScrollForward,
                it.canScrollBackward,
                it.canLongPress,
                it.editPath in focused,
                it.bounds,
                it.className,
                it.resourceId,
                it.contextLabel?.let { context -> PrivacyRedactor.redactText(context).text },
            )
        }
    }

    private fun hasGmailMessageBody(screen: Observation): Boolean {
        val visible = screen.rawNodes.filter { it.visible }
        val containers =
            visible.filter {
                it.resourceId == "com.google.android.gm:id/conversation_webview" ||
                    gmailBodyId.matches(it.resourceId.orEmpty().substringAfterLast('/'))
            }
        return visible.any { node ->
            !node.canEdit && !node.text.isNullOrBlank() &&
                containers.any { parent -> node.nodePath.take(parent.nodePath.size) == parent.nodePath }
        }
    }

    @Serializable
    private data class Evidence(
        val packageName: String?,
        val elements: List<AppElement>,
    )

    @Serializable
    private data class AppElement(
        val id: Int,
        val label: String,
        val tap: Boolean,
        val edit: Boolean,
        val scrollForward: Boolean,
        val scrollBackward: Boolean,
        val longPress: Boolean,
        val focused: Boolean,
        val bounds: IntRect?,
        val className: String?,
        val resourceId: String?,
        val contextLabel: String?,
    )

    private data class Choice(
        val action: Action,
        val note: String?,
    )

    @Serializable
    private data class ReplyFields(
        val action: String,
        val note: String? = null,
    )

    private companion object {
        const val MISSING_GMAIL_BODY = "尚未读到原邮件正文，无法核实最新来信。"
        val latestMailGoal = Regex("""最新|最近一(?:封|条|條)|\b(?:latest|newest|most recent)\b""", RegexOption.IGNORE_CASE)
        val gmailBodyId = Regex("""m[^\s]*#msg-[A-Za-z]:[0-9]+-content""")
        val resetActionLabel = Regex("""(?:清除|清空)(?:全部)?|重置|重設|clear(?: all)?|reset""", RegexOption.IGNORE_CASE)
        val completionActionLabel = Regex("""完成(?:编辑|編輯)?|保存|储存|儲存|存档|存檔|done|save""", RegexOption.IGNORE_CASE)
        val codeField =
            Regex("""验证码|驗證碼|校验码|校驗碼|动态码|動態碼|verification.?code|security.?code|\bcode\b|\botp\b""", RegexOption.IGNORE_CASE)
        val prompt = checkNotNull(AppOperator::class.java.getResource("/prompts/app-operator.md")).readText()
        val resultPrompt = checkNotNull(AppOperator::class.java.getResource("/prompts/app-result.md")).readText()
    }
}
