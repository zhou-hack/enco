package xyz.her3.enco.device.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.IBinder
import android.provider.AlarmClock
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.AppOperator
import xyz.her3.enco.core.agent.AppPerformResult
import xyz.her3.enco.core.agent.AppPlanner
import xyz.her3.enco.core.agent.PhoneTaskTool
import xyz.her3.enco.core.agent.TaskDiagnosticEvent
import xyz.her3.enco.core.agent.TaskPhase
import xyz.her3.enco.core.agent.TaskResult
import xyz.her3.enco.core.agent.TaskRunDiagnostics
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.Screenshot
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.core.demo.SkillSelector
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.core.perception.ElementRelocator
import xyz.her3.enco.core.perception.RelocationStatus
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.stage.PhoneControlDevice
import xyz.her3.enco.device.stage.PhoneControlRouter
import xyz.her3.enco.device.stage.PhoneControlSettings
import xyz.her3.enco.device.stage.redactScreenshots
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.memory.SkillStore
import xyz.her3.enco.ui.MainActivity

internal data class PhoneTaskStatus(
    val message: Int,
    val step: Int = 0,
    val detail: String = "",
    val running: Boolean = false,
    val progress: PhoneTaskProgress? = null,
    val taskId: String? = null,
    val history: List<PhoneTaskProgress> = emptyList(),
    val stage: StageKind = StageKind.MAIN,
    val preview: Screenshot? = null,
    val runSummary: String? = null,
    /** 任务期间发给模型的截图里，一共遮盖了几处敏感内容。 */
    val redactedCount: Int = 0,
) {
    val completed: Boolean get() = !running && message == R.string.phone_task_finished
    val inChat: Boolean get() = stage == StageKind.VIRTUAL_DISPLAY
}

internal data class PhoneTaskProgress(
    val app: Int,
    val message: Int,
    val target: String,
    val phase: TaskPhase = TaskPhase.OPERATING,
)

class PhoneTaskService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var taskId: String? = null
    private var stage = StageKind.MAIN
    private var diagnostics = TaskRunDiagnostics()
    private var taskStartedAt = System.nanoTime()
    private var endReason = "NOT_STARTED"
    private var lastAction: String? = null
    private var currentGoal = ""
    private var summaryApps = emptyMap<String, String>()
    private var redactedTotal = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == STOP) {
            cancelTask()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        taskId = intent?.getStringExtra(TASK_ID)
        val goal = intent?.getStringExtra(GOAL)?.trim()
        val apps = intent?.getStringArrayListExtra(APPS).orEmpty()
        val strictExternalActions = intent?.getBooleanExtra(STRICT_EXTERNAL_ACTIONS, false) == true
        stage = if (intent?.getStringExtra(STAGE) == StageKind.VIRTUAL_DISPLAY.name) StageKind.VIRTUAL_DISPLAY else StageKind.MAIN
        if (goal == null || !PhoneTaskTool.validGoal(goal) || !PhoneTaskTool.validApps(apps)) {
            update(PhoneTaskStatus(R.string.phone_task_error))
            stopSelf()
            return START_NOT_STICKY
        }
        diagnostics = TaskRunDiagnostics()
        taskStartedAt = System.nanoTime()
        redactScreenshots = PhoneControlSettings(this).redactBeforeSend
        redactedTotal = 0
        endReason = "TASK_LIMIT"
        lastAction = null
        currentGoal = goal
        summaryApps = apps.associateWith { it }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.phone_task_title), NotificationManager.IMPORTANCE_LOW),
        )
        update(PhoneTaskStatus(R.string.phone_task_running, running = true, progress = progress(R.string.phone_task_phase_read_app)))
        startForeground(NOTIFICATION, notification(status.value))
        job =
            scope.launch {
                try {
                    val config = ModelSettingsStore(this@PhoneTaskService).load()
                    if (config == null) {
                        endReason = "MODEL_REQUIRED"
                        update(finishStatus(PhoneTaskStatus(R.string.phone_task_model_required)))
                        return@launch
                    }
                    val result =
                        withTimeoutOrNull(600_000) {
                            runAppControl(goal, apps, ChatLlmClient(config, ChatClient()), strictExternalActions)
                        }
                    val finalStatus = finishStatus(result ?: PhoneTaskStatus(R.string.phone_task_limit))
                    update(finalStatus)
                    if (finalStatus.completed && stage == StageKind.MAIN) showCompletion()
                } catch (error: CancellationException) {
                    endReason = "CANCELLED"
                    throw error
                } catch (error: Exception) {
                    endReason = "EXCEPTION:${error.javaClass.simpleName}"
                    Log.w("enco.agent", "手机任务中断：${error.javaClass.simpleName}", error)
                    update(finishStatus(PhoneTaskStatus(R.string.phone_task_error)))
                } finally {
                    stopSelf()
                }
            }
        return START_NOT_STICKY
    }

    private suspend fun runAppControl(
        goal: String,
        requested: List<String>,
        model: ChatLlmClient,
        strictExternalActions: Boolean,
    ): PhoneTaskStatus {
        if (needsInstalledAppPermission()) {
            endReason = "APP_LIST_DENIED"
            return PhoneTaskStatus(R.string.phone_task_app_list_denied)
        }
        val apps =
            resolveTaskApps(packageManager, requested, packageName)
                ?: run {
                    endReason = "APP_NOT_FOUND"
                    return PhoneTaskStatus(R.string.phone_task_app_not_found)
                }
        summaryApps = apps
        val run: suspend (PhoneControlDevice) -> PhoneTaskStatus = run@{ device ->
            val backend =
                when {
                    !device.usesShizuku -> "accessibility"
                    stage == StageKind.VIRTUAL_DISPLAY -> "shizuku_virtual"
                    else -> "shizuku_main"
                }
            record("backend", backend, System.nanoTime())
            try {
                val clock = apps.entries.singleOrNull()
                if (stage == StageKind.MAIN && clock != null) {
                    val seconds = PhoneTaskTool.countdownSeconds(goal, clock.key, clock.value)
                    if (seconds != null && requestCountdown(clock.key, seconds)) {
                        return@run try {
                            verifyCountdown(device, model, apps, seconds)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Log.i("enco.device", "已发出计时请求，核验失败：${error.javaClass.simpleName}")
                            PhoneTaskStatus(R.string.phone_task_timer_unverified)
                        }
                    }
                }
                var launchFailed = false
                val skillGuides = SkillSelector.select(goal, apps.keys, SkillStore(this@PhoneTaskService).skills.value)
                if (skillGuides.isNotEmpty()) record("skills", "matched:${skillGuides.size}", System.nanoTime())
                val taskResult =
                    AppOperator(
                        model = model,
                        onDiagnostic = ::recordDiagnostic,
                        planner = AppPlanner(model),
                        verifyFinish = true,
                        postActionPolls = if (device.usesShizuku) 3 else 1,
                        actionTimeoutMs = 20_000,
                        preferText = !device.usesShizuku,
                        requireExternalConfirmation = strictExternalActions || !device.usesShizuku,
                        observeDispatchedAction = !device.usesShizuku,
                        alwaysIncludeScreenshot = true,
                        skillGuides = skillGuides,
                    ).run(
                        goal = goal,
                        apps = apps,
                        launch = { packageName ->
                            val launched = device.launchApp(packageName).success
                            launchFailed = !launched
                            launched
                        },
                        observe = {
                            device.observeAppScreen().also { screen ->
                                val protected = screen != null && AppActionGuard.protectedScreen(screen)
                                if (protected) {
                                    val reason =
                                        when {
                                            screen.screenshot == null -> "画面持续不可见"
                                            screen.requiresTakeover -> "屏上有密码控件"
                                            else -> "控件标签匹配保护规则"
                                        }
                                    Log.i("enco.device", "应用观察需要接管：$reason")
                                }
                                if (stage == StageKind.VIRTUAL_DISPLAY) {
                                    val frame = screen?.takeIf { it.packageName in apps && !protected }?.screenshot
                                    val current = mutableStatus.value
                                    if (current.running && current.taskId == taskId) mutableStatus.value = current.copy(preview = frame)
                                }
                                val redacted = screen?.screenshot?.redactedCount ?: 0
                                val current = mutableStatus.value
                                if (redacted > 0 && current.running && current.taskId == taskId) {
                                    redactedTotal += redacted
                                    mutableStatus.value = current.copy(redactedCount = redactedTotal)
                                }
                            }
                        },
                        perform = { expected, action ->
                            try {
                                lastAction = action.javaClass.simpleName
                                val observeStarted = System.nanoTime()
                                val current = device.observeForAction(expected, action)?.detectProtectedImage()
                                record("action_observe", if (current == null) "unavailable" else "ok", observeStarted)
                                val result =
                                    if (current == null) {
                                        AppPerformResult.OBSERVE_FAILED
                                    } else if (!device.acceptsSnapshot(expected, current)) {
                                        AppPerformResult.TARGET_CHANGED
                                    } else {
                                        var effectiveAction = action
                                        var failure = appActionFailure(expected, current, action)
                                        if (failure == AppPerformResult.TARGET_CHANGED) {
                                            val relocation = ElementRelocator.relocate(expected, current, action)
                                            record("relocation", relocation.status.name.lowercase(), observeStarted)
                                            when (relocation.status) {
                                                RelocationStatus.RELOCATED -> {
                                                    effectiveAction = checkNotNull(relocation.action)
                                                    failure =
                                                        if (AppActionGuard.decide(current, effectiveAction) == AppActionDecision.ALLOW) {
                                                            null
                                                        } else {
                                                            AppPerformResult.GUARD_REJECTED
                                                        }
                                                }

                                                RelocationStatus.AMBIGUOUS -> {
                                                    failure = AppPerformResult.TARGET_AMBIGUOUS
                                                }

                                                RelocationStatus.NOT_FOUND -> {
                                                    failure = AppPerformResult.TARGET_CHANGED
                                                }
                                            }
                                        }
                                        if (failure != null) {
                                            failure
                                        } else {
                                            currentCoroutineContext().ensureActive()
                                            val dispatchStarted = System.nanoTime()
                                            val outcome = device.performDetailed(current, effectiveAction)
                                            record(backend, outcome.name.lowercase(), dispatchStarted, lastAction)
                                            outcome
                                        }
                                    }
                                Log.d("enco.device", "手机动作：${action.javaClass.simpleName}，结果=$result")
                                result
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                record(backend, "exception", System.nanoTime(), error.javaClass.simpleName)
                                Log.w(
                                    "enco.device",
                                    "手机动作异常：${action.javaClass.simpleName}，错误=${error.javaClass.simpleName}",
                                )
                                AppPerformResult.DEVICE_EXCEPTION
                            }
                        },
                        onStep = { showStep(it, R.string.phone_task_phase_read_app) },
                        settle = { delay(if (device.usesShizuku) 650 else 150) },
                        onReplan = { showStep(it, R.string.phone_task_phase_replanning, phase = TaskPhase.REPLANNING) },
                        actionChannel = device::consumeActionChannel,
                    ).also { result ->
                        endReason =
                            if (result is TaskResult.Finished) {
                                "Finished(success=${result.success})"
                            } else {
                                result.javaClass.simpleName
                            }
                        if (result is TaskResult.DeviceTimeout && device.usesShizuku) {
                            record("device", "session_invalidated", System.nanoTime())
                            ShizukuConnection.invalidateAndRestart()
                        }
                    }
                if (taskResult == TaskResult.ScreenUnavailable && launchFailed && !device.usesShizuku) {
                    PhoneTaskStatus(R.string.phone_task_app_launch_failed)
                } else {
                    taskResult.toStatus()
                }
            } catch (error: CancellationException) {
                if (device.usesShizuku) {
                    record("device", "cancel_session_invalidated", System.nanoTime())
                    withContext(NonCancellable) { ShizukuConnection.invalidateAndRestart() }
                }
                throw error
            }
        }
        return PhoneControlRouter(this).run(
            stage,
            apps.keys,
            inaccessible = {
                endReason = "CONTROL_UNAVAILABLE"
                val message = if (stage == StageKind.VIRTUAL_DISPLAY) R.string.phone_task_virtual_unavailable else R.string.phone_task_setup
                PhoneTaskStatus(message)
            },
            stopped = {
                endReason = "ACCESSIBILITY_INTERRUPTED"
                PhoneTaskStatus(R.string.phone_task_accessibility_interrupted)
            },
            run = run,
        )
    }

    private fun requestCountdown(
        target: String,
        seconds: Int,
    ): Boolean {
        val intent =
            Intent(AlarmClock.ACTION_SET_TIMER)
                .setPackage(target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        if (intent.resolveActivity(packageManager) == null) return false
        return try {
            startActivity(intent)
            record("timer", "requested", System.nanoTime())
            true
        } catch (error: ActivityNotFoundException) {
            Log.i("enco.device", "计时请求入口已不可用", error)
            false
        } catch (error: SecurityException) {
            Log.i("enco.device", "系统拒绝打开计时请求", error)
            false
        }
    }

    private suspend fun verifyCountdown(
        device: PhoneControlDevice,
        model: ChatLlmClient,
        apps: Map<String, String>,
        seconds: Int,
    ): PhoneTaskStatus {
        showStep(1, R.string.phone_task_phase_reflecting, phase = TaskPhase.REFLECTING)
        endReason = "TIMER_UNVERIFIED"
        // 请求可能已启动计时。读屏或核验失败后只报告状态，避免重复创建。
        val observationStarted = System.nanoTime()
        val screen =
            withTimeoutOrNull(35_000) {
                var current: Observation?
                do {
                    delay(300)
                    current = device.observeAppScreen()?.takeIf { it.packageName in apps }
                } while (current == null)
                current
            }
        record("timer", if (screen == null) "screen_unavailable" else "screen_observed", observationStarted)
        if (screen == null) return PhoneTaskStatus(R.string.phone_task_timer_unverified)
        val verificationGoal = getString(R.string.phone_task_timer_verification, seconds)
        val result = AppOperator(model, onDiagnostic = ::recordDiagnostic).verifyResult(verificationGoal, apps, screen)
        if (result is TaskResult.Finished && result.success) {
            endReason = "TIMER_RUNNING"
            return result.toStatus()
        }
        return if (result == TaskResult.TakeOver) result.toStatus() else PhoneTaskStatus(R.string.phone_task_timer_unverified)
    }

    private suspend fun PhoneControlDevice.observeAppScreen(): Observation? {
        var frame = observeForModel() ?: return null
        repeat(2) {
            val checked = frame.detectProtectedImage()
            if (checked.screenshot != null || frame.screenshot == null || AppActionGuard.protectedScreen(frame)) return checked
            // 系统浮层与应用切换可能留下短暂黑帧。复拍期间不交给模型，也不执行动作。
            delay(250)
            frame = observeForModel() ?: return null
        }
        return frame.detectProtectedImage()
    }

    private suspend fun Observation.detectProtectedImage(): Observation =
        withContext(Dispatchers.Default) {
            val image = decodeImage() ?: return@withContext this@detectProtectedImage
            try {
                if (image.isBlankFrame()) copy(requiresTakeover = true, screenshot = null) else this@detectProtectedImage
            } finally {
                image.recycle()
            }
        }

    private suspend fun appActionFailure(
        expected: Observation,
        current: Observation,
        action: Action,
    ): AppPerformResult? {
        var started = System.nanoTime()
        if (current.packageName != expected.packageName) {
            record("precheck_package", "changed", started)
            return AppPerformResult.APP_CHANGED
        }
        record("precheck_package", "ok", started)

        started = System.nanoTime()
        if (!sameAppActionTarget(expected, current, action)) {
            record("precheck_target", "changed", started)
            return AppPerformResult.TARGET_CHANGED
        }
        record("precheck_target", "ok", started)

        started = System.nanoTime()
        if (AppActionGuard.decide(current, action) != AppActionDecision.ALLOW) {
            record("precheck_guard", "rejected", started)
            return AppPerformResult.GUARD_REJECTED
        }
        record("precheck_guard", "ok", started)
        val point =
            when (action) {
                is Action.TapAt -> action.x to action.y
                is Action.LongPressAt -> action.x to action.y
                else -> return null
            }
        started = System.nanoTime()
        val result =
            withContext(Dispatchers.Default) {
                val before = expected.decodeImage() ?: return@withContext AppPerformResult.IMAGE_CHANGED
                val after = current.decodeImage()
                try {
                    if (after != null && before.similarTo(after) && before.sameTapArea(after, point.first, point.second)) {
                        null
                    } else {
                        AppPerformResult.IMAGE_CHANGED
                    }
                } finally {
                    before.recycle()
                    after?.recycle()
                }
            }
        record("precheck_image", result?.name?.lowercase() ?: "ok", started)
        return result
    }

    private fun sameAppActionTarget(
        expected: Observation,
        current: Observation,
        action: Action,
    ): Boolean {
        val first = AppActionGuard.target(expected, action)
        val second = AppActionGuard.target(current, action)
        if (first == null || second == null) return first == second
        return first.id == second.id &&
            first.label == second.label &&
            first.canTap == second.canTap &&
            first.canEdit == second.canEdit &&
            first.bounds == second.bounds &&
            first.nodePath == second.nodePath &&
            first.editPath == second.editPath &&
            first.className == second.className &&
            first.resourceId == second.resourceId
    }

    private fun Observation.decodeImage(): Bitmap? = screenshot?.bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private fun progress(
        message: Int,
        target: String = "",
        phase: TaskPhase = TaskPhase.OPERATING,
    ) = PhoneTaskProgress(R.string.phone_task_app_generic, message, target, phase)

    private fun record(
        stage: String,
        outcome: String,
        startedAt: Long,
        detail: String? = null,
    ) {
        recordDiagnostic(
            TaskDiagnosticEvent(
                status.value.step,
                stage,
                outcome,
                (System.nanoTime() - startedAt) / 1_000_000,
                detail,
            ),
        )
    }

    private fun recordDiagnostic(event: TaskDiagnosticEvent) {
        diagnostics.record(event)
        Log.d(
            "enco.agent",
            "任务阶段：run=${taskId.orEmpty()} step=${event.step} stage=${event.stage} " +
                "outcome=${event.outcome} durationMs=${event.durationMillis} detail=${event.detail.orEmpty()}",
        )
        if ((event.step <= 0 && event.stage != "planner") || !status.value.running) return
        val message =
            when {
                event.stage == "planner" -> R.string.phone_task_phase_planning
                event.stage == "observe" || event.stage == "action_observe" -> R.string.phone_task_phase_read_app
                event.stage == "model" || event.stage == "reflector" -> R.string.phone_task_phase_model_request
                event.stage == "parse" -> R.string.phone_task_phase_parse
                event.stage == "guard" || event.stage.startsWith("precheck_") -> R.string.phone_task_phase_guard
                event.stage == "device" || event.stage == "shell" -> R.string.phone_task_phase_device
                event.stage == "progress" -> R.string.phone_task_phase_replanning
                else -> return
            }
        val phase =
            when {
                event.stage == "planner" -> {
                    TaskPhase.PLANNING
                }

                event.stage == "progress" -> {
                    TaskPhase.REPLANNING
                }

                event.stage == "reflector" -> {
                    TaskPhase.REFLECTING
                }

                event.stage == "observe" || event.stage == "action_observe" || event.stage.startsWith("precheck_") -> {
                    TaskPhase.REFLECTING
                }

                else -> {
                    TaskPhase.OPERATING
                }
            }
        update(
            PhoneTaskStatus(
                R.string.phone_task_step,
                event.step,
                running = true,
                progress = progress(message, phase = phase),
            ),
        )
    }

    private fun finishStatus(status: PhoneTaskStatus): PhoneTaskStatus {
        val summary =
            diagnostics.summary(
                runId = taskId.orEmpty(),
                goal = currentGoal,
                apps = summaryApps,
                stage = stage.name,
                steps = PhoneTaskService.status.value.step,
                totalMillis = (System.nanoTime() - taskStartedAt) / 1_000_000,
                endReason = endReason,
                lastAction = lastAction,
            )
        Log.i("enco.agent", "任务运行摘要：$summary")
        return status.copy(runSummary = summary)
    }

    private fun showStep(
        step: Int,
        message: Int,
        target: String = "",
        phase: TaskPhase = TaskPhase.OPERATING,
    ) = show(PhoneTaskStatus(R.string.phone_task_step, step, running = true, progress = progress(message, target, phase = phase)))

    private fun show(state: PhoneTaskStatus) {
        update(state)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(state))
    }

    private fun Bitmap.isBlankFrame(): Boolean {
        val sample = Bitmap.createScaledBitmap(this, 32, 48, true)
        val pixels = IntArray(32 * 44)
        try {
            sample.getPixels(pixels, 0, 32, 0, 2, 32, 44)
            return pixels.all { (it and 0xFFFFFF) < 0x030303 }
        } finally {
            if (sample !== this) sample.recycle()
        }
    }

    private fun Bitmap.similarTo(other: Bitmap): Boolean {
        if (width != other.width || height != other.height) return false
        val first = Bitmap.createScaledBitmap(this, 48, 80, true)
        val second = Bitmap.createScaledBitmap(other, 48, 80, true)
        return try {
            var changes = 0
            for (y in 4 until 79) {
                for (x in 0 until 48) {
                    val a = first.getPixel(x, y)
                    val b = second.getPixel(x, y)
                    if (kotlin.math.abs((a and 255) - (b and 255)) > 16 && ++changes > 24) return false
                }
            }
            true
        } finally {
            if (first !== this) first.recycle()
            if (second !== other) second.recycle()
        }
    }

    private fun Bitmap.sameTapArea(
        other: Bitmap,
        normalizedX: Int,
        normalizedY: Int,
    ): Boolean {
        if (width != other.width || height != other.height) return false
        val x = normalizedX * (width - 1) / 1000
        val y = normalizedY * (height - 1) / 1000
        val radius = 18
        val left = (x - radius).coerceAtLeast(0)
        val top = (y - radius).coerceAtLeast(0)
        val regionWidth = minOf(width - left, radius * 2 + 1)
        val regionHeight = minOf(height - top, radius * 2 + 1)
        val expected = IntArray(regionWidth * regionHeight)
        val actual = IntArray(expected.size)
        getPixels(expected, 0, regionWidth, left, top, regionWidth, regionHeight)
        other.getPixels(actual, 0, regionWidth, left, top, regionWidth, regionHeight)
        return expected.contentEquals(actual)
    }

    private fun cancelTask() {
        job?.cancel()
        if (status.value.running && status.value.taskId == taskId) update(PhoneTaskStatus(R.string.phone_task_stopped))
        stopSelf()
    }

    override fun onDestroy() {
        if (status.value.running && status.value.taskId == taskId) update(PhoneTaskStatus(R.string.phone_task_stopped))
        scope.cancel()
        super.onDestroy()
    }

    private fun taskActivityIntent(): Intent =
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun showCompletion() {
        if (PhoneTaskOverlayService.hasShortcut) return
        val manager = getSystemService(NotificationManager::class.java)
        val title = getString(R.string.phone_task_overlay_completed)
        manager.createNotificationChannel(
            NotificationChannel(COMPLETION_CHANNEL, title, NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                setShowBadge(false)
            },
        )
        if (!manager.areNotificationsEnabled() ||
            (manager.getNotificationChannel(COMPLETION_CHANNEL)?.importance ?: 0) < NotificationManager.IMPORTANCE_HIGH
        ) {
            Toast.makeText(this, title, Toast.LENGTH_SHORT).show()
            return
        }
        manager.notify(
            COMPLETION_NOTIFICATION,
            Notification
                .Builder(this, COMPLETION_CHANNEL)
                .setSmallIcon(android.R.drawable.checkbox_on_background)
                .setColor(Color.rgb(60, 167, 115))
                .setContentTitle(title)
                .setTimeoutAfter(5_000)
                .build(),
        )
    }

    private fun notification(state: PhoneTaskStatus): Notification {
        val stop =
            PendingIntent.getService(
                this,
                0,
                Intent(this, PhoneTaskService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val open =
            PendingIntent.getActivity(
                this,
                0,
                taskActivityIntent(),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification
            .Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.phone_task_title))
            .setContentText(
                state.progress?.let { progress ->
                    val phase = if (progress.target.isEmpty()) getString(progress.message) else getString(progress.message, progress.target)
                    getString(R.string.phone_task_progress_line, getString(progress.app), phase)
                } ?: getString(state.message),
            ).setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, getString(R.string.phone_task_stop), stop).build())
            .build()
    }

    companion object {
        internal const val TASK_ID = "task_id"
        internal const val GOAL = "goal"
        internal const val APPS = "apps"
        internal const val STAGE = "stage"
        internal const val STRICT_EXTERNAL_ACTIONS = "strict_external_actions"
        private const val STOP = "xyz.her3.enco.action.STOP_PHONE_TASK"
        private const val CHANNEL = "phone_task"
        private const val NOTIFICATION = 2
        private const val COMPLETION_CHANNEL = "phone_task_completion"
        private const val COMPLETION_NOTIFICATION = 4
        private val mutableStatus = MutableStateFlow(PhoneTaskStatus(R.string.phone_task_idle))
        internal val status = mutableStatus.asStateFlow()
    }

    private fun update(state: PhoneTaskStatus) {
        val previous = mutableStatus.value.takeIf { it.taskId == taskId }
        val history = previous?.history.orEmpty()
        val entry = state.progress
        val updated = if (entry == null || entry == history.lastOrNull()) history else (history + entry).takeLast(120)
        mutableStatus.value =
            state.copy(
                taskId = taskId,
                history = updated,
                stage = stage,
                preview = previous?.preview?.takeIf { state.running },
                runSummary = state.runSummary ?: previous?.runSummary,
                redactedCount = if (state.redactedCount > 0) state.redactedCount else redactedTotal,
            )
    }
}

private fun TaskResult?.toStatus(): PhoneTaskStatus =
    when (this) {
        is TaskResult.Finished -> {
            PhoneTaskStatus(
                if (success) R.string.phone_task_finished else R.string.phone_task_not_finished,
                detail = summary,
            )
        }

        TaskResult.TakeOver -> {
            PhoneTaskStatus(R.string.phone_task_takeover)
        }

        TaskResult.ScreenUnavailable -> {
            PhoneTaskStatus(R.string.phone_task_screen)
        }

        TaskResult.InvalidReply -> {
            PhoneTaskStatus(R.string.phone_task_reply)
        }

        TaskResult.Stalled -> {
            PhoneTaskStatus(R.string.phone_task_stalled)
        }

        TaskResult.DeviceTimeout -> {
            PhoneTaskStatus(R.string.phone_task_device_timeout)
        }

        TaskResult.StepLimit, null -> {
            PhoneTaskStatus(R.string.phone_task_limit)
        }
    }
