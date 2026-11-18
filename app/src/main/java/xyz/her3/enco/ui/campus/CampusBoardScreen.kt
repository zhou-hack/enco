package xyz.her3.enco.ui.campus

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardGroup
import xyz.her3.enco.device.service.PhoneTaskStatus
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.statusText
import xyz.her3.enco.ui.theme.EncoBackdrop
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.floatingSurface
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun CampusBoardScreen(
    state: CampusBoardState,
    task: PhoneTaskStatus,
    onOpenChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onText: (String) -> Unit,
    onVoice: () -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = LocalEncoColors.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now()
            today = now.toLocalDate()
            val midnight = today.plusDays(1).atStartOfDay(now.zone)
            delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1L))
        }
    }
    val groups =
        remember(state.cards, today) {
            state.cards
                .sortedWith(compareBy<CampusCard> { it.date }.thenBy { it.time })
                .groupBy { it.group(today) }
        }
    val datePattern = stringResource(R.string.campus_header_date_format)
    val dateLabel =
        remember(today, datePattern) {
            today.format(DateTimeFormatter.ofPattern(datePattern, Locale.SIMPLIFIED_CHINESE))
        }
    EncoBackdrop {
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .imePadding()
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    EncoText(dateLabel, size = 13.sp, color = colors.muted, weight = FontWeight.Medium)
                    EncoText(stringResource(R.string.campus_title), size = 29.sp, weight = FontWeight.Bold)
                }
                ChatIconButton(ControlSymbol.CHAT, R.string.chat_title, onClick = onOpenChat)
                ChatIconButton(ControlSymbol.SETTINGS, R.string.model_settings, onClick = onOpenSettings)
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 12.dp),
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

                    else -> {
                        CampusCardGroup.entries.forEach { group ->
                            val cards = groups[group].orEmpty()
                            if (cards.isNotEmpty() || (state.cards.isEmpty() && group == CampusCardGroup.TODAY)) {
                                item(key = group.name) {
                                    EncoText(
                                        stringResource(group.label),
                                        Modifier.padding(start = 3.dp, top = 6.dp),
                                        size = 16.sp,
                                        weight = FontWeight.Bold,
                                    )
                                }
                                if (cards.isEmpty()) {
                                    item { EmptyBoardCard() }
                                }
                                items(cards, key = CampusCard::id) { card -> BoardCard(card, group) }
                            }
                        }
                    }
                }
            }
            CampusComposer(state, onText, onVoice, onUndo)
        }
    }
}

@Composable
private fun EmptyBoardCard() {
    val colors = LocalEncoColors.current
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(18.dp)).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        EncoText(stringResource(R.string.campus_empty_title), size = 16.sp, weight = FontWeight.SemiBold)
        EncoText(stringResource(R.string.campus_empty_hint), color = colors.muted)
    }
}

@Composable
private fun BoardCard(
    card: CampusCard,
    group: CampusCardGroup,
) {
    val colors = LocalEncoColors.current
    val datePattern = stringResource(R.string.campus_card_date_format)
    val due =
        remember(card.date, card.time, datePattern) {
            card.date?.let { date ->
                listOfNotNull(LocalDate.parse(date).format(DateTimeFormatter.ofPattern(datePattern)), card.time).joinToString(" ")
            }
        }
    val today = group == CampusCardGroup.TODAY
    Row(
        modifier = Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(18.dp)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(if (today) colors.accentTint else colors.inset, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ControlIcon(
                if (group == CampusCardGroup.INBOX) ControlSymbol.LAYERS else ControlSymbol.PLAN,
                Modifier.size(19.dp),
                if (today) colors.accent else colors.muted,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            EncoText(card.title, size = 16.sp, weight = FontWeight.SemiBold)
            if (due != null) EncoText(stringResource(R.string.campus_card_due, due), size = 12.sp, color = colors.accent)
            if (card.detail.isNotBlank()) EncoText(card.detail, size = 13.sp, color = colors.muted)
        }
    }
}

@Composable
private fun CampusComposer(
    state: CampusBoardState,
    onText: (String) -> Unit,
    onVoice: () -> Unit,
    onUndo: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val enabled = !state.busy && !state.loading && !state.loadFailed
    BackHandler(enabled = editing) { editing = false }
    LaunchedEffect(editing) {
        if (editing) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    val submit = {
        if (enabled && draft.isNotBlank()) {
            onText(draft)
            draft = ""
            keyboard?.hide()
            editing = false
        }
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val message = if (state.busy) R.string.campus_working else state.notice
        if (state.question != null || message != null || state.canUndo) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(colors.panel, RoundedCornerShape(16.dp))
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                state.question?.let { EncoText(it, weight = FontWeight.SemiBold) }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (message != null) EncoText(stringResource(message), Modifier.weight(1f), color = colors.muted)
                    if (state.canUndo) TextButton(R.string.campus_undo, enabled = !state.busy, onClick = onUndo)
                }
            }
        }
        if (editing) {
            val hint = stringResource(if (state.question == null) R.string.campus_input_hint else R.string.campus_reply_hint)
            Row(
                Modifier.fillMaxWidth().floatingSurface(RoundedCornerShape(23.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChatIconButton(ControlSymbol.CLOSE, R.string.campus_close_input, floating = false) {
                    keyboard?.hide()
                    editing = false
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.take(500) },
                    modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = hint },
                    textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(colors.accent),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    decorationBox = { input ->
                        Box {
                            if (draft.isEmpty()) EncoText(hint, color = colors.muted)
                            input()
                        }
                    },
                )
                ChatIconButton(
                    ControlSymbol.SEND,
                    R.string.chat_send,
                    primary = true,
                    enabled = enabled && draft.isNotBlank(),
                    onClick = submit,
                )
            }
        } else {
            val label = stringResource(R.string.campus_open_keyboard)
            Box(
                modifier =
                    Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(if (enabled) colors.accent else colors.inset)
                        .combinedClickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = label,
                            onLongClickLabel = stringResource(R.string.campus_open_voice),
                            onLongClick = onVoice,
                            onClick = { editing = true },
                        ).semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                ControlIcon(ControlSymbol.MIC, Modifier.size(25.dp), if (enabled) colors.onAccent else colors.muted)
            }
            EncoText(stringResource(R.string.campus_input_gestures), size = 11.sp, color = colors.muted)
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

private val CampusCardGroup.label: Int
    get() =
        when (this) {
            CampusCardGroup.TODAY -> R.string.campus_today
            CampusCardGroup.WEEK -> R.string.campus_week
            CampusCardGroup.INBOX -> R.string.campus_inbox
            CampusCardGroup.LATER -> R.string.campus_later
        }
