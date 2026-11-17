package xyz.her3.enco.ui.confirm

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.PhoneTaskPermission
import xyz.her3.enco.core.agent.VisionAction
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun PhoneTaskPermissionDialog(
    body: String,
    onEnableOverlay: (() -> Unit)?,
    onCancel: () -> Unit,
    onAllow: (PhoneTaskPermission) -> Unit,
) {
    PhoneDialogFrame(stringResource(R.string.phone_task_allow_title), body, onCancel) {
        PermissionOption(R.string.phone_task_allow_full, R.string.phone_task_allow_full_detail, primary = false) {
            onAllow(PhoneTaskPermission.FULL)
        }
        PermissionOption(R.string.phone_task_allow_important, R.string.phone_task_allow_important_detail, primary = true) {
            onAllow(PhoneTaskPermission.IMPORTANT_ONLY)
        }
        DialogAction(R.string.phone_task_deny, false, onCancel)
        if (onEnableOverlay != null) DialogAction(R.string.phone_task_overlay_enable, false, onEnableOverlay)
    }
}

@Composable
private fun PermissionOption(
    label: Int,
    detail: Int,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (primary) colors.accentTint else colors.inset)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        EncoText(stringResource(label), weight = FontWeight.SemiBold)
        EncoText(stringResource(detail), size = 12.sp, color = colors.muted)
    }
}

@Composable
internal fun PhoneTaskDialog(
    title: String,
    body: String,
    confirmLabel: Int,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    preview: Bitmap? = null,
    tap: VisionAction.Tap? = null,
) {
    val colors = LocalEncoColors.current
    PhoneDialogFrame(title, body, onCancel) {
        if (preview != null && tap != null) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 145.dp)
                    .fillMaxWidth()
                    .aspectRatio(preview.width.toFloat() / preview.height),
            ) {
                Image(preview.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
                Canvas(Modifier.matchParentSize()) {
                    val point = Offset(size.width * tap.x / 1000, size.height * tap.y / 1000)
                    drawCircle(colors.error, radius = 9.dp.toPx(), center = point, style = Stroke(3.dp.toPx()))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DialogAction(R.string.phone_task_deny, false, onCancel)
            DialogAction(confirmLabel, true, onConfirm)
        }
    }
}

@Composable
private fun PhoneDialogFrame(
    title: String,
    body: String,
    onCancel: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalEncoColors.current
    Dialog(
        onDismissRequest = onCancel,
        properties =
            DialogProperties(
                securePolicy = SecureFlagPolicy.SecureOn,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null, onClick = onCancel))
            Column(
                modifier =
                    Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 27.dp, topEnd = 27.dp))
                        .background(colors.panel)
                        .safeDrawingPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 17.dp, end = 17.dp, top = 9.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(32.dp, 4.dp).background(colors.line, RoundedCornerShape(2.dp)))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    EncoText(title, Modifier.weight(1f), size = 19.sp, weight = FontWeight.Bold)
                    ChatIconButton(ControlSymbol.CLOSE, R.string.screen_control_close, floating = false, onClick = onCancel)
                }
                EncoText(body, color = colors.muted)
                content()
            }
        }
    }
}

@Composable
private fun DialogAction(
    label: Int,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (primary) colors.accent else colors.inset)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(stringResource(label), color = if (primary) colors.onAccent else colors.text, weight = FontWeight.SemiBold)
    }
}
