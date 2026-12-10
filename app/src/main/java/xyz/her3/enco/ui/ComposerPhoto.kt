package xyz.her3.enco.ui

import android.graphics.Bitmap
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import xyz.her3.enco.R
import xyz.her3.enco.device.ScreenCapture
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun rememberComposerPhotoPicker(
    target: Long,
    onPhoto: (Bitmap) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentTarget by rememberUpdatedState(target)
    val attach by rememberUpdatedState(onPhoto)
    var launchedFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val receiver = launchedFor
            launchedFor = null
            if (uri != null && receiver != null && receiver == currentTarget) {
                scope.launch {
                    try {
                        val photo = ScreenCapture.loadPhoto(context, uri)
                        if (receiver == currentTarget) attach(photo) else photo.recycle()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("enco.ui", "读取所选图片失败：${error.javaClass.simpleName}")
                        Toast.makeText(context, R.string.composer_photo_open_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    return {
        launchedFor = target
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

@Composable
internal fun ComposerPhoto(
    photo: Bitmap,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(
            bitmap = photo.asImageBitmap(),
            contentDescription = stringResource(R.string.composer_photo_attachment),
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(colors.panel),
        )
        EncoText(
            stringResource(R.string.composer_photo_send_notice) + "\n" + stringResource(R.string.privacy_photo_unredacted),
            Modifier.weight(1f),
            size = 13.sp,
            color = colors.muted,
        )
        ChatIconButton(ControlSymbol.CLOSE, R.string.composer_photo_remove, enabled = enabled, onClick = onRemove)
    }
}
