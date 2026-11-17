package xyz.her3.enco.device.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputEvent
import java.nio.ByteBuffer

internal class ShellVirtualDisplay private constructor(
    private val screen: VirtualDisplay,
    private val reader: ImageReader,
) : AutoCloseable {
    val display: Display get() = screen.display
    private val frames = HandlerThread("enco-virtual-frames")
    private val frameLock = Any()
    private var latest: Image? = null
    private var launchTimestampNanos = 0L
    private var closed = false

    init {
        frames.start()
        reader.setOnImageAvailableListener({ source ->
            synchronized(frameLock) {
                if (!closed) {
                    source.acquireLatestImage()?.let { image ->
                        latest?.close()
                        latest = image
                    }
                }
            }
        }, Handler(frames.looper))
    }

    fun prepareForLaunch() =
        synchronized(frameLock) {
            // 合成器可能在清空队列后才送来旧帧，按渲染时间拦住它。
            launchTimestampNanos = System.nanoTime()
            latest?.close()
            latest = null
            reader.acquireLatestImage()?.close()
        }

    fun screenshot(): Bitmap? =
        synchronized(frameLock) {
            val image = latest ?: return@synchronized null
            if (image.timestamp <= launchTimestampNanos) return@synchronized null
            val plane = image.planes.single()
            if (plane.pixelStride != 4) return@synchronized null
            val rowBytes = image.width * 4
            val source = plane.buffer.duplicate()
            val buffer =
                if (plane.rowStride == rowBytes) {
                    source.rewind()
                    source
                } else {
                    ByteBuffer.allocateDirect(rowBytes * image.height).apply {
                        repeat(image.height) { row ->
                            val start = row * plane.rowStride
                            source.limit(start + rowBytes)
                            source.position(start)
                            put(source)
                        }
                        flip()
                    }
                }
            val pixels = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            try {
                pixels.copyPixelsFromBuffer(buffer)
                pixels
            } catch (error: RuntimeException) {
                pixels.recycle()
                throw error
            }
        }

    override fun close() {
        synchronized(frameLock) {
            if (closed) return
            closed = true
            latest?.close()
            latest = null
            reader.setOnImageAvailableListener(null, null)
        }
        try {
            screen.release()
        } finally {
            reader.close()
            frames.quitSafely()
        }
    }

    companion object {
        // 这些系统标志只在 Shizuku 助手进程使用。
        private const val SUPPORTS_TOUCH = 1 shl 6
        private const val DESTROY_ON_REMOVAL = 1 shl 8
        private const val TRUSTED = 1 shl 10
        private const val OWN_FOCUS = 1 shl 14
        private const val KEEP_MAIN_FOCUS = 1 shl 16

        @SuppressLint("WrongConstant") // 系统焦点标志在 SDK 的参数白名单之外，创建后检查实际生效的标志。
        @Suppress("DEPRECATION")
        fun open(context: Context): ShellVirtualDisplay? {
            if (Build.VERSION.SDK_INT < 34) return null
            val mainFocusFlags =
                Display::class.java.getField("FLAG_OWN_FOCUS").getInt(null) or
                    Display::class.java.getField("FLAG_STEAL_TOP_FOCUS_DISABLED").getInt(null)
            val shell = context.createPackageContext("com.android.shell", 0)
            val manager = shell.getSystemService(DisplayManager::class.java)
            val metrics = DisplayMetrics()
            manager.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(metrics) ?: return null
            val reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 3)
            var display: VirtualDisplay? = null
            var opened = false
            try {
                // Android 的窗口观察器跳过私有虚拟屏。显式限制为自身内容，禁止镜像主屏。
                val flags =
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                        SUPPORTS_TOUCH or DESTROY_ON_REMOVAL or TRUSTED or OWN_FOCUS or KEEP_MAIN_FOCUS
                display =
                    manager.createVirtualDisplay(
                        "enco-task",
                        metrics.widthPixels,
                        metrics.heightPixels,
                        metrics.densityDpi,
                        reader.surface,
                        flags,
                    )
                if (display == null || display.display.flags and mainFocusFlags != mainFocusFlags) return null
                return ShellVirtualDisplay(display, reader).also { opened = true }
            } finally {
                if (!opened) {
                    try {
                        display?.release()
                    } finally {
                        reader.close()
                    }
                }
            }
        }
    }
}

internal fun InputEvent.targetDisplay(displayId: Int) {
    if (displayId == Display.DEFAULT_DISPLAY) return
    InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(this, displayId)
}
