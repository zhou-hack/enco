package xyz.her3.enco.ui.relay

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import xyz.her3.enco.R
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal class RelayPreview(
    val name: String,
    val bytes: ByteArray,
    val bitmap: Bitmap,
)

private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "avif")

internal fun isRelayImage(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in imageExtensions

internal fun previewSize(
    width: Int,
    height: Int,
): Pair<Int, Int> {
    val scale = minOf(1.0, 4096.0 / maxOf(width, height), kotlin.math.sqrt(8388608.0 / width / height))
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

internal fun decodeRelayImage(bytes: ByteArray): Bitmap? =
    try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val (width, height) = previewSize(info.size.width, info.size.height)
            decoder.setTargetSize(width, height)
        }
    } catch (_: IOException) {
        // 当前系统不支持的编码仍可交给其他应用。
        null
    }

@Composable
internal fun RelayImagePreview(
    preview: RelayPreview,
    dismiss: () -> Unit,
    external: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val image = remember(preview) { preview.bitmap.asImageBitmap() }
    var scale by remember(preview) { mutableFloatStateOf(1f) }
    var offset by remember(preview) { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background)) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RelayAction(R.string.relay_back, onClick = dismiss)
                EncoText(preview.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
                    .pointerInput(preview) {
                        detectTapGestures(onDoubleTap = { tap ->
                            scale = if (scale > 1f) 1f else 2f
                            offset = if (scale == 1f) Offset.Zero else Offset(size.width / 2f, size.height / 2f) - tap
                        })
                    }.pointerInput(preview) {
                        detectTransformGestures { center, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, 6f)
                            val focus = center - Offset(size.width / 2f, size.height / 2f)
                            val moved = focus + (offset - focus) * (next / scale) + pan
                            val x = size.width * (next - 1) / 2
                            val y = size.height * (next - 1) / 2
                            offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
                            scale = next
                        }
                    },
            ) {
                Image(
                    image,
                    preview.name,
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                )
            }
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                RelayAction(R.string.relay_external_viewer, onClick = external)
            }
        }
    }
}
