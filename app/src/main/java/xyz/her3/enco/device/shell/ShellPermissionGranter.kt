package xyz.her3.enco.device.shell

import android.Manifest
import android.os.Build
import android.provider.Settings
import android.util.Log
import xyz.her3.enco.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object ShellPermissionGranter {
    const val OVERLAY_COMMAND_SUCCEEDED = 1
    const val NOTIFICATION_COMMAND_SUCCEEDED = 1 shl 1
    private const val ACCESSIBILITY_COMMAND_SUCCEEDED = 1 shl 2
    private const val LOG_TAG = "enco.device"
    private const val COMMAND_TIMEOUT_SECONDS = 10L

    fun grant(): Int {
        var result = 0
        val overlayArgs =
            listOf(
                "/system/bin/appops",
                "set",
                BuildConfig.APPLICATION_ID,
                "SYSTEM_ALERT_WINDOW",
                "allow",
            )
        if (runCommand(overlayArgs)) result = result or OVERLAY_COMMAND_SUCCEEDED

        val notificationGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                runCommand(
                    listOf(
                        "/system/bin/pm",
                        "grant",
                        BuildConfig.APPLICATION_ID,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ),
                )
        if (notificationGranted) result = result or NOTIFICATION_COMMAND_SUCCEEDED
        if (enableScreenshotAccessibility()) result = result or ACCESSIBILITY_COMMAND_SUCCEEDED
        return result
    }

    private val screenshotComponent = "${BuildConfig.APPLICATION_ID}/.device.a11y.ScreenCaptureAccessibilityService"

    fun grantAccessibilityRecovery(): Boolean =
        runCommand(
            listOf("/system/bin/pm", "grant", "--user", "current", BuildConfig.APPLICATION_ID, Manifest.permission.WRITE_SECURE_SETTINGS),
        )

    private fun enableScreenshotAccessibility(): Boolean {
        val enabled = readAccessibilityServices() ?: return false
        if (enabled.none(::isScreenshotService) && !writeAccessibilityServices(enabled + screenshotComponent)) return false
        return putSecure(Settings.Secure.ACCESSIBILITY_ENABLED, "1")
    }

    fun reconnectScreenshotAccessibility(): Boolean {
        val enabled = readAccessibilityServices() ?: return false
        if (enabled.none(::isScreenshotService)) return false
        // 让系统重新绑定已获授权的服务，同时保留其余组件。
        if (!writeAccessibilityServices(enabled.filterNot(::isScreenshotService))) return false
        val current = readAccessibilityServices() ?: enabled.filterNot(::isScreenshotService)
        return writeAccessibilityServices(current.filterNot(::isScreenshotService) + screenshotComponent) &&
            putSecure(Settings.Secure.ACCESSIBILITY_ENABLED, "1")
    }

    private fun isScreenshotService(component: String): Boolean =
        component == screenshotComponent || component == screenshotComponent.replace("/.", "/${BuildConfig.APPLICATION_ID}.")

    private fun readAccessibilityServices(): List<String>? =
        commandOutput(secureSettings("get", Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
            ?.let { output -> output.trim().split(':').filter { it.isNotBlank() && it != "null" } }

    private fun writeAccessibilityServices(services: List<String>): Boolean =
        putSecure(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services.joinToString(":"))

    private fun putSecure(
        key: String,
        value: String,
    ): Boolean = runCommand(secureSettings("put", key, value))

    private fun secureSettings(
        operation: String,
        vararg arguments: String,
    ): List<String> = listOf("/system/bin/settings", "--user", "current", operation, "secure", *arguments)

    private fun runCommand(arguments: List<String>): Boolean = commandOutput(arguments) != null

    private fun commandOutput(arguments: List<String>): String? {
        val process =
            try {
                ProcessBuilder(arguments).redirectErrorStream(true).start()
            } catch (error: IOException) {
                Log.w(LOG_TAG, "无法启动固定授权命令", error)
                return null
            }
        return try {
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                Log.w(LOG_TAG, "固定授权命令执行超时")
                return null
            }
            if (process.exitValue() == 0) process.inputStream.bufferedReader().use { it.readText() } else null
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            Log.w(LOG_TAG, "固定授权命令被中断", error)
            null
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
