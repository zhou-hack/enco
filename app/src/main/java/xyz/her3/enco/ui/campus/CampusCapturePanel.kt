package xyz.her3.enco.ui.campus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusEventWarning
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.PreviewAction
import xyz.her3.enco.ui.PreviewPanel
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.LocalDate

@Composable
internal fun CampusCapturePanel(
    title: Int,
    icon: ControlSymbol,
    modifier: Modifier,
    finished: Boolean,
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (() -> Unit)? = null,
    confirmLabel: Int = R.string.screenshot_schedule_confirm,
    onUndo: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    PreviewPanel(
        title,
        icon,
        modifier,
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PreviewAction(
                    if (finished) R.string.screenshot_schedule_close else R.string.schedule_cancel,
                    enabled = !saving,
                    onClick = onDismiss,
                )
                if (onConfirm != null) {
                    PreviewAction(
                        if (saving) R.string.screenshot_schedule_saving else confirmLabel,
                        primary = true,
                        enabled = !saving,
                        onClick = onConfirm,
                    )
                }
                if (onUndo != null) PreviewAction(R.string.campus_undo, enabled = !saving, onClick = onUndo)
            }
        },
        content = content,
    )
}

@Composable
internal fun CampusPreviewCards(
    heading: Int,
    cards: List<CampusCard>,
    today: LocalDate,
) {
    if (cards.isEmpty()) return
    EncoText(stringResource(heading), weight = FontWeight.SemiBold)
    for (card in cards) key(card.id) { CampusCardView(card, today, compact = true, showDateYear = true) }
}

@Composable
internal fun CampusScheduleWarnings(warning: CampusEventWarning) {
    val colors = LocalEncoColors.current
    val event = warning.card.content as CampusCardContent.CalendarEvent
    EncoText(warning.card.title, weight = FontWeight.SemiBold)
    if (warning.conflicts.isNotEmpty()) {
        EncoText(stringResource(R.string.screenshot_schedule_conflicts, warning.conflicts.size), color = colors.warning)
        for (conflict in warning.conflicts) {
            val kind = if (conflict.isCourse) R.string.enco_tab_course else R.string.screenshot_schedule_conflict_event
            EncoText(
                stringResource(
                    R.string.screenshot_schedule_conflict_entry,
                    stringResource(kind),
                    conflict.title,
                    campusEventTime(conflict.start, conflict.end).orEmpty(),
                ),
                color = colors.muted,
                size = 13.sp,
            )
        }
    }
    val missingTime =
        when {
            warning.card.time == null -> R.string.screenshot_schedule_missing_start
            event.endTime == null -> R.string.screenshot_schedule_missing_end
            else -> null
        }
    if (missingTime != null) EncoText(stringResource(missingTime), color = colors.warning, size = 13.sp)
}
