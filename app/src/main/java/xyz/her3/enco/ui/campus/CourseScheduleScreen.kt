package xyz.her3.enco.ui.campus

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CourseGridBlock
import xyz.her3.enco.core.campus.WeeklyCourseGrid
import xyz.her3.enco.core.campus.weeklyCourseGrid
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun CourseScheduleScreen(
    state: CampusBoardState,
    schedule: CourseScheduleState,
    editor: CourseScheduleViewModel,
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
    var editingPeriods by rememberSaveable { mutableStateOf(false) }
    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) editor.analyze(uri)
        }
    val grid = remember(schedule.periods, state.cards) { weeklyCourseGrid(schedule.periods, state.cards) }
    val notice = schedule.notice
    EncoContentPage(horizontalPadding = 12.dp) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            EncoText(stringResource(R.string.enco_tab_course), Modifier.weight(1f), size = 30.sp, weight = FontWeight.Bold)
            ChatIconButton(ControlSymbol.EDIT, R.string.schedule_periods_edit, enabled = schedule.periodsReady && !schedule.analyzing) {
                editingPeriods = true
            }
            ChatIconButton(ControlSymbol.PLUS, R.string.campus_course_add, enabled = state.canWrite, onClick = onOpenInput)
            ChatIconButton(ControlSymbol.CAPTURE, R.string.schedule_import_image, enabled = schedule.canImport) {
                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
        if (schedule.analyzing) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EncoText(stringResource(R.string.schedule_import_working), Modifier.weight(1f), size = 13.sp, color = colors.muted)
                ScheduleAction(R.string.schedule_cancel, onClick = editor::cancelImport)
            }
        } else if (schedule.added != null) {
            val label =
                if (schedule.addedPeriods > 0) {
                    stringResource(R.string.schedule_import_added_with_periods, schedule.added, schedule.addedPeriods)
                } else {
                    stringResource(R.string.schedule_import_added, schedule.added)
                }
            EncoText(
                label,
                Modifier.padding(bottom = 8.dp),
                color = colors.positive,
            )
        } else if (notice != null) {
            EncoText(
                stringResource(notice),
                Modifier.padding(bottom = 8.dp),
                color = if (notice == R.string.schedule_period_saved) colors.positive else colors.muted,
            )
        }
        if (state.loadFailed || schedule.periodsFailed) {
            EncoText(stringResource(R.string.campus_load_failed), color = colors.error)
            ScheduleAction(R.string.campus_retry) {
                onRetry()
                editor.retryPeriods()
            }
        }
        if (!state.loading && grid.blocks.isEmpty()) {
            EncoText(stringResource(R.string.schedule_empty_hint), Modifier.padding(bottom = 8.dp), size = 12.sp, color = colors.muted)
        }
        WeekGrid(Modifier.weight(1f), grid, today, onOpenCard)
        CampusComposer(state, editing, onCloseInput, onText, onUndo, course = true)
    }
    if (editingPeriods) {
        CoursePeriodsDialog(
            periods = schedule.periods,
            usedSpans = state.cards.mapNotNull { (it.content as? CampusCardContent.Course)?.periodSpan },
            saving = schedule.savingPeriods,
            error = notice == R.string.schedule_period_save_failed,
            onClose = { editingPeriods = false },
            onSave = { editor.savePeriods(it) { editingPeriods = false } },
        )
    }
    schedule.preview?.let {
        CourseImportDialog(
            preview = it,
            saving = schedule.savingCourses,
            error = notice == R.string.schedule_import_save_failed,
            onSelect = editor::selectCourse,
            onClose = editor::cancelImport,
            onConfirm = editor::confirmImport,
        )
    }
}

@Composable
private fun WeekGrid(
    modifier: Modifier,
    grid: WeeklyCourseGrid,
    today: LocalDate,
    onOpenCard: (CampusCard) -> Unit,
) {
    val colors = LocalEncoColors.current
    val days = stringArrayResource(R.array.campus_days)
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    val timeWidth = 40.dp
    val rowHeight = 65.dp
    val todayIndex = today.dayOfWeek.value - 1
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(colors.panel)) {
        Row(
            Modifier.fillMaxWidth().height(45.dp).padding(horizontal = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(timeWidth), contentAlignment = Alignment.Center) {
                EncoText(stringResource(R.string.schedule_periods_short), color = colors.muted, size = 10.sp)
            }
            days.forEachIndexed { index, name ->
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (index == todayIndex) colors.accentTint else colors.panel)
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EncoText(
                        name,
                        size = 11.sp,
                        weight = FontWeight.SemiBold,
                        color =
                            if (index ==
                                todayIndex
                            ) {
                                colors.accent
                            } else {
                                colors.text
                            },
                    )
                    EncoText(monday.plusDays(index.toLong()).dayOfMonth.toString(), size = 10.sp, color = colors.muted)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            val columnWidth = (maxWidth - timeWidth) / 7
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(rowHeight * grid.height)
                    .drawBehind {
                        val time = timeWidth.toPx()
                        val day = columnWidth.toPx()
                        drawRect(colors.accentTint.copy(alpha = .19f), Offset(time + day * todayIndex, 0f), Size(day, size.height))
                        for (index in 0..6) {
                            val x = time + day * index
                            drawLine(colors.line.copy(alpha = .62f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        }
                        for (row in grid.rows) {
                            val y = rowHeight.toPx() * row.offset
                            drawLine(colors.line.copy(alpha = .62f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        }
                    },
            ) {
                grid.rows.forEach { row ->
                    Column(
                        Modifier
                            .width(timeWidth)
                            .offset(y = rowHeight * row.offset)
                            .height(rowHeight)
                            .padding(top = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EncoText(coursePeriodLabel(checkNotNull(row.period.ref), compact = true), size = 11.sp, weight = FontWeight.Bold)
                        if (row.period.start.isEmpty()) {
                            EncoText(stringResource(R.string.schedule_period_unset), size = 9.sp, color = colors.muted)
                        } else {
                            EncoText(row.period.start, size = 9.sp, color = colors.muted)
                            EncoText(row.period.end, size = 9.sp, color = colors.muted)
                        }
                    }
                }
                grid.blocks.forEach { block ->
                    val laneWidth = columnWidth / block.lanes
                    val blockHeight = (rowHeight * block.height - 3.dp).coerceAtLeast(3.dp)
                    val x = timeWidth + columnWidth * (block.weekday - 1) + laneWidth * block.lane
                    CourseBlock(
                        Modifier
                            .offset(x = x + 1.5.dp, y = rowHeight * block.offset + 1.5.dp)
                            .width((laneWidth - 3.dp).coerceAtLeast(1.dp))
                            .height(blockHeight),
                        block,
                        days[block.weekday - 1],
                        showRoom = blockHeight >= 54.dp && block.lanes == 1,
                        onOpen = { onOpenCard(block.card) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CourseBlock(
    modifier: Modifier,
    block: CourseGridBlock,
    day: String,
    showRoom: Boolean,
    onOpen: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val dark = isSystemInDarkTheme()
    val palette =
        listOf(
            colors.accentTint to colors.accent,
            colors.positiveTint to colors.positive,
            if (dark) Color(0xFF503941) to Color(0xFFF5C4CC) else Color(0xFFF8E2E7) to Color(0xFF813D53),
            if (dark) Color(0xFF4C3D29) to Color(0xFFF9D399) else Color(0xFFF8EBCC) to Color(0xFF734A18),
            if (dark) Color(0xFF40344F) to Color(0xFFE3CBFF) else Color(0xFFEDE2F9) to Color(0xFF654394),
        )
    val (surface, foreground) = palette[Math.floorMod(block.card.title.hashCode(), palette.size)]
    val course = block.card.content as CampusCardContent.Course
    val description = stringResource(R.string.schedule_course_description, block.card.title, courseScheduleLabel(course, day), course.room)
    Column(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(surface)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = description }
            .padding(horizontal = 3.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        EncoText(
            block.card.title,
            color = foreground,
            size = 10.sp,
            weight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (showRoom && course.room.isNotBlank()) {
            EncoText(course.room, color = foreground, size = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ScheduleAction(
    title: Int,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(stringResource(title), color = if (enabled) colors.accent else colors.muted, size = 13.sp, weight = FontWeight.SemiBold)
    }
}
