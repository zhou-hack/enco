package xyz.her3.enco.device.shell

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class ScreenshotClientRecovery(
    private val context: Context,
    private val reconnect: () -> Boolean,
) {
    private val worker = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private var client: IBinder? = null
    private var recipient: IBinder.DeathRecipient? = null
    private var pending: ScheduledFuture<*>? = null

    @Synchronized
    fun watch(next: IBinder) {
        if (client === next) return
        recipient?.let { client?.unlinkToDeath(it, 0) }
        pending?.cancel(false)
        val listener = IBinder.DeathRecipient { clientDied(next) }
        client = next
        recipient = listener
        try {
            next.linkToDeath(listener, 0)
        } catch (_: RemoteException) {
            clientDied(next)
        }
    }

    @Synchronized
    private fun clientDied(deadClient: IBinder) {
        if (client !== deadClient) return
        client = null
        recipient = null
        // 留出系统自行恢复的时间。新进程若已连上，交由其检查绑定状态。
        pending = worker.schedule(::reconnectIfAppStoppedUnexpectedly, 5, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun reconnectIfAppStoppedUnexpectedly() {
        if (client != null) return
        try {
            val info = context.packageManager.getApplicationInfo(context.packageName, 0)
            if (info.flags and ApplicationInfo.FLAG_STOPPED == 0 && reconnect()) {
                Log.i("enco.device", "App 进程退出后已请求重新绑定无障碍截图服务")
            }
        } catch (error: PackageManager.NameNotFoundException) {
            Log.i("enco.device", "enco 已卸载，跳过无障碍截图服务恢复", error)
        } catch (error: RuntimeException) {
            Log.w("enco.device", "App 进程退出后无法恢复无障碍截图服务", error)
        }
    }
}
