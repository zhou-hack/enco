package xyz.her3.enco.device.stage

import android.content.Context
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.core.agent.AppPerformResult
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard
import xyz.her3.enco.device.a11y.AccessibilityDevice
import xyz.her3.enco.device.a11y.GestureFallback
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.a11y.ScreenshotAccessibilityRecovery
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.shell.IEncoShellService
import xyz.her3.enco.device.shell.ShellCallTimeoutException
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.shizuku.ShizukuStatus
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class PhoneControlSettings(
    context: Context,
) {
    private val preferences = context.getSharedPreferences("phone_control", Context.MODE_PRIVATE)

    var legacyMode: Boolean
        get() = preferences.getBoolean("legacy_shizuku", false)
        set(value) {
            preferences.edit().putBoolean("legacy_shizuku", value).apply()
        }

    var privilegedTransport: PrivilegedTransport
        get() =
            PrivilegedTransport.entries.firstOrNull { it.name == preferences.getString("privileged_transport", null) }
                ?: PrivilegedTransport.AUTO
        set(value) {
            preferences.edit().putString("privileged_transport", value.name).apply()
        }

    var recoverAccessibility: Boolean
        get() = preferences.getBoolean("recover_accessibility", false)
        set(value) {
            preferences.edit().putBoolean("recover_accessibility", value).apply()
        }

    /** 发给模型之前是否在本机遮盖敏感内容。默认开启。 */
    var redactBeforeSend: Boolean
        get() = preferences.getBoolean("redact_before_send", true)
        set(value) {
            preferences.edit().putBoolean("redact_before_send", value).apply()
        }
}

internal enum class PrivilegedTransport { AUTO, SHIZUKU, WIRELESS_ADB, OFF }

internal class PhoneControlRouter(
    private val context: Context,
) {
    private val settings = PhoneControlSettings(context)

    fun ready(stage: StageKind): Boolean {
        if (stage == StageKind.MAIN && !settings.legacyMode) {
            if (ScreenCaptureAccessibilityService.service.value?.controlAvailable() == true) return true
            if (ScreenshotAccessibilityRecovery.canRepair(context)) return true
        }
        return allowsShizuku(stage) && ShizukuConnection.status.value == ShizukuStatus.CONNECTED
    }

    fun allowsShizuku(stage: StageKind): Boolean =
        stage == StageKind.VIRTUAL_DISPLAY || settings.legacyMode ||
            settings.privilegedTransport in setOf(PrivilegedTransport.AUTO, PrivilegedTransport.SHIZUKU)

    suspend fun grantRecovery(): Boolean {
        val channel = privilegedChannel() ?: return false
        return try {
            runInterruptible(Dispatchers.IO, channel::grantRecovery)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { channel.close() }
        }
    }

    suspend fun <T> run(
        stage: StageKind,
        packages: Set<String>,
        inaccessible: () -> T,
        stopped: () -> T,
        run: suspend (PhoneControlDevice) -> T,
    ): T {
        if (stage == StageKind.VIRTUAL_DISPLAY) {
            return ShizukuConnection.withVirtualScreenDevice(packages, run) ?: inaccessible()
        }
        if (settings.legacyMode) return ShizukuConnection.withMainScreenDevice(run)
        val accessibility = ScreenshotAccessibilityRecovery.awaitRepair(context)?.takeIf { it.controlAvailable() }
        if (accessibility == null) {
            if (!allowsShizuku(stage) || ShizukuConnection.status.value != ShizukuStatus.CONNECTED) return inaccessible()
            return ShizukuConnection.withMainScreenDevice(run)
        }
        val transport = settings.privilegedTransport
        val channel = privilegedChannel(transport)
        val device =
            AccessibilityDevice(accessibility, channel?.let(::gestureFallback)) { packageName ->
                if (packageName !in packages || channel == null) return@AccessibilityDevice false
                launchPackage(channel, packageName) ||
                    (
                        transport == PrivilegedTransport.AUTO && channel is WirelessChannel &&
                            shizukuChannel()?.let { launchPackage(it, packageName) } == true
                    )
            }
        Log.i("enco.device", "手机任务后端：无障碍")
        try {
            return coroutineScope {
                val task = async { run(device) }
                val availability =
                    async {
                        while (accessibility.controlAvailable()) delay(200)
                        stopped()
                    }
                try {
                    select {
                        task.onAwait { it }
                        availability.onAwait { it }
                    }
                } finally {
                    availability.cancel()
                    task.cancel()
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { channel?.close() }
        }
    }

    private suspend fun privilegedChannel(transport: PrivilegedTransport = settings.privilegedTransport): PrivilegedChannel? {
        if (transport == PrivilegedTransport.WIRELESS_ADB || transport == PrivilegedTransport.AUTO) {
            try {
                WirelessAdbConnection.open(context)?.let { return WirelessChannel(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("enco.device", "无线调试通道不可用：${error.javaClass.simpleName}")
            }
        }
        return if (transport == PrivilegedTransport.SHIZUKU || transport == PrivilegedTransport.AUTO) shizukuChannel() else null
    }

    private suspend fun shizukuChannel(): ShizukuChannel? = ShizukuConnection.connectedScreenService()?.let(::ShizukuChannel)

    private suspend fun launchPackage(
        channel: PrivilegedChannel,
        packageName: String,
    ): Boolean {
        val launched =
            try {
                withTimeoutOrNull(3_000) {
                    runInterruptible(Dispatchers.IO) { channel.launchPackage(packageName) }
                }
            } catch (_: RemoteException) {
                null
            } catch (_: IOException) {
                null
            } catch (_: ShellCallTimeoutException) {
                false
            }
        if (launched == null) withContext(Dispatchers.IO) { channel.close() }
        Log.i("enco.device", "启动目标应用，通道=${channel.name}，结果=$launched")
        return launched == true
    }
}

private interface PrivilegedChannel {
    val name: String

    fun observe(): ShellFrame?

    fun launchPackage(packageName: String): Boolean

    fun inject(
        frame: Long,
        touch: AccessibilityDevice.Touch,
        longPress: Boolean,
    ): Int

    fun grantRecovery(): Boolean

    fun close() = Unit
}

private class ShizukuChannel(
    private val helper: IEncoShellService,
) : PrivilegedChannel {
    override val name = "shizuku"

    override fun observe(): ShellFrame? = helper.observeMainScreen()

    override fun launchPackage(packageName: String): Boolean = helper.launchPackage(packageName)

    override fun inject(
        frame: Long,
        touch: AccessibilityDevice.Touch,
        longPress: Boolean,
    ): Int =
        when {
            longPress -> helper.longPress(frame, touch.x, touch.y)
            touch.isSwipe -> helper.swipe(frame, touch.x, touch.y, touch.toX, touch.toY)
            else -> helper.tap(frame, touch.x, touch.y)
        }

    override fun grantRecovery(): Boolean = helper.grantAccessibilityRecovery()
}

private class WirelessChannel(
    private val connection: WirelessAdbConnection,
) : PrivilegedChannel {
    override val name = "wireless_adb"
    private val closed = AtomicBoolean()

    override fun observe(): ShellFrame? = if (closed.get()) null else connection.observe()

    override fun launchPackage(packageName: String): Boolean = !closed.get() && connection.launchPackage(packageName)

    override fun inject(
        frame: Long,
        touch: AccessibilityDevice.Touch,
        longPress: Boolean,
    ): Int = if (closed.get()) IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE else connection.inject(frame, touch, longPress)

    override fun grantRecovery(): Boolean = !closed.get() && connection.grantRecovery()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            connection.close()
        } catch (error: IOException) {
            Log.w("enco.device", "无线调试通道关闭失败：${error.javaClass.simpleName}")
        }
    }
}

private fun gestureFallback(channel: PrivilegedChannel) =
    GestureFallback { screen, action, touch ->
        PhoneTaskOverlayService.withoutOverlay {
            try {
                runInterruptible(Dispatchers.IO) {
                    val fresh = channel.observe()?.toObservation() ?: return@runInterruptible AppPerformResult.AUTOMATION_UNAVAILABLE
                    val expected = AppActionGuard.target(screen, action)
                    if (screen.packageName != fresh.packageName || expected != AppActionGuard.target(fresh, action) ||
                        (expected == null && screen.rawNodes != fresh.rawNodes) ||
                        AppActionGuard.decide(fresh, action, requireExternalConfirmation = true) != AppActionDecision.ALLOW
                    ) {
                        return@runInterruptible AppPerformResult.TARGET_CHANGED
                    }
                    val result = channel.inject(fresh.id, touch, action is Action.LongPress)
                    when (result) {
                        IEncoShellService.ACTION_DISPATCHED -> AppPerformResult.DISPATCHED
                        IEncoShellService.ACTION_TARGET_CHANGED -> AppPerformResult.TARGET_CHANGED
                        IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE -> AppPerformResult.AUTOMATION_UNAVAILABLE
                        IEncoShellService.ACTION_UNKNOWN -> AppPerformResult.DEVICE_UNKNOWN
                        else -> AppPerformResult.INJECTION_FAILED
                    }
                }
            } catch (_: RemoteException) {
                AppPerformResult.DEVICE_UNKNOWN
            } catch (_: IOException) {
                AppPerformResult.DEVICE_UNKNOWN
            }
        }
    }
