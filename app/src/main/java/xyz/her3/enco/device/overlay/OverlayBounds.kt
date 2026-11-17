package xyz.her3.enco.device.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Point
import android.graphics.RectF
import android.view.View
import xyz.her3.enco.core.api.IntRect
import kotlin.math.ceil
import kotlin.math.floor

@Suppress("DEPRECATION")
internal fun View.overlayBounds(): IntRect? {
    if (!isAttachedToWindow || visibility != View.VISIBLE || width <= 0 || height <= 0) return null
    val size = Point()
    (display ?: return null).getRealSize(size)
    if (size.x <= 0 || size.y <= 0) return null
    val location = IntArray(2)
    getLocationOnScreen(location)
    val padding = ceil(4 * resources.displayMetrics.density).toInt()
    return IntRect(
        floor((location[0] - padding) * 1000.0 / size.x).toInt().coerceIn(0, 1000),
        floor((location[1] - padding) * 1000.0 / size.y).toInt().coerceIn(0, 1000),
        ceil((location[0] + width + padding) * 1000.0 / size.x).toInt().coerceIn(0, 1000),
        ceil((location[1] + height + padding) * 1000.0 / size.y).toInt().coerceIn(0, 1000),
    )
}

internal fun Bitmap.maskOverlays(regions: List<IntRect>): Bitmap {
    if (regions.isEmpty()) return this
    val output = if (isMutable && config == Bitmap.Config.ARGB_8888) this else checkNotNull(copy(Bitmap.Config.ARGB_8888, true))
    val canvas = Canvas(output)
    for (region in regions) {
        val area =
            RectF(
                floor(region.left * width / 1000f),
                floor(region.top * height / 1000f),
                ceil(region.right * width / 1000f),
                ceil(region.bottom * height / 1000f),
            )
        val saveCount = canvas.save()
        canvas.clipRect(area)
        canvas.drawColor(Color.BLACK)
        canvas.restoreToCount(saveCount)
    }
    return output
}
