package xyz.her3.enco.ui.campus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun CourseScheduleScreen(
    state: CampusBoardState,
    editing: Boolean,
    onOpenInput: () -> Unit,
    onCloseInput: () -> Unit,
    onText: (String) -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
    onOpenCard: (CampusCard) -> Unit,
) {
    val colors = LocalEncoColors.current
    val today = rememberCampusDate()
    val days = stringArrayResource(R.array.campus_days)
    var selectedDay by rememberSaveable { mutableIntStateOf(today.dayOfWeek.value) }
    val lessons =
        remember(state.cards, selectedDay) {
            state.cards
                .mapNotNull { card -> (card.content as? CampusCardContent.Course)?.let { card to it } }
                .filter { (_, course) -> course.weekday == selectedDay }
                .sortedBy { (_, course) -> course.start }
                .map { (card) -> card }
        }
    EncoContentPage {
        EncoText(stringResource(R.string.enco_tab_course), size = 32.sp, weight = FontWeight.Bold)
        LazyRow(
            Modifier.fillMaxWidth().selectableGroup().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(days.size) { index ->
                val active = selectedDay == index + 1
                Box(
                    Modifier
                        .width(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) colors.accentTint else colors.panel.copy(alpha = .64f))
                        .selectable(active, role = Role.Tab, onClick = { selectedDay = index + 1 })
                        .heightIn(min = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    EncoText(days[index], color = if (active) colors.accent else colors.muted, size = 12.sp)
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            when {
                state.loading -> {
                    item { EncoText(stringResource(R.string.campus_loading), color = colors.muted) }
                }

                state.loadFailed -> {
                    item {
                        EncoText(stringResource(R.string.campus_load_failed), color = colors.error)
                        CourseAction(R.string.campus_retry, onRetry)
                    }
                }

                lessons.isEmpty() -> {
                    item {
                        Column(
                            Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(18.dp)).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            EncoText(stringResource(R.string.campus_course_empty), weight = FontWeight.SemiBold, size = 16.sp)
                            EncoText(stringResource(R.string.campus_course_example), color = colors.muted, size = 13.sp)
                            CourseAction(R.string.campus_course_add, onOpenInput)
                        }
                    }
                }

                else -> {
                    items(lessons, key = CampusCard::id) { card -> CampusCardView(card, today, onOpen = { onOpenCard(card) }) }
                }
            }
        }
        CampusComposer(state, editing, onCloseInput, onText, onUndo, course = true)
    }
}

@Composable
private fun CourseAction(
    title: Int,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        EncoText(stringResource(title), color = colors.accent, weight = FontWeight.SemiBold)
    }
}
