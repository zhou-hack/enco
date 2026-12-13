package xyz.her3.enco.ui.campus

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.currentOrNextCourse
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
internal fun CampusCourseBanner(
    cards: List<CampusCard>,
    onOpenSchedule: () -> Unit,
) {
    val owner = LocalLifecycleOwner.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val time = LocalDateTime.now()
                now = time
                delay(60_000L - time.second * 1_000L - time.nano / 1_000_000)
            }
        }
    }
    val occurrence = remember(cards, now) { currentOrNextCourse(cards, now) } ?: return
    val today = now.toLocalDate()
    val day =
        when (occurrence.date) {
            today -> {
                stringResource(R.string.campus_today)
            }

            today.plusDays(1) -> {
                stringResource(R.string.campus_tomorrow)
            }

            else -> {
                val weekday = stringArrayResource(R.array.campus_days)[occurrence.date.dayOfWeek.value - 1]
                val date = occurrence.date.format(DateTimeFormatter.ofPattern(stringResource(R.string.campus_card_date_format)))
                stringResource(R.string.campus_course_banner_day, weekday, date)
            }
        }
    val course = occurrence.course
    val time =
        if (course.end.isBlank()) {
            stringResource(R.string.campus_course_banner_starts, course.start)
        } else {
            stringResource(R.string.schedule_clock_range, course.start, course.end)
        }
    val information = listOf(day, time, course.room).filter(String::isNotBlank).joinToString(" · ")
    CourseBanner(
        title = occurrence.title,
        information = information,
        heading = stringResource(if (occurrence.inProgress) R.string.campus_course_banner_current else R.string.campus_course_banner_next),
        openLabel = stringResource(R.string.campus_course_banner_open),
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        onClick = onOpenSchedule,
    )
}

@Composable
internal fun CourseBanner(
    title: String,
    information: String,
    openLabel: String,
    modifier: Modifier = Modifier,
    heading: String? = null,
    onClick: () -> Unit,
) {
    val compact = heading == null
    val colors = LocalEncoColors.current
    val palette = CampusCardTone.COURSE.palette()
    val shape = RoundedCornerShape(if (compact) 16.dp else 20.dp)
    Row(
        modifier
            .clip(shape)
            .background(palette.surface)
            .border(1.dp, palette.outline, shape)
            .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 7.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(if (compact) 32.dp else 38.dp).background(palette.tint, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ControlIcon(ControlSymbol.CALENDAR, Modifier.size(if (compact) 18.dp else 20.dp), palette.ink)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (heading != null) EncoText(heading, size = 12.sp, color = palette.ink, weight = FontWeight.SemiBold)
            EncoText(
                title,
                size = if (compact) 15.sp else 17.sp,
                weight = FontWeight.SemiBold,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            EncoText(
                information,
                size = if (compact) 12.sp else 13.sp,
                color = colors.muted,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ControlIcon(ControlSymbol.NEXT, Modifier.size(16.dp), colors.muted)
    }
}
