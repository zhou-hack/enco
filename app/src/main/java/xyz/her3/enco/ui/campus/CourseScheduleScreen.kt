package xyz.her3.enco.ui.campus

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CourseGridBlock
import xyz.her3.enco.core.campus.CourseOccurrence
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.WeeklyCourseGrid
import xyz.her3.enco.core.campus.coursePeriodsWithRows
import xyz.her3.enco.core.campus.currentOrNextCourse
import xyz.her3.enco.core.campus.weeklyCourseGrid
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun CourseScheduleScreen(
    state: CampusBoardState,
    schedule: CourseScheduleState,
    editor: CourseScheduleViewModel,
    editing: Boolean,
    draft: String,
    onEditDraft: (String) -> Unit,
    showDialogs: Boolean,
    onOpenInput: () -> Unit,
    onCloseInput: () -> Unit,
    onText: (String) -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
    onOpenCard: (CampusCard) -> Unit,
    onOpenLocation: (CampusCard) -> Unit,
    onMoveCourse: (CampusCard, Int, CoursePeriodRef?) -> Unit,
    onDeleteCourse: (CampusCard) -> Unit,
) {
    val colors = LocalEncoColors.current
    var editingPeriods by rememberSaveable { mutableStateOf(false) }
    var portalLogin by rememberSaveable { mutableStateOf(false) }
    var portalMainReached by rememberSaveable { mutableStateOf(false) }
    var portalCookieMissing by rememberSaveable { mutableStateOf(false) }
    var portalWebView by remember { mutableStateOf<WebView?>(null) }
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val time = LocalDateTime.now()
            now = time
            delay(60_000L - time.second * 1_000L - time.nano / 1_000_000)
        }
    }
    val currentCourse = remember(state.cards, now) { currentOrNextCourse(state.cards, now)?.takeIf(CourseOccurrence::inProgress) }
    val weekStart = rememberCampusDate().with(DayOfWeek.MONDAY).plusWeeks(weekOffset.toLong())
    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) editor.analyze(uri)
        }
    val closePortalLogin = {
        portalWebView?.stopLoading()
        portalWebView?.destroy()
        portalWebView = null
        portalLogin = false
        portalMainReached = false
        portalCookieMissing = false
    }
    BackHandler(enabled = portalLogin, onBack = closePortalLogin)
    if (portalLogin) {
        EncoContentPage(
            horizontalPadding = 12.dp,
            footer = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    ScheduleAction(R.string.schedule_cancel, onClick = closePortalLogin)
                    ScheduleAction(R.string.schedule_portal_read, enabled = portalMainReached) {
                        val pageUrl = portalWebView?.url ?: "https://jw.fzrjxy.com/studentportal.php"
                        val cookieHeader = CookieManager.getInstance().getCookie(pageUrl).orEmpty()
                        val sessionId =
                            cookieHeader
                                .split(
                                    ';',
                                ).map(String::trim)
                                .firstOrNull { it.startsWith("PHPSESSID=") }
                                ?.substringAfter('=')
                        if (sessionId.isNullOrBlank() || !sessionId.matches(Regex("[A-Za-z0-9_-]+"))) {
                            portalCookieMissing = true
                        } else {
                            editor.importFromPortal(sessionId)
                            closePortalLogin()
                        }
                    }
                }
            },
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ChatIconButton(ControlSymbol.BACK, R.string.schedule_cancel, onClick = closePortalLogin)
                EncoText(stringResource(R.string.schedule_portal_title), size = 20.sp, weight = FontWeight.SemiBold)
            }
            EncoText(stringResource(R.string.schedule_portal_hint), size = 12.sp, color = colors.muted)
            if (portalCookieMissing) {
                EncoText(
                    stringResource(R.string.schedule_portal_cookie_missing),
                    color = colors.error,
                    size = 12.sp,
                )
            }
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { context ->
                    WebView(context).apply {
                        portalWebView = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient =
                            object : WebViewClient() {
                                override fun onPageFinished(
                                    view: WebView,
                                    url: String,
                                ) {
                                    val page = Uri.parse(url)
                                    portalMainReached =
                                        page.host.equals("jw.fzrjxy.com", ignoreCase = true) &&
                                        page.path
                                            .orEmpty()
                                            .trimEnd('/')
                                            .endsWith("/Main", ignoreCase = true)
                                }
                            }
                        loadUrl("https://jw.fzrjxy.com/studentportal.php")
                    }
                },
            )
        }
        return
    }
    val preview = schedule.preview
    val previewCourses = preview?.courses.orEmpty()
    val visibleCards =
        if (preview == null) {
            state.cards
        } else {
            state.cards.filterNot { it.content is CampusCardContent.Course } + previewCourses
        }
    val previewIds = remember(previewCourses) { previewCourses.map(CampusCard::id).toSet() }
    val grid =
        remember(schedule.periods, state.cards, previewCourses, preview?.periodCount, preview?.noonCount, weekStart) {
            if (preview == null) {
                weeklyCourseGrid(schedule.periods, state.cards, weekStart)
            } else {
                val periods = coursePeriodsWithRows(schedule.periods, preview.periodCount, preview.noonCount)
                weeklyCourseGrid(periods, visibleCards, weekStart)
            }
        }
    val notice = schedule.notice
    BackHandler(enabled = showDialogs && preview != null && !editing) {
        if (!schedule.savingCourses) editor.cancelImport()
    }
    EncoContentPage(
        horizontalPadding = 12.dp,
        footer = { CampusComposer(state, editing, draft, onEditDraft, onOpenInput, onCloseInput, onText, onUndo, course = true) },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            EncoText(stringResource(R.string.enco_tab_course), Modifier.weight(1f), size = 30.sp, weight = FontWeight.Bold)
            ScheduleAction(R.string.schedule_portal_login, enabled = schedule.canImport) {
                portalCookieMissing = false
                portalLogin = true
            }
            ChatIconButton(ControlSymbol.EDIT, R.string.schedule_periods_edit, enabled = schedule.canImport) {
                editingPeriods = true
            }
            ChatIconButton(ControlSymbol.PLUS, R.string.campus_course_add, enabled = state.canWrite, onClick = onOpenInput)
            ChatIconButton(ControlSymbol.CAPTURE, R.string.schedule_import_image, enabled = schedule.canImport) {
                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChatIconButton(ControlSymbol.BACK, R.string.schedule_previous_week) { weekOffset-- }
            val pattern = DateTimeFormatter.ofPattern(stringResource(R.string.campus_card_date_format))
            EncoText(
                stringResource(R.string.schedule_week_dates, weekStart.format(pattern), weekStart.plusDays(6).format(pattern)),
                Modifier.weight(1f),
                size = 13.sp,
                color = colors.muted,
            )
            if (weekOffset != 0) ScheduleAction(R.string.schedule_this_week) { weekOffset = 0 }
            ChatIconButton(ControlSymbol.NEXT, R.string.schedule_next_week) { weekOffset++ }
        }
        if (schedule.analyzing) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (schedule.portalProgress == null) {
                        EncoText(stringResource(R.string.schedule_import_working), size = 13.sp, color = colors.muted)
                    } else {
                        EncoText(
                            stringResource(R.string.schedule_portal_progress, schedule.portalProgress),
                            size = 13.sp,
                            color = colors.muted,
                        )
                        Box(
                            Modifier.fillMaxWidth().height(4.dp).background(colors.line, RoundedCornerShape(2.dp)),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth((schedule.portalProgress / 25f).coerceIn(0f, 1f))
                                    .height(4.dp)
                                    .background(colors.accent, RoundedCornerShape(2.dp)),
                            )
                        }
                    }
                }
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
        } else if (notice != null && preview == null) {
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
        WeekGrid(
            Modifier.weight(1f),
            grid,
            canEdit =
                state.canWrite && schedule.periodsReady && !editing && !schedule.analyzing && !schedule.savingCourses &&
                    !schedule.savingPeriods && preview == null,
            previewIds = previewIds,
            selected = preview?.selected,
            saving = schedule.savingCourses,
            currentCourse = currentCourse,
            onSelectCourse = editor::selectCourse,
            onOpenCard = { card ->
                val course = card.content as CampusCardContent.Course
                if (course.room.isBlank()) onOpenCard(card) else onOpenLocation(card)
            },
            onMoveCourse = onMoveCourse,
            onDeleteCourse = onDeleteCourse,
        )
        if (preview != null) {
            CourseImportBar(
                preview,
                schedule.savingCourses,
                notice == R.string.schedule_import_save_failed,
                editor::cancelImport,
                editor::confirmImport,
            )
        }
    }
    if (showDialogs && editingPeriods) {
        CoursePeriodsDialog(
            periods = schedule.periods,
            usedSpans = state.cards.mapNotNull { (it.content as? CampusCardContent.Course)?.periodSpan },
            saving = schedule.savingPeriods,
            error = notice == R.string.schedule_period_save_failed,
            onClose = { editingPeriods = false },
            onSave = { editor.savePeriods(it) { editingPeriods = false } },
        )
    }
}

@Composable
private fun CourseImportBar(
    preview: CourseImportPreview,
    saving: Boolean,
    error: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val label =
        when {
            saving -> stringResource(R.string.schedule_import_saving)
            preview.courses.isEmpty() -> stringResource(R.string.schedule_import_pending_periods, preview.newPeriods)
            else -> stringResource(R.string.schedule_import_pending_courses, preview.selected.size)
        }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .background(colors.panel, RoundedCornerShape(17.dp))
            .padding(horizontal = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            EncoText(
                label,
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                size = 13.sp,
                weight = FontWeight.SemiBold,
            )
            ScheduleAction(R.string.schedule_cancel, !saving, onCancel)
            ScheduleAction(R.string.schedule_save, preview.canConfirm && !saving, onSave)
        }
        if (error || preview.unreadable > 0) {
            EncoText(
                if (error) {
                    stringResource(R.string.schedule_import_save_failed)
                } else {
                    stringResource(R.string.schedule_import_unreadable, preview.unreadable)
                },
                Modifier.padding(bottom = 8.dp),
                size = 12.sp,
                color = if (error) colors.error else colors.warning,
            )
        }
    }
}

@Composable
private fun WeekGrid(
    modifier: Modifier,
    grid: WeeklyCourseGrid,
    canEdit: Boolean,
    previewIds: Set<String>,
    selected: Set<String>?,
    saving: Boolean,
    currentCourse: CourseOccurrence?,
    onSelectCourse: (String, Boolean) -> Unit,
    onOpenCard: (CampusCard) -> Unit,
    onMoveCourse: (CampusCard, Int, CoursePeriodRef?) -> Unit,
    onDeleteCourse: (CampusCard) -> Unit,
) {
    val colors = LocalEncoColors.current
    val days = stringArrayResource(R.array.campus_days)
    val timeWidth = 40.dp
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val moveCourse by rememberUpdatedState(onMoveCourse)
    val deleteCourse by rememberUpdatedState(onDeleteCourse)
    var viewportOrigin by remember { mutableStateOf(Offset.Zero) }
    var trashBounds by remember { mutableStateOf(Rect.Zero) }
    var drag by remember(grid, canEdit) { mutableStateOf<CourseDrag?>(null) }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(colors.panel)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(timeWidth), contentAlignment = Alignment.Center) {
                EncoText(stringResource(R.string.schedule_periods_short), color = colors.muted, size = 10.sp)
            }
            for (name in days) {
                Box(Modifier.weight(1f).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                    EncoText(name, size = 11.sp, weight = FontWeight.SemiBold)
                }
            }
        }
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onGloballyPositioned { viewportOrigin = it.positionInRoot() },
        ) {
            val columnWidth = (maxWidth - timeWidth) / 7
            val rowHeight = (maxHeight / grid.height).coerceIn(38.dp * fontScale, 65.dp * fontScale)
            val savedScroll = rememberScrollState()
            val timeWidthPx = with(density) { timeWidth.toPx() }
            val columnWidthPx = with(density) { columnWidth.toPx() }
            val rowHeightPx = with(density) { rowHeight.toPx() }
            val scroll =
                if (selected == null) {
                    savedScroll
                } else {
                    val firstPending =
                        remember(grid, previewIds) { grid.blocks.filter { it.card.id in previewIds }.minOfOrNull { it.offset } }
                    rememberScrollState(initial = (rowHeightPx * (firstPending ?: 0f)).roundToInt())
                }
            val viewportHeight = constraints.maxHeight
            val viewportWidth = constraints.maxWidth
            Box(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .height(rowHeight * grid.height)
                    .drawBehind {
                        val time = timeWidth.toPx()
                        val day = columnWidth.toPx()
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
                            .padding(top = 1.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EncoText(coursePeriodLabel(checkNotNull(row.period.ref), compact = true), size = 10.sp, weight = FontWeight.Bold)
                        if (row.period.start.isEmpty()) {
                            EncoText(stringResource(R.string.schedule_period_unset), size = 8.sp, color = colors.muted)
                        } else {
                            EncoText(row.period.start, size = 8.sp, color = colors.muted)
                            EncoText(row.period.end, size = 8.sp, color = colors.muted)
                        }
                    }
                }
                grid.blocks.forEach { block ->
                    val laneWidth = columnWidth / block.lanes
                    val blockHeight = (rowHeight * block.height - 3.dp).coerceAtLeast(3.dp)
                    val x = timeWidth + columnWidth * (block.weekday - 1) + laneWidth * block.lane + 1.5.dp
                    val y = rowHeight * block.offset + 1.5.dp
                    val gesture =
                        if (canEdit) {
                            Modifier.pointerInput(grid, block, x, y, columnWidthPx, rowHeightPx, viewportHeight) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { touch ->
                                        val origin = Offset(x.roundToPx().toFloat(), y.roundToPx().toFloat() - scroll.value)
                                        trashBounds = Rect.Zero
                                        drag = CourseDrag(origin + touch, block)
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragCancel = { drag = null },
                                    onDragEnd = {
                                        val finished = drag
                                        drag = null
                                        if (finished?.moved == true) {
                                            val point = finished.position
                                            val weekday = ((point.x - timeWidthPx) / columnWidthPx).toInt() + 1
                                            if (trashBounds.contains(point + viewportOrigin)) {
                                                deleteCourse(block.card)
                                            } else if (point.x >= timeWidthPx && weekday in 1..7 && point.y >= 0 &&
                                                point.y < viewportHeight
                                            ) {
                                                val start = grid.rows.minBy { abs(it.offset - block.offset) }
                                                val movedTop = block.offset + (point.y - finished.start.y) / rowHeightPx
                                                val target = grid.rows.minBy { abs(it.offset - movedTop) }
                                                if (weekday != block.weekday || target != start) {
                                                    moveCourse(block.card, weekday, target.period.ref.takeIf { target != start })
                                                }
                                            }
                                        }
                                    },
                                ) { _, delta ->
                                    drag =
                                        drag?.let {
                                            val position = it.position + delta
                                            it.copy(
                                                position = position,
                                                moved =
                                                    it.moved || (position - it.start).getDistance() >= viewConfiguration.touchSlop,
                                            )
                                        }
                                }
                            }
                        } else {
                            Modifier
                        }
                    CourseBlock(
                        Modifier
                            .offset(x = x, y = y)
                            .width((laneWidth - 3.dp).coerceAtLeast(1.dp))
                            .height(blockHeight)
                            .alpha(if (drag?.block == block) .35f else 1f),
                        block,
                        days[block.weekday - 1],
                        showRoom = blockHeight >= 34.dp * fontScale,
                        titleLines =
                            when {
                                blockHeight >= 65.dp * fontScale -> 3
                                blockHeight >= 49.dp * fontScale -> 2
                                else -> 1
                            },
                        dragGesture = gesture,
                        browsing = selected == null,
                        pendingSelection = selected?.contains(block.card.id)?.takeIf { block.card.id in previewIds },
                        saving = saving,
                        currentCourse = currentCourse,
                        onSelect = { onSelectCourse(block.card.id, it) },
                        onOpen = { if (drag == null) onOpenCard(block.card) },
                    )
                }
            }
            drag?.let { active ->
                val previewWidth = 136.dp.coerceAtMost(maxWidth)
                EncoText(
                    active.block.card.title,
                    Modifier
                        .offset {
                            val x = (active.position.x - previewWidth.toPx() / 2).roundToInt()
                            IntOffset(
                                x.coerceIn(0, (viewportWidth - previewWidth.roundToPx()).coerceAtLeast(0)),
                                (active.position.y - 44.dp.toPx()).roundToInt().coerceAtLeast(0),
                            )
                        }.width(previewWidth)
                        .background(colors.accent, RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    size = 12.sp,
                    weight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onAccent,
                )
                CourseTrash(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).onGloballyPositioned { trashBounds = it.boundsInRoot() },
                    hovering = trashBounds.contains(active.position + viewportOrigin),
                )
            }
        }
    }
}

private data class CourseDrag(
    val start: Offset,
    val block: CourseGridBlock,
    val position: Offset = start,
    val moved: Boolean = false,
)

@Composable
private fun CourseTrash(
    modifier: Modifier,
    hovering: Boolean,
) {
    Row(
        modifier
            .background(if (hovering) Color(0xFF9F102D) else Color(0xFFBA213C), RoundedCornerShape(24.dp))
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlIcon(ControlSymbol.TRASH, color = Color.White)
        EncoText(stringResource(R.string.schedule_course_drop_to_delete), size = 13.sp, color = Color.White, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun CourseBlock(
    modifier: Modifier,
    block: CourseGridBlock,
    day: String,
    showRoom: Boolean,
    titleLines: Int,
    dragGesture: Modifier,
    browsing: Boolean,
    pendingSelection: Boolean?,
    saving: Boolean,
    currentCourse: CourseOccurrence?,
    onSelect: (Boolean) -> Unit,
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
    val isCurrent =
        currentCourse?.let { occurrence ->
            occurrence.title == block.card.title &&
                occurrence.course == course &&
                block.weekday == occurrence.date.dayOfWeek.value &&
                (course.date == null || course.date == occurrence.date.toString())
        } == true
    val currentOutline = Color.Black.copy(alpha = .32f).compositeOver(foreground)
    val description = stringResource(R.string.schedule_course_description, block.card.title, courseScheduleLabel(course, day), course.room)
    val shape = RoundedCornerShape(7.dp)
    val interaction =
        if (pendingSelection == null) {
            (if (isCurrent) Modifier.border(2.dp, currentOutline, shape) else Modifier)
                .clickable(enabled = browsing, role = Role.Button, onClick = onOpen)
                .then(dragGesture)
        } else {
            Modifier
                .border(1.dp, colors.accent, shape)
                .toggleable(value = pendingSelection, enabled = !saving, role = Role.Checkbox, onValueChange = onSelect)
        }
    Column(
        modifier
            .alpha(if (pendingSelection == false) .4f else 1f)
            .clip(shape)
            .background(surface.copy(alpha = if (isCurrent) 1f else .58f).compositeOver(colors.panel))
            .drawBehind {
                val stripe = 2.dp.toPx()
                drawLine(foreground.copy(alpha = .75f), Offset(stripe / 2, 0f), Offset(stripe / 2, size.height), stripe)
            }.then(interaction)
            .semantics { contentDescription = description }
            .padding(start = 5.dp, end = 2.dp, top = 3.dp, bottom = 3.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        val room = classroomCode(course.room) ?: course.room.trim()
        val hasRoom = showRoom && room.isNotEmpty()
        EncoText(
            block.card.title,
            modifier = if (hasRoom) Modifier.weight(1f, fill = false) else Modifier,
            color = colors.text,
            size = 10.sp,
            weight = FontWeight.Bold,
            maxLines = if (hasRoom) titleLines else titleLines.coerceAtLeast(2),
            overflow = TextOverflow.Ellipsis,
        )
        if (hasRoom) {
            EncoText(room, color = foreground, size = 9.sp, weight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .pressScale(enabled = enabled, interaction = interaction)
            .clickable(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ).heightIn(min = 44.dp)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(stringResource(title), color = if (enabled) colors.accent else colors.muted, size = 13.sp, weight = FontWeight.SemiBold)
    }
}
