package xyz.her3.enco.ui.campus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.CoursePeriodSpan
import xyz.her3.enco.core.campus.MAX_COURSE_PERIODS
import xyz.her3.enco.core.campus.defaultCoursePeriods
import xyz.her3.enco.core.campus.validatedCoursePeriods
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun CoursePeriodsDialog(
    periods: List<CoursePeriod>,
    usedSpans: List<CoursePeriodSpan>,
    saving: Boolean,
    error: Boolean,
    onClose: () -> Unit,
    onSave: (List<CoursePeriod>) -> Unit,
) {
    val colors = LocalEncoColors.current
    var draft by remember(periods) { mutableStateOf(periods) }
    val validated = remember(draft) { validatedCoursePeriods(draft) }
    val nextNumber = (1..MAX_COURSE_PERIODS).firstOrNull { number -> draft.none { it.ref == CoursePeriodRef(number) } }

    fun update(
        index: Int,
        value: CoursePeriod,
    ) {
        draft = draft.mapIndexed { position, previous -> if (position == index) value else previous }
    }
    ScheduleDialog({ if (!saving) onClose() }) {
        EncoText(stringResource(R.string.schedule_periods_edit), size = 21.sp, weight = FontWeight.Bold)
        EncoText(stringResource(R.string.schedule_period_hints), size = 12.sp, color = colors.muted)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 328.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(draft.size) { index ->
                val period = draft[index]
                val ref = checkNotNull(period.ref)
                val label = coursePeriodLabel(ref)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    EncoText(coursePeriodLabel(ref, compact = true), size = 13.sp, weight = FontWeight.SemiBold)
                    PeriodField(
                        Modifier.weight(1f),
                        period.start,
                        stringResource(R.string.schedule_period_start, label),
                        !saving,
                    ) { update(index, period.copy(start = it)) }
                    PeriodField(
                        Modifier.weight(1f),
                        period.end,
                        stringResource(R.string.schedule_period_end, label),
                        !saving,
                    ) { update(index, period.copy(end = it)) }
                    ChatIconButton(
                        ControlSymbol.CLOSE,
                        R.string.schedule_period_remove,
                        enabled = !saving && draft.size > 1 && usedSpans.none { ref in it.first..it.last },
                        floating = false,
                    ) {
                        draft = draft.filterIndexed { position, _ -> position != index }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ScheduleAction(
                R.string.schedule_period_add,
                !saving && nextNumber != null,
            ) {
                nextNumber?.let { draft = (draft + CoursePeriod(ref = CoursePeriodRef(it))).sortedBy(CoursePeriod::ref) }
            }
            ScheduleAction(R.string.schedule_period_reset, !saving) {
                val defaults = defaultCoursePeriods.map(CoursePeriod::ref).toSet()
                draft = (defaultCoursePeriods + draft.filter { it.ref !in defaults }).sortedBy(CoursePeriod::ref)
            }
        }
        if (validated == null || error) {
            EncoText(
                stringResource(if (validated == null) R.string.schedule_period_invalid else R.string.schedule_period_save_failed),
                size = 12.sp,
                color = colors.error,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ScheduleAction(R.string.schedule_cancel, !saving, onClose)
            ScheduleAction(R.string.schedule_save, validated != null && !saving) { validated?.let(onSave) }
        }
    }
}

@Composable
private fun PeriodField(
    modifier: Modifier,
    value: String,
    label: String,
    enabled: Boolean,
    onValue: (String) -> Unit,
) {
    val colors = LocalEncoColors.current
    BasicTextField(
        value = value,
        onValueChange = { onValue(it.filter { character -> character in '0'..'9' || character == ':' }.take(5)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
        cursorBrush = SolidColor(colors.accent),
        modifier = modifier.semantics { contentDescription = label },
        decorationBox = { input ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(
                        colors.inset,
                        RoundedCornerShape(10.dp),
                    ).heightIn(min = 44.dp)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (value.isEmpty()) EncoText(stringResource(R.string.schedule_period_placeholder), size = 12.sp, color = colors.muted)
                input()
            }
        },
    )
}

@Composable
internal fun CourseImportDialog(
    preview: CourseImportPreview,
    saving: Boolean,
    error: Boolean,
    onSelect: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val days = stringArrayResource(R.array.campus_days)
    val courses =
        remember(preview.courses) {
            preview.courses
                .mapNotNull { card -> (card.content as? CampusCardContent.Course)?.let { card to it } }
                .sortedWith(compareBy<Pair<CampusCard, CampusCardContent.Course>> { it.second.weekday }.thenBy { it.second.start })
        }
    ScheduleDialog({ if (!saving) onClose() }) {
        EncoText(stringResource(R.string.schedule_import_preview), size = 21.sp, weight = FontWeight.Bold)
        if (preview.periodCount > 0 || preview.noonCount > 0) {
            val summary =
                when {
                    preview.periodCount == 0 -> {
                        stringResource(R.string.schedule_import_detected_noon, preview.noonCount)
                    }

                    preview.noonCount > 0 -> {
                        stringResource(
                            R.string.schedule_import_detected_with_noon,
                            preview.periodCount,
                            preview.noonCount,
                        )
                    }

                    else -> {
                        stringResource(R.string.schedule_import_detected, preview.periodCount)
                    }
                }
            EncoText(summary, color = colors.accent, size = 13.sp)
        }
        if (preview.newPeriods > 0) {
            EncoText(stringResource(R.string.schedule_import_new_periods, preview.newPeriods), size = 12.sp, color = colors.muted)
        }
        EncoText(stringResource(R.string.schedule_import_selected, preview.selected.size, courses.size), color = colors.muted, size = 13.sp)
        if (preview.unreadable > 0) {
            EncoText(stringResource(R.string.schedule_import_unreadable, preview.unreadable), color = colors.warning, size = 12.sp)
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 348.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(courses, key = { it.first.id }) { (card, course) ->
                val selected = card.id in preview.selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.inset)
                        .toggleable(selected, !saving, Role.Checkbox) { onSelect(card.id, it) }
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(21.dp).background(if (selected) colors.accent else colors.panel, RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) ControlIcon(ControlSymbol.CHECK, Modifier.size(14.dp), colors.onAccent)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        EncoText(card.title, size = 14.sp, weight = FontWeight.SemiBold)
                        EncoText(
                            courseScheduleLabel(course, days[course.weekday - 1]),
                            size = 12.sp,
                            color = colors.accent,
                        )
                        if (course.room.isNotBlank()) EncoText(course.room, size = 12.sp, color = colors.muted)
                        if (card.detail.isNotBlank()) EncoText(card.detail, size = 12.sp, color = colors.muted)
                    }
                }
            }
        }
        if (error) EncoText(stringResource(R.string.schedule_import_save_failed), color = colors.error, size = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ScheduleAction(R.string.schedule_cancel, !saving, onClose)
            val label = if (preview.selected.isEmpty()) R.string.schedule_import_confirm_periods else R.string.schedule_import_confirm
            ScheduleAction(label, preview.canConfirm && !saving, onConfirm)
        }
    }
}

@Composable
private fun ScheduleDialog(
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LocalEncoColors.current
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(23.dp)).padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}
