package xyz.her3.enco.ui.campus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.StepState
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.text.NumberFormat
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

@Composable
internal fun rememberCampusDate(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now()
            today = now.toLocalDate()
            val midnight = today.plusDays(1).atStartOfDay(now.zone)
            delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1L))
        }
    }
    return today
}

@Composable
internal fun CampusCardView(
    card: CampusCard,
    today: LocalDate,
    onToggleItem: ((Int) -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
    compact: Boolean = false,
    onToggleTask: (() -> Unit)? = null,
    showDateYear: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
) {
    val colors = LocalEncoColors.current
    val palette = card.tone.palette()
    val datePattern = stringResource(if (showDateYear) R.string.campus_card_full_date_format else R.string.campus_card_date_format)
    val date = remember(card.date) { card.date?.let(LocalDate::parse) }
    val event = card.content as? CampusCardContent.CalendarEvent
    val clock = campusEventTime(card.time, event?.endTime)
    val dateLabel =
        remember(date, clock, datePattern) {
            date?.let { listOfNotNull(it.format(DateTimeFormatter.ofPattern(datePattern)), clock).joinToString(" ") }
        }
    val symbol =
        when (card.content) {
            is CampusCardContent.Checklist, is CampusCardContent.Goal -> ControlSymbol.CHECK
            is CampusCardContent.Comparison, is CampusCardContent.BarChart, is CampusCardContent.Parcel -> ControlSymbol.LAYERS
            is CampusCardContent.Course, is CampusCardContent.CalendarEvent, CampusCardContent.Countdown -> ControlSymbol.CALENDAR
            else -> ControlSymbol.PLAN
        }
    val shape = RoundedCornerShape(if (compact) 15.dp else 20.dp)
    val openLabel = stringResource(R.string.campus_card_open)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surface)
            .border(1.dp, palette.outline, shape)
            .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen))
            .padding(if (compact) 10.dp else 15.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 9.dp),
    ) {
        if (compact) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ControlIcon(symbol, Modifier.size(16.dp), palette.ink)
                if (dateLabel != null) EncoText(dateLabel, size = 11.sp, color = palette.ink, weight = FontWeight.Medium)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onToggleTask != null) {
                val label = stringResource(R.string.campus_task_toggle, card.title)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .toggleable(card.completed, role = Role.Checkbox) { onToggleTask() }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .background(if (card.completed) palette.ink else palette.tint, RoundedCornerShape(5.dp))
                            .border(1.dp, palette.ink, RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (card.completed) ControlIcon(ControlSymbol.CHECK, Modifier.size(14.dp), palette.surface)
                    }
                }
            } else if (!compact) {
                Box(
                    Modifier.size(36.dp).background(palette.tint, RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    ControlIcon(symbol, Modifier.size(18.dp), palette.ink)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                EncoText(
                    card.title,
                    size = if (compact) 14.sp else 17.sp,
                    color = if (card.completed) colors.muted else colors.text,
                    weight = FontWeight.SemiBold,
                    maxLines = if (compact) 2 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dateLabel != null && !compact) {
                    val label = if (event != null) dateLabel else stringResource(R.string.campus_card_due, dateLabel)
                    EncoText(label, size = 12.sp, color = palette.ink, weight = FontWeight.Medium)
                }
            }
            if (onOpen != null && !compact) ControlIcon(ControlSymbol.NEXT, Modifier.size(16.dp), colors.muted)
        }
        if (card.detail.isNotBlank()) {
            EncoText(
                card.detail,
                size = if (compact) 12.sp else 14.sp,
                color = colors.muted,
                maxLines = if (compact) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (val content = card.content) {
            is CampusCardContent.Course -> {
                CourseSummary(content, palette)
            }

            is CampusCardContent.Checklist -> {
                Checklist(content, onToggleItem, compact, palette)
            }

            CampusCardContent.Countdown -> {
                if (date != null) Countdown(ChronoUnit.DAYS.between(today, date), compact, palette)
            }

            is CampusCardContent.CalendarEvent -> {
                if (content.location.isNotBlank()) {
                    EncoText(
                        content.location,
                        size = if (compact) 12.sp else 14.sp,
                        color = colors.muted,
                        maxLines = if (compact) 2 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is CampusCardContent.Parcel -> {
                val description =
                    listOf(content.carrier.takeUnless { card.title.contains(it) }.orEmpty(), content.pickupPoint)
                        .filter(String::isNotBlank)
                        .joinToString(" · ")
                if (description.isNotBlank()) EncoText(description, size = 13.sp, color = colors.muted)
                if (content.pickupCode.isNotBlank()) {
                    EncoText(
                        stringResource(R.string.campus_parcel_pickup_code, content.pickupCode),
                        size = 13.sp,
                        color = palette.ink,
                        weight = FontWeight.SemiBold,
                    )
                }
            }

            is CampusCardContent.Comparison -> {
                if (!compact) Comparison(content, palette)
            }

            is CampusCardContent.BarChart -> {
                if (!compact) BarChart(content, palette)
            }

            is CampusCardContent.Goal -> {
                if (!compact) Goal(content, palette)
            }

            is CampusCardContent.Timeline -> {
                if (!compact) Timeline(content, palette)
            }

            null -> {}
        }
        footer?.invoke()
    }
}

@Composable
internal fun campusEventTime(
    start: String?,
    end: String?,
): String? = if (start != null && end != null) stringResource(R.string.schedule_clock_range, start, end) else start

@Composable
private fun CourseSummary(
    course: CampusCardContent.Course,
    palette: CampusCardPalette,
) {
    val colors = LocalEncoColors.current
    val day =
        if (course.date == null) {
            stringArrayResource(R.array.campus_days)[course.weekday - 1]
        } else {
            val format = stringResource(R.string.campus_card_full_date_format)
            LocalDate.parse(course.date).format(DateTimeFormatter.ofPattern(format))
        }
    EncoText(courseScheduleLabel(course, day), size = 13.sp, color = palette.ink)
    if (course.room.isNotBlank()) EncoText(course.room, size = 13.sp, color = colors.muted)
}

@Composable
internal fun coursePeriodLabel(
    ref: CoursePeriodRef,
    compact: Boolean = false,
): String =
    if (ref.noon) {
        stringResource(if (compact) R.string.schedule_noon_short else R.string.schedule_noon_number, ref.number)
    } else if (compact) {
        ref.number.toString()
    } else {
        stringResource(R.string.schedule_period_number, ref.number)
    }

@Composable
internal fun courseScheduleLabel(
    course: CampusCardContent.Course,
    weekday: String,
): String {
    val span = course.periodSpan
    if (span == null) return stringResource(R.string.campus_course_slot, weekday, course.start, course.end)
    val unscheduled = stringResource(R.string.schedule_period_unset)
    val clock =
        if (course.start.isEmpty() && course.end.isEmpty()) {
            unscheduled
        } else {
            stringResource(R.string.schedule_clock_range, course.start.ifEmpty { unscheduled }, course.end.ifEmpty { unscheduled })
        }
    val first = coursePeriodLabel(span.first)
    val periods =
        if (span.first == span.last) {
            first
        } else {
            stringResource(R.string.schedule_period_span, first, coursePeriodLabel(span.last))
        }
    return stringResource(R.string.schedule_course_period_slot, weekday, periods, clock)
}

@Composable
private fun Checklist(
    content: CampusCardContent.Checklist,
    onToggle: ((Int) -> Unit)?,
    compact: Boolean,
    palette: CampusCardPalette,
) {
    val colors = LocalEncoColors.current
    val done = content.items.count { it.done }
    EncoText(stringResource(R.string.campus_checklist_progress, done, content.items.size), size = 12.sp, color = colors.muted)
    ProgressLine(done.toFloat() / content.items.size, palette)
    Column {
        content.items.forEachIndexed { index, item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .toggleable(item.done, onToggle != null, Role.Checkbox) { onToggle?.invoke(index) }
                    .heightIn(min = 44.dp)
                    .padding(horizontal = if (compact) 2.dp else 5.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(22.dp)
                        .background(if (item.done) palette.ink else palette.tint, RoundedCornerShape(6.dp))
                        .border(1.dp, palette.ink, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (item.done) ControlIcon(ControlSymbol.CHECK, Modifier.size(15.dp), palette.surface)
                }
                EncoText(
                    item.label,
                    Modifier.weight(1f),
                    size = if (compact) 12.sp else 14.sp,
                    color = if (item.done) colors.muted else colors.text,
                )
            }
        }
    }
}

@Composable
private fun Countdown(
    days: Long,
    compact: Boolean,
    palette: CampusCardPalette,
) {
    val label =
        when {
            days < 0 -> stringResource(R.string.campus_countdown_passed, -days)
            days == 0L -> stringResource(R.string.campus_countdown_today)
            else -> stringResource(R.string.campus_countdown_remaining, days)
        }
    EncoText(label, color = palette.ink, size = if (compact) 20.sp else 30.sp, weight = FontWeight.Bold)
}

@Composable
private fun Comparison(
    content: CampusCardContent.Comparison,
    palette: CampusCardPalette,
) {
    val colors = LocalEncoColors.current
    Column(Modifier.fillMaxWidth().background(palette.tint, RoundedCornerShape(12.dp)).padding(horizontal = 9.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1.12f))
            content.columns.forEach {
                EncoText(it, Modifier.weight(1f), size = 12.sp, weight = FontWeight.Bold)
            }
        }
        content.rows.forEach { row ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(palette.tint))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EncoText(row.label, Modifier.weight(1.12f), size = 12.sp, color = colors.muted, weight = FontWeight.Medium)
                row.values.forEach { EncoText(it, Modifier.weight(1f), size = 12.sp) }
            }
        }
    }
}

@Composable
private fun BarChart(
    content: CampusCardContent.BarChart,
    palette: CampusCardPalette,
) {
    val colors = LocalEncoColors.current
    val min = minOf(0.0, content.points.minOf { it.value })
    val max = maxOf(0.0, content.points.maxOf { it.value })
    val span = (max - min).takeIf { it > 0.0 } ?: 1.0
    val origin = (-min / span).toFloat()
    val number = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 6 } }
    if (content.unit.isNotBlank()) EncoText(content.unit, size = 12.sp, color = colors.muted)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content.points.forEach { point ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EncoText(point.label, Modifier.weight(1f), size = 12.sp)
                val end = ((point.value - min) / span).toFloat()
                Canvas(
                    Modifier
                        .weight(1.65f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.tint),
                ) {
                    val start = minOf(origin, end) * size.width
                    val width = maxOf(origin, end) * size.width - start
                    drawRect(if (point.value < 0) colors.warning else palette.ink, Offset(start, 0f), Size(width, size.height))
                    if (origin > 0f && origin < 1f) {
                        drawLine(colors.muted, Offset(origin * size.width, 0f), Offset(origin * size.width, size.height), 1.dp.toPx())
                    }
                }
                EncoText(number.format(point.value), Modifier.width(58.dp), size = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Goal(
    content: CampusCardContent.Goal,
    palette: CampusCardPalette,
) {
    val colors = LocalEncoColors.current
    val number = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 6 } }
    val fraction = (content.current / content.target).coerceIn(0.0, 1.0).toFloat()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EncoText(
            stringResource(R.string.campus_goal_percent, (fraction * 100).roundToInt()),
            size = 29.sp,
            weight = FontWeight.Bold,
            color = palette.ink,
        )
        EncoText(
            stringResource(R.string.campus_goal_amount, number.format(content.current), number.format(content.target), content.unit).trim(),
            Modifier.weight(1f),
            size = 13.sp,
            color = colors.muted,
        )
    }
    ProgressLine(fraction, palette)
}

@Composable
private fun ProgressLine(
    fraction: Float,
    palette: CampusCardPalette,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }
            .clip(CircleShape)
            .background(palette.tint),
    ) {
        Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(palette.ink, CircleShape))
    }
}

@Composable
private fun Timeline(
    content: CampusCardContent.Timeline,
    palette: CampusCardPalette,
) {
    val colors = LocalEncoColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        content.steps.forEach { step ->
            val (color, label) =
                when (step.state) {
                    StepState.DONE -> colors.positive to R.string.campus_step_done
                    StepState.ACTIVE -> palette.ink to R.string.campus_step_active
                    StepState.PLANNED -> colors.muted to R.string.campus_step_planned
                }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(8.dp).background(color, CircleShape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    EncoText(step.label, size = 13.sp, weight = FontWeight.SemiBold)
                    if (step.detail.isNotBlank()) EncoText(step.detail, size = 12.sp, color = colors.muted)
                }
                EncoText(stringResource(label), size = 11.sp, color = color)
            }
        }
    }
}
