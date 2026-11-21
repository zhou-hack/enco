package xyz.her3.enco.device.shell

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.os.RemoteException
import android.util.Log
import android.view.KeyEvent
import org.lsposed.hiddenapibypass.HiddenApiBypass
import xyz.her3.enco.BuildConfig
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.system.exitProcess

class EncoShellService(
    private val context: Context,
) : IEncoShellService.Stub() {
    init {
        check(HiddenApiBypass.addHiddenApiExemptions("")) { "无法初始化助手进程的隐藏 API 访问" }
    }

    private val screen = MainScreenAutomation()
    private val callGate = ShellCallGate()
    private val screenExpiry = Executors.newSingleThreadScheduledExecutor()
    private var virtualStage: VirtualStage? = null
    private val screenshotRecovery = ScreenshotClientRecovery(context, ::reconnectScreenshotAccessibility)

    override fun getProcessUid(): Int = Process.myUid()

    override fun captureScreen(): ScreenFrame? = runAsService { screen.capture()?.also { expireScreenFrame(it.id) } }

    override fun tap(
        frameId: Long,
        x: Int,
        y: Int,
    ): Int = runAsService { screen.touch(frameId, x, y, x, y, swipe = false) }

    override fun swipe(
        frameId: Long,
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
    ): Int = runAsService { screen.touch(frameId, fromX, fromY, toX, toY, swipe = true) }

    override fun pressBack(): Boolean = runAsService { screen.pressKey(KeyEvent.KEYCODE_BACK) }

    override fun pressHome(): Boolean = runAsService { screen.pressKey(KeyEvent.KEYCODE_HOME) }

    override fun observeSettings(): SettingsFrame? = runAsService { screen.observeSettings() }

    override fun performSettingsAction(
        frameId: Long,
        target: Int,
        command: Int,
    ): Boolean = runAsService { screen.performSettingsAction(frameId, target, command) }

    override fun destroy() = exitProcess(0)

    override fun pasteWeChatText(
        frameId: Long,
        text: String,
    ): Boolean = runAsService { screen.pasteWeChatText(frameId, text) }

    override fun observeGmail(): String? = runAsService { screen.observeGmail() }

    override fun actInGmail(
        frameId: Long,
        target: Int,
        query: String?,
    ): Boolean = runAsService { screen.actInGmail(frameId, target, query) }

    override fun launchApp(app: Int): Boolean = runAsService { ShellAppLauncher.launch(app) }

    override fun grantSelfPermissions(): Int = runAsService { ShellPermissionGranter.grant() }

    override fun grantAccessibilityRecovery(): Boolean = runAsService { ShellPermissionGranter.grantAccessibilityRecovery() }

    override fun reconnectScreenshotAccessibility(): Boolean = runAsService { ShellPermissionGranter.reconnectScreenshotAccessibility() }

    override fun watchScreenshotClient(client: IBinder) {
        if (Binder.getCallingUid() != context.applicationInfo.uid) {
            throw SecurityException("只能监视 enco 自己的进程")
        }
        screenshotRecovery.watch(client)
    }

    override fun observeMainScreen(): ShellFrame? = runAsService { screen.observe()?.also { expireScreenFrame(it.id) } }

    private fun expireScreenFrame(id: Long) {
        // 调用方放弃当前帧时，也要释放独占的 UiAutomation 连接。
        screenExpiry.schedule({ runAsService { screen.expireFrame(id) } }, 3, TimeUnit.SECONDS)
    }

    override fun longPress(
        frameId: Long,
        x: Int,
        y: Int,
    ): Int = runAsService { screen.longPress(frameId, x, y) }

    override fun pressKey(keyCode: Int): Boolean = runAsService { screen.pressKey(keyCode) }

    override fun launchPackage(packageName: String): Boolean = runAsService { screen.launchPackage(packageName) }

    override fun setText(
        frameId: Long,
        path: IntArray,
        text: String,
        allowUnpreserved: Boolean,
    ): Int = runAsService { screen.setText(frameId, path, text, allowUnpreserved = allowUnpreserved) }

    override fun submitMainScreenText(
        frameId: Long,
        path: IntArray,
        text: String,
        allowUnpreserved: Boolean,
    ): Int = runAsService { screen.setText(frameId, path, text, submit = true, allowUnpreserved = allowUnpreserved) }

    override fun performNodeAction(
        frameId: Long,
        path: IntArray,
        action: Int,
    ): Int = runAsService { screen.performNodeAction(frameId, path, action) }

    override fun backOnMainScreen(frameId: Long): Int = runAsService { screen.backOnFrame(frameId) }

    override fun openVirtualStage(
        owner: IBinder,
        packages: Array<String>,
    ): IEncoVirtualStage? {
        enforceEncoCaller()
        if (packages.size !in 1..6 || packages.any { it == BuildConfig.APPLICATION_ID || !PACKAGE.matches(it) }) return null
        return runAsService {
            if (virtualStage != null) return@runAsService null
            val display =
                try {
                    ShellVirtualDisplay.open(context)
                } catch (error: Exception) {
                    Log.w("enco.device", "无法创建隔离虚拟屏", error)
                    null
                } ?: return@runAsService null
            val stage = VirtualStage(owner, display, packages.toSet())
            try {
                owner.linkToDeath(stage, 0)
            } catch (error: RemoteException) {
                display.close()
                Log.w("enco.device", "虚拟屏请求已断开", error)
                return@runAsService null
            }
            virtualStage = stage
            Log.i("enco.device", "虚拟屏已创建，显示 ${display.display.displayId}")
            stage
        }
    }

    private inner class VirtualStage(
        private val owner: IBinder,
        display: ShellVirtualDisplay,
        private val packages: Set<String>,
    ) : IEncoVirtualStage.Stub(),
        IBinder.DeathRecipient {
        private val id = display.display.displayId
        private val device = MainScreenAutomation(display)

        override fun getDisplayId(): Int = use(-1) { id }

        override fun launchPackage(packageName: String): Boolean =
            use(false) { packageName in packages && device.launchPackage(packageName) }

        override fun observe(): ShellFrame? = use(null) { device.observe() }

        override fun tap(
            frameId: Long,
            x: Int,
            y: Int,
        ): Int = use(ACTION_FAILED) { device.touch(frameId, x, y, x, y, swipe = false) }

        override fun longPress(
            frameId: Long,
            x: Int,
            y: Int,
        ): Int = use(ACTION_FAILED) { device.longPress(frameId, x, y) }

        override fun swipe(
            frameId: Long,
            fromX: Int,
            fromY: Int,
            toX: Int,
            toY: Int,
        ): Int = use(ACTION_FAILED) { device.touch(frameId, fromX, fromY, toX, toY, swipe = true) }

        override fun setText(
            frameId: Long,
            path: IntArray,
            text: String,
            submit: Boolean,
            allowUnpreserved: Boolean,
        ): Int = use(TEXT_INPUT_FAILED) { device.setText(frameId, path, text, submit, allowUnpreserved) }

        override fun back(frameId: Long): Int = use(ACTION_FAILED) { device.backOnFrame(frameId) }

        override fun performNodeAction(
            frameId: Long,
            path: IntArray,
            action: Int,
        ): Int = use(ACTION_FAILED) { device.performNodeAction(frameId, path, action) }

        override fun close() {
            enforceEncoCaller()
            closeStage()
        }

        override fun binderDied() = closeStage()

        private fun closeStage() =
            runAsService {
                if (virtualStage !== this) return@runAsService
                virtualStage = null
                owner.unlinkToDeath(this, 0)
                device.close()
                Log.i("enco.device", "虚拟屏已释放，显示 $id")
            }

        private fun <T> use(
            unavailable: T,
            action: () -> T,
        ): T {
            enforceEncoCaller()
            return runAsService { if (virtualStage === this) action() else unavailable }
        }
    }

    private fun enforceEncoCaller() {
        if (Binder.getCallingUid() != context.applicationInfo.uid) throw SecurityException("该入口只允许 enco 调用")
    }

    private fun <T> runAsService(action: () -> T): T =
        callGate.call {
            val identity = Binder.clearCallingIdentity()
            try {
                action()
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }

    private companion object {
        val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    }
}

internal class ShellCallGate(
    private val waitTimeoutMs: Long = 5_000,
) {
    private val lock = ReentrantLock(true)

    fun <T> call(action: () -> T): T {
        val acquired =
            try {
                lock.tryLock(waitTimeoutMs, TimeUnit.MILLISECONDS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw ShellCallTimeoutException(error)
            }
        if (!acquired) throw ShellCallTimeoutException()
        return try {
            action()
        } finally {
            lock.unlock()
        }
    }
}

internal class ShellCallTimeoutException(
    cause: Throwable? = null,
) : RuntimeException("助手进程调用排队超时", cause)
