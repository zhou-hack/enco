package xyz.her3.enco.ui.confirm

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import xyz.her3.enco.R
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun PhoneTaskPermissionDialog(
    body: String,
    canSelectVirtual: Boolean,
    autoStart: Boolean,
    onCancel: () -> Unit,
    onAllow: (StageKind) -> Unit,
    onAutoStart: () -> Unit,
) {
    var stage by rememberSaveable(body) { mutableStateOf(StageKind.MAIN) }
    var stageSelected by rememberSaveable(body) { mutableStateOf(false) }
    val countingDown = autoStart && !stageSelected
    var seconds by remember(body, countingDown) { mutableIntStateOf(AUTO_START_SECONDS) }
    val startAutomatically by rememberUpdatedState(onAutoStart)
    LaunchedEffect(body, countingDown) {
        if (!countingDown) return@LaunchedEffect
        repeat(AUTO_START_SECONDS) {
            delay(1_000)
            seconds--
        }
        if (!stageSelected) startAutomatically()
    }
    PhoneDialogFrame(
        stringResource(if (countingDown) R.string.phone_task_auto_start_title else R.string.phone_task_allow_title),
        body,
        onCancel,
    ) {
        if (canSelectVirtual) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogAction(R.string.phone_task_stage_main, stage == StageKind.MAIN) {
                    stageSelected = true
                    stage = StageKind.MAIN
                }
                DialogAction(R.string.phone_task_stage_virtual, stage == StageKind.VIRTUAL_DISPLAY) {
                    stageSelected = true
                    stage = StageKind.VIRTUAL_DISPLAY
                }
            }
        }
        if (countingDown && seconds > 0) {
            EncoText(stringResource(R.string.phone_task_auto_start_seconds, seconds))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogAction(R.string.phone_task_undo_start, primary = false, modifier = Modifier.weight(1f), onClick = onCancel)
                DialogAction(R.string.phone_task_start_now, primary = true, modifier = Modifier.weight(1f)) { onAllow(stage) }
            }
        } else {
            DialogAction(R.string.phone_task_allow_full, primary = true, modifier = Modifier.fillMaxWidth()) { onAllow(stage) }
        }
    }
}

private const val AUTO_START_SECONDS = 5

@Composable
internal fun PhoneTaskLaunchHelpDialog(onDismiss: () -> Unit) {
    PhoneDialogFrame(
        stringResource(R.string.phone_task_app_launch_title),
        stringResource(R.string.phone_task_app_launch_failed),
        onDismiss,
    ) {
        DialogAction(R.string.screen_control_close, primary = true, modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

@Composable
internal fun PhoneTaskPreview(
    preview: Bitmap,
    modifier: Modifier = Modifier,
) {
    Box(modifier.widthIn(max = 145.dp).fillMaxWidth().aspectRatio(preview.width.toFloat() / preview.height)) {
        Image(
            preview.asImageBitmap(),
            stringResource(R.string.phone_task_virtual_preview),
            Modifier.matchParentSize(),
            contentScale = ContentScale.FillBounds,
        )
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (primary) colors.accent else colors.inset)
                .pressScale(interaction = interaction)
                .clickable(
                    interactionSource = interaction,
                    role = Role.Button,
                    onClick = onClick,
                ).heightIn(min = 48.dp)
                .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(stringResource(label), color = if (primary) colors.onAccent else colors.text, weight = FontWeight.SemiBold)
    }
}
