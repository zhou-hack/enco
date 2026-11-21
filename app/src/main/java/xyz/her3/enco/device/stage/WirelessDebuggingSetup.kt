package xyz.her3.enco.device.stage

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R

internal object WirelessDebuggingSetup {
    private const val CHANNEL = "enco_wireless_pairing"
    private const val NOTIFICATION_ID = 29
    const val INPUT = "wireless_pairing"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val status = MutableStateFlow<Int?>(null)
    val result = status.asStateFlow()

    fun showPairingNotification(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.phone_control_wireless), NotificationManager.IMPORTANCE_HIGH),
        )
        val reply =
            PendingIntent.getBroadcast(
                context,
                NOTIFICATION_ID,
                Intent(context, WirelessPairingReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
        val remoteInput =
            RemoteInput
                .Builder(INPUT)
                .setLabel(context.getString(R.string.phone_control_pairing_input))
                .build()
        val action =
            Notification.Action
                .Builder(null, context.getString(R.string.phone_control_pair), reply)
                .addRemoteInput(remoteInput)
                .build()
        manager.notify(
            NOTIFICATION_ID,
            Notification
                .Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(context.getString(R.string.phone_control_wireless))
                .setContentText(context.getString(R.string.phone_control_pairing_notification))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setTimeoutAfter(120_000)
                .addAction(action)
                .build(),
        )
        return true
    }

    fun pair(
        context: Context,
        code: String,
        port: Int?,
        onComplete: () -> Unit = {},
    ) {
        scope.launch {
            try {
                status.value = R.string.phone_control_pairing_busy
                val paired = withTimeoutOrNull(12_000) { WirelessAdbConnection.pair(context, port, code) } == true
                status.value = if (paired) R.string.phone_control_paired else R.string.phone_control_pairing_failed
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("enco.device", "本机无线调试配对失败：${error.javaClass.simpleName}")
                status.value = R.string.phone_control_pairing_failed
            } finally {
                context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                onComplete()
            }
        }
    }
}

class WirelessPairingReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(WirelessDebuggingSetup.INPUT)?.toString() ?: return
        val parts = reply.trim().split(Regex("\\s+"), limit = 2)
        val port = if (parts.size == 2) parts[0].toIntOrNull() ?: return else null
        val pending = goAsync()
        WirelessDebuggingSetup.pair(context.applicationContext, parts.last(), port, pending::finish)
    }
}
