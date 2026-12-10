package xyz.her3.enco.device.demo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.service.PhoneTaskService
import xyz.her3.enco.ui.MainActivity

/**
 * 示教录制的前台服务。
 *
 * 启动后打开目标应用并开始录制，通知栏提供「完成录制」。用户切回 enco 时自动结束，
 * 避免把在 enco 里的操作录进去。
 */
internal class DemoRecordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var targetPackage: String? = null
    private var finishing = false
    private var cancelled = false
    private var openFailed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_FINISH) {
            finishRecording()
            return START_NOT_STICKY
        }
        val target = intent?.getStringExtra(TARGET_PACKAGE)
        if (target == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        targetPackage = target
        finishing = false
        cancelled = false
        openFailed = false
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.demo_notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(NOTIFICATION, notification())
        job =
            scope.launch {
                try {
                    awaitTargetForeground(target)
                    cancelled = false
                    DemoRecorder.start(target)
                    // 离开录制状态后结束：由通知栏按钮、回到 enco 或达到最长录制时间触发。
                    withTimeoutOrNull(MAX_RECORDING_MS) {
                        DemoRecorder.state.first { state ->
                            state !is DemoRecordingState.Recording && state !is DemoRecordingState.Paused
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.demo", "示教录制中断：${error.javaClass.simpleName}")
                    openFailed = true
                } finally {
                    if (!cancelled) {
                        val state = DemoRecorder.state.value
                        val usable =
                            when (state) {
                                is DemoRecordingState.Recording, is DemoRecordingState.Paused -> DemoRecorder.stop()
                                is DemoRecordingState.Finished -> true
                                DemoRecordingState.Idle -> false
                            }
                        if (usable) {
                            MainActivity.showDemoReview(this@DemoRecordService)
                        } else {
                            MainActivity.showDemoReview(
                                this@DemoRecordService,
                                if (openFailed) DemoReviewOutcome.APP_NOT_OPENED else DemoReviewOutcome.TOO_FEW_STEPS,
                            )
                        }
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        return START_NOT_STICKY
    }

    /** 结束录制并保留已录到的内容。 */
    private fun finishRecording() {
        if (finishing) return
        finishing = true
        if (DemoRecorder.state.value is DemoRecordingState.Recording ||
            DemoRecorder.state.value is DemoRecordingState.Paused
        ) {
            DemoRecorder.stop()
        } else {
            // 还没开始录制就被停止：直接收尾，不进入确认页。
            cancelled = true
            job?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** 打开目标应用，等它到前台后再开始录制，避免把桌面和切换动画录进去。 */
    private suspend fun awaitTargetForeground(target: String) {
        val launch =
            try {
                packageManager.getLaunchIntentForPackage(target)
            } catch (error: RuntimeException) {
                null
            } ?: throw IllegalStateException("应用没有启动入口")
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val reached =
            withTimeoutOrNull(4_000) {
                while (foregroundPackage() != target) delay(150)
                true
            } == true
        if (!reached) throw IllegalStateException("应用没有切换到前台")
        // 再等界面稳定，跳过启动画面。
        delay(600)
    }

    /** 当前前台应用的包名；无障碍服务不可用时返回 null。 */
    private fun foregroundPackage(): String? =
        ScreenCaptureAccessibilityService.service.value?.withControlWindow { _, window -> window.owner }

    private fun notification(): Notification {
        val finish =
            PendingIntent.getService(
                this,
                11,
                Intent(this, DemoRecordService::class.java).setAction(ACTION_FINISH),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val open =
            PendingIntent.getActivity(
                this,
                12,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification
            .Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(getString(R.string.demo_notification_title))
            .setContentText(getString(R.string.demo_notification_text))
            .setContentIntent(finish)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, getString(R.string.demo_notification_finish), finish).build())
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        targetPackage = null
        // 服务被系统回收或异常退出时，录制器不能留在「录制中」，否则之后的事件会被继续记录。
        if (DemoRecorder.state.value is DemoRecordingState.Recording ||
            DemoRecorder.state.value is DemoRecordingState.Paused
        ) {
            DemoRecorder.discard()
        }
        super.onDestroy()
    }

    internal companion object {
        const val TARGET_PACKAGE = "target_package"
        private const val ACTION_FINISH = "xyz.her3.enco.action.FINISH_DEMO_RECORDING"
        private const val CHANNEL = "demo_recording"
        private const val NOTIFICATION = 6
        private const val MAX_RECORDING_MS = 5 * 60_000L

        /** 录制期间不能同时运行手机任务，两者都要占用无障碍服务。 */
        fun canStart(): Boolean =
            !PhoneTaskService.status.value.running && ScreenCaptureAccessibilityService.service.value?.controlAvailable() == true

        /** 用户回到 enco 时调用，结束录制。 */
        fun finish(context: Context) {
            context.startService(Intent(context, DemoRecordService::class.java).setAction(ACTION_FINISH))
        }

        fun start(
            context: Context,
            targetPackage: String,
        ) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, DemoRecordService::class.java).putExtra(TARGET_PACKAGE, targetPackage),
            )
        }
    }
}
