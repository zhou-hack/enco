package xyz.her3.enco.ui.campus

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import xyz.her3.enco.R
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.LocalDate

@Composable
internal fun CampusEditPreview(
    state: CampusEditPreviewState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val ready = state as? CampusEditPreviewState.Ready
    val saving = ready?.saving == true
    val insets = WindowInsets.safeDrawing
    val offset = with(LocalDensity.current) { insets.getTop(this) + 12.dp.roundToPx() }
    val maxHeight = (LocalConfiguration.current.screenHeightDp - 24).coerceIn(40, 420).dp
    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, offset),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = !saving, dismissOnClickOutside = !saving),
    ) {
        CampusCapturePanel(
            if (state.photo) R.string.campus_photo_preview_title else R.string.campus_voice_preview_title,
            if (state.photo) ControlSymbol.CAPTURE else ControlSymbol.MIC,
            Modifier
                .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .padding(4.dp)
                .heightIn(max = maxHeight),
            finished = ready == null,
            saving = saving,
            onDismiss = onDismiss,
            onConfirm = onConfirm.takeIf { ready != null },
            confirmLabel =
                if (ready?.draft?.removed?.isNotEmpty() == true) R.string.campus_confirm_delete else R.string.campus_voice_preview_confirm,
        ) {
            when (state) {
                is CampusEditPreviewState.Ready -> {
                    val today = LocalDate.now()
                    val draft = state.draft
                    if (draft.removed.isNotEmpty()) {
                        EncoText(stringResource(R.string.campus_delete_confirmation), weight = FontWeight.SemiBold)
                        for (card in draft.removed) EncoText(card.title, color = colors.error)
                    }
                    CampusPreviewCards(R.string.campus_board_important_dates, draft.schedules, today)
                    CampusPreviewCards(R.string.campus_board_tasks, draft.tasks, today)
                    CampusPreviewCards(R.string.campus_voice_preview_other, draft.other, today)
                    if (state.failed) EncoText(stringResource(R.string.screenshot_schedule_save_failed), color = colors.error)
                }

                is CampusEditPreviewState.Saved -> {
                    EncoText(
                        if (state.photo) {
                            stringResource(R.string.campus_photo_preview_saved, state.schedules + state.tasks + state.other)
                        } else {
                            stringResource(R.string.campus_voice_preview_saved, state.schedules, state.tasks)
                        },
                        color = colors.positive,
                        weight = FontWeight.SemiBold,
                    )
                    for (warning in state.warnings) CampusScheduleWarnings(warning)
                }

                is CampusEditPreviewState.Changed -> {
                    EncoText(stringResource(R.string.campus_card_changed), color = colors.error)
                }
            }
        }
    }
}
