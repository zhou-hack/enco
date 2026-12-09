package xyz.her3.enco.ui.relay

import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.Size
import xyz.her3.enco.R

private const val SCAN_FRAME_FRACTION = 0.72f

@Composable
internal fun RelayQrPreview(
    onResult: (String) -> Unit,
    onCameraError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val result = rememberUpdatedState(onResult)
    val cameraError = rememberUpdatedState(onCameraError)
    val label = stringResource(R.string.relay_scan_hint)
    BoxWithConstraints(
        modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black)
            .semantics { contentDescription = label },
    ) {
        val frame = with(LocalDensity.current) { (maxWidth * SCAN_FRAME_FRACTION).roundToPx() }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                BarcodeView(context).apply {
                    framingRectSize = Size(frame, frame)
                    decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                    addStateListener(
                        object : CameraPreview.StateListener {
                            override fun previewSized() = Unit

                            override fun previewStarted() = Unit

                            override fun previewStopped() = Unit

                            override fun cameraClosed() = Unit

                            override fun cameraError(error: Exception) {
                                Log.w("enco.relay", "无法启动扫码相机", error)
                                cameraError.value()
                            }
                        },
                    )
                    decodeSingle { code -> code.text?.let(result.value) }
                    resume()
                }
            },
            onRelease = { preview ->
                preview.stopDecoding()
                preview.pause()
            },
        )
        Canvas(Modifier.fillMaxSize()) {
            val left = (size.width - frame) / 2
            val top = (size.height - frame) / 2
            val right = left + frame
            val bottom = top + frame
            val shade = Color.Black.copy(alpha = 0.40f)
            drawRect(
                shade,
                size =
                    androidx.compose.ui.geometry
                        .Size(size.width, top),
            )
            drawRect(
                shade,
                Offset(0f, bottom),
                androidx.compose.ui.geometry
                    .Size(size.width, top),
            )
            drawRect(
                shade,
                Offset(0f, top),
                androidx.compose.ui.geometry
                    .Size(left, frame.toFloat()),
            )
            drawRect(
                shade,
                Offset(right, top),
                androidx.compose.ui.geometry
                    .Size(left, frame.toFloat()),
            )
            val length = 22.dp.toPx()
            val stroke = 3.dp.toPx()
            for ((x, dx) in listOf(left to length, right to -length)) {
                for ((y, dy) in listOf(top to length, bottom to -length)) {
                    drawLine(Color.White, Offset(x, y), Offset(x + dx, y), stroke, StrokeCap.Round)
                    drawLine(Color.White, Offset(x, y), Offset(x, y + dy), stroke, StrokeCap.Round)
                }
            }
        }
    }
}
