package xyz.her3.enco.device

import android.app.KeyguardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore.Images.Media
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.shizuku.ShizukuConnection
import xyz.her3.enco.device.shizuku.ShizukuStatus
import xyz.her3.enco.ui.MainActivity
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

internal object ScreenCapture {
    class OwnWindowException : IllegalStateException()

    suspend fun capture(context: Context): Bitmap =
        PhoneTaskOverlayService.withoutOverlay {
            check(context.getSystemService(PowerManager::class.java).isInteractive)
            check(!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            if (MainActivity.hasVisibleWindow) throw OwnWindowException()
            val windowVisits = MainActivity.windowVisits
            val image = captureDisplay()
            if (MainActivity.hasVisibleWindow || MainActivity.windowVisits != windowVisits) {
                image.recycle()
                throw OwnWindowException()
            }
            image
        }

    private suspend fun captureDisplay(): Bitmap {
        if (ShizukuConnection.status.value == ShizukuStatus.CONNECTED) {
            try {
                val image = ShizukuConnection.withScreenService { it.captureScreen()?.image }
                if (image != null) {
                    Log.i("enco.device", "主屏截图成功（Shizuku）")
                    return image
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("enco.device", "Shizuku 截图失败，尝试无障碍截图", error)
            }
        }
        val service = checkNotNull(ScreenCaptureAccessibilityService.service.value) { "无障碍截图服务未连接" }
        val image = checkNotNull(withTimeoutOrNull(4_000) { service.capture() }) { "无障碍截图超时" }
        Log.i("enco.device", "主屏截图成功（无障碍）")
        return image
    }

    suspend fun saveToGallery(
        context: Context,
        bitmap: Bitmap,
    ) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(Media.DISPLAY_NAME, "enco_${System.currentTimeMillis()}.png")
                put(Media.MIME_TYPE, "image/png")
                put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/enco")
                put(Media.IS_PENDING, 1)
            }
        val uri = checkNotNull(resolver.insert(Media.EXTERNAL_CONTENT_URI, values))
        var published = false
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            ensureActive()
            values.clear()
            values.put(Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1)
            published = true
        } finally {
            if (!published) resolver.delete(uri, null, null)
        }
    }

    suspend fun imageDataUrl(
        bitmap: Bitmap,
        maxLongSide: Int = 1280,
    ): String =
        withContext(Dispatchers.Default) {
            val scale = maxLongSide.toFloat() / maxOf(bitmap.width, bitmap.height)
            val image =
                if (scale >= 1) {
                    bitmap
                } else {
                    Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                        (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                        true,
                    )
                }
            try {
                val bytes = ByteArrayOutputStream()
                check(image.compress(Bitmap.CompressFormat.JPEG, 80, bytes))
                "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
            } finally {
                if (image !== bitmap) image.recycle()
            }
        }

    suspend fun loadPhoto(
        context: Context,
        uri: Uri,
        maxLongSide: Int = 2048,
    ): Bitmap =
        withContext(Dispatchers.IO) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, image, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = image.size
                val scale = maxLongSide.toFloat() / maxOf(size.width, size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (size.width * scale).roundToInt().coerceAtLeast(1),
                        (size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }
}
