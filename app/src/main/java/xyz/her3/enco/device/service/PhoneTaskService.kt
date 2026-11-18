package xyz.her3.enco.device.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import xyz.her3.enco.core.agent.PhoneTaskTool
import xyz.her3.enco.core.agent.TaskPhase
import xyz.her3.enco.core.agent.TaskResult
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.Screenshot
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.stage.MainScreenDevice
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.ui.MainActivity

internal data class PhoneTaskStatus(
    val message: Int,
    val step: Int = 0,
    val detail: String = "",
    val running: Boolean = false,
    val progress: PhoneTaskProgress? = null,
    val taskId: String? = null,
    val canViewResult: Boolean = false,
    val history: List<PhoneTaskProgress> = emptyList(),
    val stage: StageKind = StageKind.MAIN,
    val preview: Screenshot? = null,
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
        stage = if (intent?.getStringExtra(STAGE) == StageKind.VIRTUAL_DISPLAY.name) StageKind.VIRTUAL_DISPLAY else StageKind.MAIN
        if (goal == null || !PhoneTaskTool.validGoal(goal) || !PhoneTaskTool.validApps(apps)) {
            update(PhoneTaskStatus(R.string.phone_task_error))
            stopSelf()
            return START_NOT_STICKY
        }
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
                        update(PhoneTaskStatus(R.string.phone_task_model_required))
                        return@launch
                    }
                    val result =
                        withTimeoutOrNull(600_000) {
                            runAppControl(goal, apps, ChatLlmClient(config, ChatClient()))
                        }
                    val finalStatus = result ?: PhoneTaskStatus(R.string.phone_task_limit)
                    update(finalStatus)
                    if (finalStatus.completed && stage == StageKind.MAIN) showCompletion()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.agent", "手机任务中断：${error.javaClass.simpleName}")
                    update(PhoneTaskStatus(R.string.phone_task_error))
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
    ): PhoneTaskStatus {
        if (needsInstalledAppPermission()) return PhoneTaskStatus(R.string.phone_task_app_list_denied)
        val apps =
            resolveTaskApps(packageManager, requested, packageName)
                ?: return PhoneTaskStatus(R.string.phone_task_app_not_found)
        val run: suspend (MainScreenDevice) -> PhoneTaskStatus = { device ->
            AppOperator(model)
                .run(
                    goal = goal,
                    apps = apps,
                    launch = { device.launchApp(it).success },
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
                        }
                    },
                    perform = perform@{ expected, action ->
                        val current = device.observeForAction()?.detectProtectedImage() ?: return@perform false
                        if (!matchesAppAction(expected, current, action)) {
                            Log.d("enco.device", "Shizuku 复核未通过：${action.javaClass.simpleName}")
                            return@perform false
                        }
                        currentCoroutineContext().ensureActive()
                        device.perform(current, action).also { applied ->
                            Log.d("enco.device", "Shizuku 动作：${action.javaClass.simpleName}，已执行=$applied")
                        }
                    },
                    onStep = { showStep(it, R.string.phone_task_phase_read_app) },
                    onReplan = { showStep(it, R.string.phone_task_phase_replanning, phase = TaskPhase.REPLANNING) },
                ).toStatus()
        }
        return if (stage == StageKind.VIRTUAL_DISPLAY) {
            ShizukuConnection.withVirtualScreenDevice(apps.keys, run) ?: PhoneTaskStatus(R.string.phone_task_virtual_unavailable)
        } else {
            ShizukuConnection.withMainScreenDevice(run)
        }
    }

    private suspend fun MainScreenDevice.observeAppScreen(): Observation? {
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

    private suspend fun matchesAppAction(
        expected: Observation,
        current: Observation,
        action: Action,
    ): Boolean {
        if (current.packageName != expected.packageName || AppActionGuard.decide(current, action) != AppActionDecision.ALLOW) return false
        if (!sameAppActionTarget(expected, current, action)) return false
        val point =
            when (action) {
                is Action.TapAt -> action.x to action.y
                is Action.LongPressAt -> action.x to action.y
                else -> return true
            }
        return withContext(Dispatchers.Default) {
            val before = expected.decodeImage() ?: return@withContext false
            val after = current.decodeImage()
            try {
                after != null && before.similarTo(after) && before.sameTapArea(after, point.first, point.second)
            } finally {
                before.recycle()
                after?.recycle()
            }
        }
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
            first.editPath == second.editPath
    }

    private fun Observation.decodeImage(): Bitmap? = screenshot?.bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private fun progress(
        message: Int,
        target: String = "",
        phase: TaskPhase = TaskPhase.OPERATING,
    ) = PhoneTaskProgress(R.string.phone_task_app_generic, message, target, phase)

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
        if (Settings.canDrawOverlays(this)) return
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
        private const val STOP = "xyz.her3.enco.action.STOP_PHONE_TASK"
        private const val CHANNEL = "phone_task"
        private const val NOTIFICATION = 2
        private const val COMPLETION_CHANNEL = "phone_task_completion"
        private const val COMPLETION_NOTIFICATION = 4
        private val mutableStatus = MutableStateFlow(PhoneTaskStatus(R.string.phone_task_idle))
        internal val status = mutableStatus.asStateFlow()

        internal fun offerResult(taskId: String) {
            val current = status.value
            if (current.taskId == taskId && !current.running) {
                mutableStatus.value = current.copy(canViewResult = true)
            }
        }
    }

    private fun update(state: PhoneTaskStatus) {
        val previous = mutableStatus.value.takeIf { it.taskId == taskId }
        val history = previous?.history.orEmpty()
        val entry = state.progress
        val updated = if (entry == null || entry == history.lastOrNull()) history else (history + entry).takeLast(120)
        mutableStatus.value =
            state.copy(taskId = taskId, history = updated, stage = stage, preview = previous?.preview?.takeIf { state.running })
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

        TaskResult.StepLimit, null -> {
            PhoneTaskStatus(R.string.phone_task_limit)
        }
    }
