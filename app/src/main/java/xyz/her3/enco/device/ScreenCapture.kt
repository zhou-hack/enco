package xyz.her3.enco.device

import android.app.KeyguardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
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

    suspend fun imageDataUrls(
        bitmap: Bitmap,
        maxSegmentHeight: Int = 2048,
    ): List<String> =
        withContext(Dispatchers.Default) {
            val overlap = 96
            buildList {
                var top = 0
                while (top < bitmap.height) {
                    val bottom = (top + maxSegmentHeight).coerceAtMost(bitmap.height)
                    val segment = Bitmap.createBitmap(bitmap, 0, top, bitmap.width, bottom - top)
                    try {
                        add(imageDataUrl(segment, maxSegmentHeight))
                    } finally {
                        segment.recycle()
                    }
                    if (bottom == bitmap.height) break
                    top = bottom - overlap
                }
            }
        }

    suspend fun stitchVertical(frames: List<Bitmap>): Bitmap =
        withContext(Dispatchers.Default) {
            require(frames.isNotEmpty()) { "长截图没有可拼接的画面" }
            val width = frames.first().width
            require(frames.all { it.width == width }) { "长截图期间屏幕方向发生变化" }
            val overlaps = mutableListOf<Int>()
            var resultHeight = frames.first().height
            for (index in 1 until frames.size) {
                val overlap = findVerticalOverlap(frames[index - 1], frames[index])
                overlaps += overlap
                resultHeight += frames[index].height - overlap
            }
            val stitched = Bitmap.createBitmap(width, resultHeight, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(stitched)
                var top = 0
                frames.forEachIndexed { index, frame ->
                    val overlap = if (index == 0) 0 else overlaps[index - 1]
                    canvas.drawBitmap(
                        frame,
                        Rect(0, overlap, frame.width, frame.height),
                        Rect(0, top, width, top + frame.height - overlap),
                        null,
                    )
                    top += frame.height - overlap
                }
                stitched
            } catch (error: RuntimeException) {
                stitched.recycle()
                throw error
            }
        }

    private fun findVerticalOverlap(
        previous: Bitmap,
        next: Bitmap,
    ): Int {
        val sampleWidth = 96
        val sampleHeight = (previous.height * sampleWidth.toFloat() / previous.width).roundToInt().coerceAtLeast(1)
        val previousSample = Bitmap.createScaledBitmap(previous, sampleWidth, sampleHeight, true)
        val nextSample = Bitmap.createScaledBitmap(next, sampleWidth, sampleHeight, true)
        try {
            val minOverlap = (sampleHeight * 0.10f).roundToInt().coerceAtLeast(1)
            val maxOverlap = (sampleHeight * 0.75f).roundToInt().coerceAtMost(sampleHeight - 1)
            var bestOverlap = 0
            var bestScore = Float.MAX_VALUE
            for (overlap in minOverlap..maxOverlap) {
                var difference = 0L
                var samples = 0
                var row = 0
                while (row < overlap) {
                    for (column in 0 until sampleWidth step 2) {
                        val oldPixel = previousSample.getPixel(column, sampleHeight - overlap + row)
                        val newPixel = nextSample.getPixel(column, row)
                        difference += kotlin.math.abs(Color.red(oldPixel) - Color.red(newPixel))
                        difference += kotlin.math.abs(Color.green(oldPixel) - Color.green(newPixel))
                        difference += kotlin.math.abs(Color.blue(oldPixel) - Color.blue(newPixel))
                        samples += 3
                    }
                    row += 2
                }
                val score = difference.toFloat() / (samples * 255f)
                if (score < bestScore) {
                    bestScore = score
                    bestOverlap = overlap
                }
            }
            if (bestScore > 0.18f || bestOverlap == 0) return 0
            return (bestOverlap * previous.height.toFloat() / sampleHeight).roundToInt().coerceIn(1, previous.height - 1)
        } finally {
            previousSample.recycle()
            nextSample.recycle()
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
