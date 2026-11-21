package xyz.her3.enco.ui.campus

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CampusCardGroup
import xyz.her3.enco.core.campus.campusOverview
import xyz.her3.enco.device.service.PhoneTaskStatus
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.statusText
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun CampusBoardScreen(
    state: CampusBoardState,
    task: PhoneTaskStatus,
    onOpenChat: () -> Unit,
    onOpenSchedule: () -> Unit,
    editing: Boolean,
    draft: String,
    onEditDraft: (String) -> Unit,
    voiceButton: @Composable () -> Unit,
    onOpenInput: () -> Unit,
    onCloseInput: () -> Unit,
    onText: (String) -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
    onToggleItem: (CampusCard, Int) -> Unit,
    onToggleTask: (CampusCard) -> Unit,
    onOpenCard: (CampusCard) -> Unit,
) {
    val colors = LocalEncoColors.current
    val today = rememberCampusDate()
    var savedSection by rememberSaveable { mutableStateOf(BoardSection.ALL) }
    val section = if (savedSection == BoardSection.COURSE) BoardSection.TASKS else savedSection
    val boardCards = remember(state.cards, section) { state.cards.filter(section::includes) }
    val overview = remember(boardCards, today) { campusOverview(boardCards, today) }
    val dataGroups =
        remember(boardCards, today, section) {
            if (section != BoardSection.DATA) return@remember emptyMap()
            boardCards
                .sortedWith(compareBy<CampusCard> { it.date }.thenBy { it.time })
                .groupBy { it.group(today) }
        }
    val datePattern = stringResource(R.string.campus_header_date_format)
    val dateLabel =
        remember(today, datePattern) {
            today.format(DateTimeFormatter.ofPattern(datePattern, Locale.SIMPLIFIED_CHINESE))
        }
    EncoContentPage(
        footer = { CampusComposer(state, editing, draft, onEditDraft, voiceButton, onOpenInput, onCloseInput, onText, onUndo) },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            EncoText(dateLabel, size = 13.sp, color = colors.muted, weight = FontWeight.Medium)
            EncoText(stringResource(R.string.campus_title), size = 32.sp, weight = FontWeight.Bold)
        }
        CampusCourseBanner(state.cards, onOpenSchedule)
        BoardSections(section, onSelect = { savedSection = it })
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val minimumContentHeight = (maxHeight - 40.dp).coerceAtLeast(0.dp)
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                if (task.running) {
                    item {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(colors.accentTint)
                                    .clickable(role = Role.Button, onClick = onOpenChat)
                                    .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ControlIcon(ControlSymbol.PHONE, Modifier.size(20.dp), colors.accent)
                            EncoText(task.statusText(), Modifier.weight(1f), weight = FontWeight.SemiBold)
                            ControlIcon(ControlSymbol.NEXT, Modifier.size(16.dp), colors.accent)
                        }
                    }
                }
                when {
                    state.loading -> {
                        item { EncoText(stringResource(R.string.campus_loading), color = colors.muted) }
                    }

                    state.loadFailed -> {
                        item {
                            EncoText(stringResource(R.string.campus_load_failed), color = colors.error)
                            TextButton(R.string.campus_retry, onClick = onRetry)
                        }
                    }

                    section == BoardSection.DATA -> {
                        if (dataGroups.isEmpty()) {
                            item { EncoText(stringResource(R.string.campus_section_empty), color = colors.muted) }
                        }
                        CampusCardGroup.entries.forEach { group ->
                            val cards = dataGroups[group].orEmpty()
                            if (cards.isNotEmpty()) {
                                item(key = group.name) {
                                    EncoText(
                                        stringResource(group.label),
                                        Modifier.padding(start = 3.dp, top = 6.dp),
                                        size = 16.sp,
                                        weight = FontWeight.Bold,
                                    )
                                }
                                items(cards, key = CampusCard::id) { card ->
                                    CampusCardView(card, today, onOpen = { onOpenCard(card) })
                                }
                            }
                        }
                    }

                    else -> {
                        item(key = "overview") {
                            Box(Modifier.heightIn(min = minimumContentHeight)) {
                                CampusBoardOverview(overview) { card, isTask ->
                                    CampusCardView(
                                        card,
                                        today,
                                        onToggleItem = if (state.canWrite) ({ index -> onToggleItem(card, index) }) else null,
                                        onOpen = { onOpenCard(card) },
                                        compact = !isTask,
                                        onToggleTask = if (isTask && card.content == null) ({ onToggleTask(card) }) else null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class BoardSection(
    val title: Int,
) {
    ALL(R.string.campus_section_all),
    TASKS(R.string.campus_section_tasks),
    DATA(R.string.campus_section_data),

    // 保留旧版已保存的筛选值，恢复时回到事项。
    COURSE(R.string.enco_tab_course),
    ;

    fun includes(card: CampusCard): Boolean {
        if (card.content is CampusCardContent.Course) return false
        return when (this) {
            ALL, COURSE -> {
                true
            }

            TASKS -> {
                card.content == null || card.content is CampusCardContent.Checklist ||
                    card.content == CampusCardContent.Countdown || card.content is CampusCardContent.CalendarEvent
            }

            DATA -> {
                !TASKS.includes(card)
            }
        }
    }
}

@Composable
private fun BoardSections(
    selected: BoardSection,
    onSelect: (BoardSection) -> Unit,
) {
    val colors = LocalEncoColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BoardSection.entries.filterNot { it == BoardSection.COURSE }.forEach { section ->
            val active = section == selected
            val shape = RoundedCornerShape(17.dp)
            Box(
                Modifier
                    .clip(shape)
                    .background(if (active) colors.accentTint else colors.panel.copy(alpha = .57f))
                    .selectable(active, role = Role.Tab, onClick = { onSelect(section) })
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                EncoText(
                    stringResource(section.title),
                    color = if (active) colors.accent else colors.muted,
                    weight = if (active) FontWeight.Bold else FontWeight.Medium,
                    size = 13.sp,
                )
            }
        }
    }
}

internal const val CAMPUS_COMMAND_LIMIT = 500

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CampusComposer(
    state: CampusBoardState,
    editing: Boolean,
    draft: String,
    onEditDraft: (String) -> Unit,
    voiceButton: @Composable () -> Unit,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onText: (String) -> Unit,
    onUndo: () -> Unit,
    course: Boolean = false,
) {
    val colors = LocalEncoColors.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val imeTarget = WindowInsets.imeAnimationTarget
    val density = LocalDensity.current
    val focus = remember { FocusRequester() }
    val close = {
        keyboard?.hide()
        focusManager.clearFocus()
        onClose()
    }
    val closeInput by rememberUpdatedState(close)
    BackHandler(enabled = editing, onBack = close)
    LaunchedEffect(editing, imeTarget, density) {
        if (editing) {
            focus.requestFocus()
            keyboard?.show()
            // 仅在输入法确实打开并收起后结束编辑。
            snapshotFlow { imeTarget.getBottom(density) > 0 }
                .dropWhile { !it }
                .first { !it }
            closeInput()
        }
    }
    val submit = {
        if (state.canWrite && draft.isNotBlank()) {
            onText(draft)
            onEditDraft("")
            close()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val message = if (state.busy) R.string.campus_working else state.notice
        if (state.question != null || message != null || state.canUndo) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(colors.panel, RoundedCornerShape(16.dp))
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                state.question?.let { EncoText(it, weight = FontWeight.SemiBold) }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (message != null) {
                        val label =
                            if (message == R.string.campus_batch_applied) {
                                stringResource(message, state.batchSize)
                            } else {
                                stringResource(message)
                            }
                        EncoText(label, Modifier.weight(1f), color = colors.muted)
                    }
                    if (state.canUndo) TextButton(R.string.campus_undo, enabled = state.canWrite, onClick = onUndo)
                }
            }
        }
        val hint =
            stringResource(
                when {
                    state.question != null -> R.string.campus_reply_hint
                    course -> R.string.campus_course_input_hint
                    else -> R.string.campus_input_hint
                },
            )
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.panel, RoundedCornerShape(30.dp))
                .border(1.dp, colors.line, RoundedCornerShape(30.dp))
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editing) ChatIconButton(ControlSymbol.CLOSE, R.string.campus_close_input, floating = false, onClick = close)
            BasicTextField(
                value = draft,
                onValueChange = { onEditDraft(it.take(CAMPUS_COMMAND_LIMIT)) },
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .onFocusChanged { if (it.isFocused && !editing) onOpen() }
                        .semantics { contentDescription = hint }
                        .padding(start = if (editing) 0.dp else 12.dp, top = 11.dp, bottom = 11.dp),
                textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
                cursorBrush = SolidColor(colors.accent),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                decorationBox = { input ->
                    Box {
                        if (draft.isEmpty()) EncoText(hint, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        input()
                    }
                },
            )
            voiceButton()
            ChatIconButton(
                ControlSymbol.SEND,
                R.string.chat_send,
                floating = false,
                enabled = state.canWrite && draft.isNotBlank(),
                onClick = submit,
            )
        }
    }
}

@Composable
internal fun CampusDeletionDialog(
    titles: List<String>,
    onDecision: (Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current
    Dialog(onDismissRequest = { onDecision(false) }) {
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .background(colors.panel, RoundedCornerShape(24.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EncoText(stringResource(R.string.campus_delete_confirmation), size = 20.sp, weight = FontWeight.Bold)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (title in titles) EncoText(title, color = colors.error)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(R.string.schedule_cancel) { onDecision(false) }
                TextButton(R.string.campus_confirm_delete) { onDecision(true) }
            }
        }
    }
}

@Composable
private fun TextButton(
    label: Int,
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
        EncoText(stringResource(label), color = if (enabled) colors.accent else colors.muted, weight = FontWeight.SemiBold)
    }
}

internal val CampusCardGroup.label: Int
    get() =
        when (this) {
            CampusCardGroup.TODAY -> R.string.campus_today
            CampusCardGroup.WEEK -> R.string.campus_week
            CampusCardGroup.INBOX -> R.string.campus_inbox
            CampusCardGroup.LATER -> R.string.campus_later
        }
