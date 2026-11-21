package xyz.her3.enco.device.a11y

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.shizuku.ShizukuStatus
import xyz.her3.enco.device.stage.PhoneControlSettings

internal object ScreenshotAccessibilityRecovery {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private val changes = MutableStateFlow(0L)

    fun settingsChanged() {
        changes.update { it + 1 }
    }

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun canRepair(context: Context): Boolean =
        PhoneControlSettings(context).recoverAccessibility && hasPermission(context) &&
            context.getSystemService(UserManager::class.java).isUserUnlocked

    suspend fun awaitRepair(context: Context): ScreenCaptureAccessibilityService? {
        ScreenCaptureAccessibilityService.service.value?.let { return it }
        if (!canRepair(context)) return null
        settingsChanged()
        return withTimeoutOrNull(13_000) { ScreenCaptureAccessibilityService.service.first { it != null } }
    }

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
            combine(changes, ScreenCaptureAccessibilityService.service) { _, service -> service }.collectLatest { service ->
                if (service != null) return@collectLatest
                var retryDelay = 5_000L
                while (canRepair(app)) {
                    try {
                        if (isEnabled(app)) delay(10_000)
                        if (canRepair(app)) repair(app)
                    } catch (error: SecurityException) {
                        Log.w("enco.device", "无障碍恢复授权失效", error)
                    }
                    delay(retryDelay)
                    retryDelay = (retryDelay * 2).coerceAtMost(600_000)
                }
            }
        }
        scope.launch {
            combine(ShizukuConnection.status, ScreenCaptureAccessibilityService.service) { shizuku, service ->
                shizuku == ShizukuStatus.CONNECTED && service == null
            }.distinctUntilChanged().collectLatest { needsReconnect ->
                if (!needsReconnect) return@collectLatest
                delay(5_000)
                if (!isEnabled(app) || canRepair(app)) return@collectLatest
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

    private suspend fun repair(context: Context) {
        val component = ComponentName(context, ScreenCaptureAccessibilityService::class.java)
        val resolver = context.contentResolver

        fun serviceList() =
            Settings.Secure
                .getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty()
                .split(':')
                .filter { it.isNotBlank() }
        val original = serviceList()
        val others = original.filterNot { ComponentName.unflattenFromString(it) == component }
        if (original != others) {
            if (!Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))) return
            delay(1_000)
        }
        if (!canRepair(context) || ScreenCaptureAccessibilityService.service.value != null) return
        val current = serviceList()
        val enabled =
            if (current.any { ComponentName.unflattenFromString(it) == component }) current else current + component.flattenToShortString()
        if (Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, enabled.joinToString(":"))) {
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
    }
}
