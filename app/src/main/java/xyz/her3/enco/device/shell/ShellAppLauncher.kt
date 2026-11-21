package xyz.her3.enco.device.shell

import android.util.Log
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object ShellAppLauncher {
    fun launchPackage(
        packageName: String,
        displayId: Int? = null,
    ): Boolean {
        if (!PACKAGE_NAME.matches(packageName)) return false
        val display =
            displayId
                ?.let {
                    listOf("--display", it.toString(), "--windowingMode", "1", "-f", "0x18000000")
                }.orEmpty()
        return start(
            listOf(
                "-a",
                "android.intent.action.MAIN",
                "-c",
                "android.intent.category.LAUNCHER",
                "-p",
                packageName,
            ) + display,
            packageName,
            logFailure = false,
        ) || startWithResolvedComponent(packageName, display) || (displayId == null && startWithMonkey(packageName))
    }

    fun launch(app: Int): Boolean {
        val target =
            when (app) {
                IEncoShellService.APP_SETTINGS -> {
                    listOf("-a", "android.settings.SETTINGS", "-p", SETTINGS_PACKAGE)
                }

                IEncoShellService.APP_WECHAT -> {
                    listOf("-n", "com.tencent.mm/.ui.LauncherUI")
                }

                IEncoShellService.APP_GMAIL -> {
                    listOf("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", GmailScreenReader.PACKAGE)
                }

                else -> {
                    return false
                }
            }
        return start(target, "目标编号=$app")
    }

    private fun start(
        target: List<String>,
        description: String,
        logFailure: Boolean = true,
    ): Boolean =
        runCommand(
            listOf("/system/bin/am", "start", "-W", "--user", "current") + target,
            description,
            "Status: ok",
            logFailure,
        )

    private fun startWithResolvedComponent(
        packageName: String,
        display: List<String>,
    ): Boolean {
        val component = resolveLauncherComponent(packageName) ?: return false
        return start(listOf("-n", component) + display, "$packageName（显式启动组件）")
    }

    private fun resolveLauncherComponent(packageName: String): String? {
        val process =
            try {
                ProcessBuilder(
                    listOf(
                        "/system/bin/cmd",
                        "package",
                        "resolve-activity",
                        "--brief",
                        "-a",
                        "android.intent.action.MAIN",
                        "-c",
                        "android.intent.category.LAUNCHER",
                        "-p",
                        packageName,
                    ),
                ).redirectErrorStream(true).start()
            } catch (error: IOException) {
                Log.w("enco.device", "无法解析应用启动组件", error)
                return null
            }
        return try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                Log.w("enco.device", "解析应用启动组件超时，$packageName")
                return null
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            output
                .lineSequence()
                .map(String::trim)
                .filter { it.startsWith("$packageName/") && COMPONENT_NAME.matches(it) }
                .lastOrNull()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun startWithMonkey(packageName: String): Boolean =
        runCommand(
            listOf("/system/bin/monkey", "-p", packageName, "-c", "android.intent.category.LAUNCHER", "1"),
            packageName,
            "Events injected: 1",
        )

    private fun runCommand(
        command: List<String>,
        description: String,
        successLine: String,
        logFailure: Boolean = true,
    ): Boolean {
        val process =
            try {
                ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start()
            } catch (error: IOException) {
                Log.w("enco.device", "无法启动应用启动器", error)
                return false
            }
        return try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                Log.w("enco.device", "启动目标应用超时，$description")
                return false
            }
            // 部分系统在 Intent 解析失败时仍返回退出码 0。
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val started = process.exitValue() == 0 && output.lineSequence().any { it.trim() == successLine }
            if (!started && logFailure) {
                val detail =
                    output
                        .lineSequence()
                        .take(4)
                        .joinToString(" | ")
                        .take(300)
                Log.w("enco.device", "目标应用启动失败，$description，$detail")
            }
            started
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val COMPONENT_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+/[A-Za-z0-9_$.]+")
}
