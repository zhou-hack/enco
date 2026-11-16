package xyz.her3.enco.device.a11y

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.shizuku.ShizukuStatus

internal object ScreenshotAccessibilityRecovery {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

    fun isEnabled(context: Context): Boolean {
        val component = ComponentName(context, ScreenCaptureAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        return enabled.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
    }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            combine(ShizukuConnection.status, ScreenCaptureAccessibilityService.service) { shizuku, service ->
                shizuku == ShizukuStatus.CONNECTED && service == null
            }.distinctUntilChanged().collectLatest { needsReconnect ->
                if (!needsReconnect) return@collectLatest
                delay(5_000)
                if (!isEnabled(app)) return@collectLatest
                try {
                    if (ShizukuConnection.withScreenService { it.reconnectScreenshotAccessibility() }) {
                        Log.i("enco.device", "已请求系统重新绑定无障碍截图服务")
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.device", "无障碍截图服务恢复失败", error)
                }
            }
        }
    }
}
