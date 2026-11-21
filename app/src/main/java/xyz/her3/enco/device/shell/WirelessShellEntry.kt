package xyz.her3.enco.device.shell

import android.os.Looper
import android.os.Parcel
import android.os.Process
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

internal object WirelessShellProtocol {
    const val VERSION = 0x454E0002
    const val MAX_FRAME_BYTES = 1_048_576
    const val OBSERVE = 1
    const val TAP = 2
    const val LONG_PRESS = 3
    const val SWIPE = 4
    const val GRANT_RECOVERY = 5
    const val LAUNCH_PACKAGE = 6
}

/** 由本机 ADB 启动，固定请求从当前 ADB 流收发。 */
object WirelessShellEntry {
    @JvmStatic
    @Suppress("DEPRECATION")
    fun main(args: Array<String>) {
        check(args.isEmpty() && Process.myUid() == 2000)
        check(HiddenApiBypass.addHiddenApiExemptions(""))
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        thread(name = "enco-wireless-control") {
            try {
                serve()
            } finally {
                exitProcess(0)
            }
        }
        Looper.loop()
    }

    private fun serve() {
        val input = DataInputStream(BufferedInputStream(System.`in`))
        val output = DataOutputStream(BufferedOutputStream(System.out))
        if (input.readInt() != WirelessShellProtocol.VERSION) return
        output.writeInt(WirelessShellProtocol.VERSION)
        output.writeInt(Process.myUid())
        output.flush()
        val screen = MainScreenAutomation()
        try {
            while (true) {
                val command = input.readUnsignedByte()
                when (command) {
                    WirelessShellProtocol.OBSERVE -> {
                        output.writeFrame(screen.observe())
                    }

                    WirelessShellProtocol.GRANT_RECOVERY -> {
                        output.writeBoolean(ShellPermissionGranter.grantAccessibilityRecovery())
                    }

                    WirelessShellProtocol.LAUNCH_PACKAGE -> {
                        output.writeBoolean(screen.launchPackage(input.readUTF()))
                    }

                    WirelessShellProtocol.TAP, WirelessShellProtocol.LONG_PRESS, WirelessShellProtocol.SWIPE -> {
                        val frame = input.readLong()
                        val x = input.readInt()
                        val y = input.readInt()
                        val toX = input.readInt()
                        val toY = input.readInt()
                        val result =
                            if (command == WirelessShellProtocol.LONG_PRESS) {
                                screen.longPress(frame, x, y)
                            } else {
                                screen.touch(frame, x, y, toX, toY, command == WirelessShellProtocol.SWIPE)
                            }
                        output.writeInt(result)
                    }

                    else -> {
                        return
                    }
                }
                output.flush()
            }
        } catch (_: EOFException) {
            // 调试连接断开或任务结束，释放 UiAutomation。
        } finally {
            screen.close()
        }
    }

    private fun DataOutputStream.writeFrame(frame: ShellFrame?) {
        if (frame == null) {
            writeInt(0)
            return
        }
        frame.image?.recycle()
        frame.image = null
        val parcel = Parcel.obtain()
        val bytes =
            try {
                frame.writeToParcel(parcel, 0)
                parcel.marshall()
            } finally {
                parcel.recycle()
            }
        if (bytes.size > WirelessShellProtocol.MAX_FRAME_BYTES) {
            writeInt(0)
        } else {
            writeInt(bytes.size)
            write(bytes)
        }
    }
}
