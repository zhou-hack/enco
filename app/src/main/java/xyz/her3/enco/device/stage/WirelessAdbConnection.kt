package xyz.her3.enco.device.stage

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.device.a11y.AccessibilityDevice
import xyz.her3.enco.device.a11y.ScreenshotAccessibilityRecovery
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.shell.WirelessShellEntry
import xyz.her3.enco.device.shell.WirelessShellProtocol
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

internal class WirelessAdbConnection private constructor(
    private val manager: AbsAdbConnectionManager,
    private val stream: AdbStream,
) : Closeable {
    private val input = DataInputStream(stream.openInputStream().buffered())
    private val output = DataOutputStream(stream.openOutputStream().buffered())
    private val registered = AtomicBoolean()

    fun observe(): ShellFrame? {
        output.writeByte(WirelessShellProtocol.OBSERVE)
        output.flush()
        val size = input.readInt()
        if (size == 0) return null
        if (size !in 1..WirelessShellProtocol.MAX_FRAME_BYTES) throw IOException("无线助手返回的界面过大")
        val bytes = ByteArray(size).also(input::readFully)
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            ShellFrame.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    fun inject(
        frame: Long,
        touch: AccessibilityDevice.Touch,
        longPress: Boolean,
    ): Int {
        val command =
            when {
                longPress -> WirelessShellProtocol.LONG_PRESS
                touch.isSwipe -> WirelessShellProtocol.SWIPE
                else -> WirelessShellProtocol.TAP
            }
        output.writeByte(command)
        output.writeLong(frame)
        output.writeInt(touch.x)
        output.writeInt(touch.y)
        output.writeInt(touch.toX)
        output.writeInt(touch.toY)
        output.flush()
        return input.readInt()
    }

    fun grantRecovery(): Boolean {
        output.writeByte(WirelessShellProtocol.GRANT_RECOVERY)
        output.flush()
        return input.readBoolean()
    }

    fun launchPackage(packageName: String): Boolean {
        output.writeByte(WirelessShellProtocol.LAUNCH_PACKAGE)
        output.writeUTF(packageName)
        output.flush()
        return input.readBoolean()
    }

    override fun close() {
        try {
            stream.close()
        } finally {
            try {
                manager.close()
            } finally {
                if (registered.compareAndSet(true, false)) activeConnections.update { it - 1 }
            }
        }
    }

    private fun handshake() {
        output.writeInt(WirelessShellProtocol.VERSION)
        output.flush()
        if (input.readInt() != WirelessShellProtocol.VERSION || input.readInt() != 2000) {
            throw IOException("无线调试助手身份或版本不符")
        }
        registered.set(true)
        activeConnections.update { it + 1 }
    }

    companion object {
        private const val LOOPBACK = "127.0.0.1"
        private const val PREFERENCES = "wireless_debugging"
        private const val PAIRED = "paired"
        private const val CONNECT_PORT = "connect_port"
        private const val AUTO_ENABLE = "auto_enable"
        private const val SYSTEM_WIRELESS_SETTING = "adb_wifi_enabled"
        private val apkPath = Regex("/[A-Za-z0-9/_~.=+-]+\\.apk")
        private val activeConnections = MutableStateFlow(0)
        private val lastEnableAttempt = AtomicLong(-60_000L)
        val connections = activeConnections.asStateFlow()

        fun isPaired(context: Context): Boolean = preferences(context).getBoolean(PAIRED, false)

        fun autoEnable(context: Context): Boolean = preferences(context).getBoolean(AUTO_ENABLE, false)

        fun setAutoEnable(
            context: Context,
            enabled: Boolean,
        ) {
            preferences(context).edit().putBoolean(AUTO_ENABLE, enabled).apply()
        }

        fun setPort(
            context: Context,
            port: Int,
        ) {
            require(port in 1..65535)
            preferences(context).edit().putInt(CONNECT_PORT, port).apply()
        }

        suspend fun pair(
            context: Context,
            port: Int?,
            code: String,
        ): Boolean {
            val normalized =
                code
                    .filterNot { it.isWhitespace() || it == '-' }
                    .map { it.digitToIntOrNull() }
                    .takeIf {
                        it.size == 6 && it.none { digit -> digit == null }
                    }?.joinToString("") ?: return false
            val pairingPort = port ?: discover(context, "_adb-tls-pairing._tcp.") ?: return false
            if (pairingPort !in 1..65535) return false
            return runInterruptible(Dispatchers.IO) {
                manager(context).use { adb ->
                    adb.pair(LOOPBACK, pairingPort, normalized).also { paired ->
                        if (paired) preferences(context).edit().putBoolean(PAIRED, true).apply()
                    }
                }
            }
        }

        suspend fun open(context: Context): WirelessAdbConnection? {
            if (!isPaired(context)) return null
            awaitWirelessDebugging(context)
            val cached = preferences(context).getInt(CONNECT_PORT, 0)
            if (cached in 1..65535) tryOpen(context, cached)?.let { return it }
            val advertised = discover(context, "_adb-tls-connect._tcp.") ?: return null
            if (advertised == cached) return null
            return tryOpen(context, advertised)?.also { setPort(context, advertised) }
        }

        private suspend fun awaitWirelessDebugging(context: Context) {
            if (!autoEnable(context) || !ScreenshotAccessibilityRecovery.hasPermission(context)) return
            val resolver = context.contentResolver
            if (Settings.Global.getInt(resolver, SYSTEM_WIRELESS_SETTING, -1) != 0) return
            val previous = lastEnableAttempt.get()
            val now = SystemClock.elapsedRealtime()
            if (now - previous < 60_000L || !lastEnableAttempt.compareAndSet(previous, now)) return
            if (Settings.Global.putInt(resolver, SYSTEM_WIRELESS_SETTING, 1)) delay(2_500)
        }

        private suspend fun tryOpen(
            context: Context,
            port: Int,
        ): WirelessAdbConnection? {
            val source = context.applicationInfo.sourceDir
            if (!apkPath.matches(source)) return null
            var connection: WirelessAdbConnection? = null
            var active = false
            return try {
                val opened =
                    withTimeoutOrNull(4_000) {
                        runInterruptible(Dispatchers.IO) {
                            val adb = manager(context)
                            try {
                                if (!adb.connect(LOOPBACK, port)) throw IOException("无线调试连接被拒绝")
                                val entry = WirelessShellEntry::class.java.name
                                val stream = adb.openStream("exec:CLASSPATH=$source /system/bin/app_process /system/bin $entry")
                                WirelessAdbConnection(adb, stream).also {
                                    connection = it
                                    it.handshake()
                                }
                            } finally {
                                if (connection == null) adb.close()
                            }
                        }
                    }
                active = opened != null
                opened
            } catch (error: IOException) {
                Log.i("enco.device", "本机无线调试未连接：${error.javaClass.simpleName}")
                null
            } catch (_: InterruptedException) {
                null
            } finally {
                if (!active) connection?.close()
            }
        }

        private fun manager(context: Context): AbsAdbConnectionManager {
            val identity = WirelessAdbIdentity.load(context)
            return object : AbsAdbConnectionManager() {
                override fun getPrivateKey() = identity.key

                override fun getCertificate() = identity.certificate

                override fun getDeviceName() = "enco"
            }.apply {
                setApi(Build.VERSION.SDK_INT)
                setTimeout(2, TimeUnit.SECONDS)
                setThrowOnUnauthorised(true)
            }
        }

        private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

        @Suppress("DEPRECATION")
        private suspend fun discover(
            context: Context,
            type: String,
        ): Int? =
            withTimeoutOrNull(2_000) {
                suspendCancellableCoroutine { continuation ->
                    val manager = context.getSystemService(NsdManager::class.java)
                    val local =
                        NetworkInterface
                            .getNetworkInterfaces()
                            .toList()
                            .flatMap { it.inetAddresses.toList() }
                            .toSet()
                    val completed = AtomicBoolean()
                    val listener =
                        object : NsdManager.DiscoveryListener {
                            override fun onDiscoveryStarted(serviceType: String) = Unit

                            override fun onDiscoveryStopped(serviceType: String) = Unit

                            override fun onStartDiscoveryFailed(
                                serviceType: String,
                                errorCode: Int,
                            ) = Unit

                            override fun onStopDiscoveryFailed(
                                serviceType: String,
                                errorCode: Int,
                            ) = Unit

                            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                                if (!continuation.isActive) return
                                try {
                                    manager.resolveService(
                                        serviceInfo,
                                        object : NsdManager.ResolveListener {
                                            override fun onResolveFailed(
                                                serviceInfo: NsdServiceInfo,
                                                errorCode: Int,
                                            ) = Unit

                                            override fun onServiceResolved(info: NsdServiceInfo) {
                                                if (info.host in local && info.port in 1..65535 && completed.compareAndSet(false, true)) {
                                                    continuation.resume(info.port)
                                                }
                                            }
                                        },
                                    )
                                } catch (error: IllegalArgumentException) {
                                    Log.d("enco.device", "无线调试发现已结束：${error.javaClass.simpleName}")
                                }
                            }
                        }
                    manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                    continuation.invokeOnCancellation { completed.set(true) }
                    continuation.context[kotlinx.coroutines.Job]?.invokeOnCompletion { stopDiscovery(manager, listener) }
                }
            }

        private fun stopDiscovery(
            manager: NsdManager,
            listener: NsdManager.DiscoveryListener,
        ) {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (_: IllegalArgumentException) {
                // 发现请求已经结束。
            }
        }
    }
}
