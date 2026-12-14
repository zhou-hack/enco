package xyz.her3.enco.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.TaskPhase
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.device.service.PhoneTaskStatus
import xyz.her3.enco.relay.RelaySession
import xyz.her3.enco.ui.ComposerPhoto
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.campus.CampusBoardState
import xyz.her3.enco.ui.campus.CampusCardView
import xyz.her3.enco.ui.campus.CampusChatEditPreview
import xyz.her3.enco.ui.campus.rememberCampusDate
import xyz.her3.enco.ui.confirm.PhoneTaskPreview
import xyz.her3.enco.ui.motion.Motion
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.phaseText
import xyz.her3.enco.ui.relay.RelayConversation
import xyz.her3.enco.ui.relay.RelayFileHandler
import xyz.her3.enco.ui.relay.RelayInteraction
import xyz.her3.enco.ui.relay.RelayState
import xyz.her3.enco.ui.statusText
import xyz.her3.enco.ui.theme.EncoLogo
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.MarkdownText
import xyz.her3.enco.ui.theme.floatingSurface

@Composable
internal fun ChatScreen(
    state: ChatState,
    computerExecution: Boolean,
    executionAvailable: Boolean,
    onEditDraft: (String) -> Unit,
    onSend: () -> Unit,
    onChoosePhoto: () -> Unit,
    onChangeExecution: () -> Unit,
    computerSessions: List<RelaySession> = emptyList(),
    openComputerSession: String? = null,
    onOpenComputerSession: (String?) -> Unit = {},
    /** 打开电脑对话时，电脑那边的消息、任务和事件；打开手机对话时为 null。 */
    relayState: RelayState? = null,
    onRelayRespond: (RelayInteraction, kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    onRelayOlder: () -> Unit = {},
    onRelayFile: RelayFileHandler = { _, _ -> },
    onRemoveScreenshot: () -> Unit,
    onNewChat: () -> Unit,
    onOpenChat: (Long) -> Unit,
    onOpenCampus: () -> Unit,
    board: CampusBoardState,
    onOpenCard: (CampusCard) -> Unit,
    onSaveCard: (CampusCard) -> Unit,
    onToggleSavedItem: (CampusCard, Int) -> Unit,
    onToggleSavedTask: (CampusCard) -> Unit,
    onTogglePreviewItem: (Int, Int) -> Unit,
    onUndoEditPreview: (Int) -> Unit,
    onStop: () -> Unit,
    onModelSettings: () -> Unit,
    onPhoneControl: () -> Unit,
    task: PhoneTaskStatus,
    onStopPhoneTask: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val list = rememberLazyListState()
    val active = task.takeIf { it.taskId != null && state.activeTaskId == it.taskId }
    val busy = state.generating || state.phoneTurn || task.running
    val showPending = state.pending.isNotEmpty()
    val title = state.title.orEmpty().ifBlank { stringResource(R.string.app_name) }
    val today = rememberCampusDate()
    val savedCards = remember(board.cards) { board.cards.associateBy(CampusCard::id) }
    var drawer by rememberSaveable { mutableStateOf(false) }
    BackHandler(drawer) { drawer = false }
    LaunchedEffect(state.chatId, state.messages.size, state.pending) {
        if (state.messages.isNotEmpty() || showPending) list.scrollToItem(0)
    }

    Box(Modifier.fillMaxSize()) {
        ChatPage {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatIconButton(ControlSymbol.MENU, R.string.chat_sessions) { drawer = true }
                Column(
                    modifier = Modifier.weight(1f).floatingSurface().padding(horizontal = 13.dp, vertical = 5.dp),
                ) {
                    EncoText(title, size = 14.sp, weight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val connected = state.model.isNotBlank()
                        Box(Modifier.size(5.dp).background(if (connected) colors.positive else colors.muted, CircleShape))
                        EncoText(
                            stringResource(
                                when {
                                    busy -> R.string.chat_working
                                    connected -> R.string.chat_session_ready
                                    else -> R.string.chat_session_unconfigured
                                },
                            ),
                            size = 10.sp,
                            color = colors.muted,
                            maxLines = 1,
                        )
                    }
                }
                ChatExecutionMenu(computerExecution, !busy && executionAvailable, onChangeExecution)
                ChatIconButton(ControlSymbol.EDIT, R.string.chat_new, enabled = !busy, onClick = onNewChat)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                val computer = relayState?.takeIf { openComputerSession != null }
                if (computer != null) {
                    ComputerConversation(computer, onRelayRespond, onRelayOlder, onRelayFile)
                } else if (state.messages.isEmpty() && !showPending) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(bottom = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        EncoText(stringResource(R.string.chat_empty_title), size = 29.sp, weight = FontWeight.Bold)
                        if (!computerExecution && state.model.isBlank() && !state.loading) {
                            Row(
                                Modifier
                                    .floatingSurface()
                                    .clickable(role = Role.Button, onClick = onModelSettings)
                                    .heightIn(min = 44.dp)
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                EncoText(stringResource(R.string.model_settings), color = colors.accent, weight = FontWeight.SemiBold)
                                ControlIcon(ControlSymbol.NEXT, Modifier.size(14.dp), colors.accent)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = list,
                        reverseLayout = true,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                    ) {
                        if (showPending) {
                            item(key = "pendingReply") {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    if (active != null) {
                                        TaskProcess(
                                            process = ChatTaskProcess(active.taskId, active.message, active.history),
                                            live = active,
                                            onStop = onStopPhoneTask,
                                        )
                                    }
                                    if (state.reply.isNotEmpty()) {
                                        ChatBubble(state.reply, user = false)
                                    } else if (state.generating && active == null) {
                                        EncoText(stringResource(R.string.chat_waiting), color = colors.muted, size = 13.sp)
                                    }
                                }
                            }
                            item(key = "pendingUser") { ChatBubble(state.pending, user = true) }
                        }
                        items(
                            state.messages.indices
                                .reversed()
                                .toList(),
                            key = { it },
                        ) { index ->
                            val message = state.messages[index]
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                state.taskProcesses[index]?.let { TaskProcess(it) }
                                val preview = state.cardPreviews[index]
                                val editPreview = state.editPreviews[index]
                                if ((preview == null && editPreview == null) || !message.content.isNullOrBlank()) {
                                    ChatBubble(message.content.orEmpty(), user = message.role == "user")
                                }
                                if (editPreview != null) {
                                    CampusChatEditPreview(
                                        editPreview,
                                        canSave = board.canWrite && !busy,
                                        onUndo = { onUndoEditPreview(index) },
                                    )
                                }
                                for (id in state.queriedCardIds[index].orEmpty()) {
                                    val saved = savedCards[id] ?: continue
                                    key(id) {
                                        CampusCardView(
                                            saved,
                                            today,
                                            onToggleItem =
                                                if (board.canWrite &&
                                                    !busy
                                                ) {
                                                    ({ item -> onToggleSavedItem(saved, item) })
                                                } else {
                                                    null
                                                },
                                            onOpen = { onOpenCard(saved) },
                                            onToggleTask =
                                                if (board.canWrite && !busy && saved.content == null && saved.date != null) {
                                                    { onToggleSavedTask(saved) }
                                                } else {
                                                    null
                                                },
                                        )
                                    }
                                }
                                if (preview != null) {
                                    val saved = savedCards[preview.id]
                                    val onToggle: ((Int) -> Unit)? =
                                        when {
                                            board.busy -> null
                                            saved == null -> { item -> onTogglePreviewItem(index, item) }
                                            board.canWrite -> { item -> onToggleSavedItem(saved, item) }
                                            else -> null
                                        }
                                    CampusCardView(
                                        saved ?: preview,
                                        today,
                                        onToggleItem = onToggle,
                                        onOpen = { onOpenCard(saved ?: preview) },
                                    ) {
                                        ChatCardSave(
                                            saved = saved != null,
                                            enabled = board.canWrite,
                                            onSave = { onSaveCard(preview) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            state.chatNotice?.let { notice ->
                EncoText(stringResource(notice), Modifier.padding(bottom = 8.dp), size = 13.sp, color = colors.error)
            }
            // 电脑对话的提示：电脑离线、发送失败、连接中断等原因
            relayState?.notice?.let { notice ->
                EncoText(stringResource(notice), Modifier.padding(bottom = 8.dp), size = 13.sp, color = colors.error)
            }
            relayState?.syncNotice?.let { notice ->
                if (notice != relayState.notice) {
                    EncoText(stringResource(notice), Modifier.padding(bottom = 8.dp), size = 13.sp, color = colors.error)
                }
            }
            state.screenshot?.let { image ->
                Box(Modifier.padding(bottom = 8.dp)) {
                    ComposerPhoto(image, !busy, onRemoveScreenshot)
                }
            }
            if (task.running && (!task.inChat || active == null)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .floatingSurface()
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(6.dp).background(colors.accent, CircleShape))
                    EncoText(task.statusText(), size = 12.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            ChatComposer(
                draft = state.draft,
                screenshot = state.screenshot,
                generating = state.generating,
                taskRunning = task.running,
                // 电脑正在处理上一条消息时同样显示忙碌，避免点了发送没有反应
                phoneTurn = state.phoneTurn || (computerExecution && relayState?.busy == true),
                loading = state.loading,
                modelConfigured = state.model.isNotBlank(),
                computerExecution,
                executionAvailable,
                onEditDraft,
                onSend,
                onStop,
                onStopPhoneTask,
                onPhoneControl,
                onModelSettings,
                onChoosePhoto,
            )
        }

        // 抽屉从左侧滑入，遮罩同时淡入；关闭时反向播放。
        AnimatedVisibility(
            visible = drawer,
            enter = slideInHorizontally(Motion.appear<IntOffset>()) { -it } + fadeIn(Motion.appear<Float>()),
            exit = slideOutHorizontally(Motion.disappear<IntOffset>()) { -it } + fadeOut(Motion.disappear<Float>()),
        ) {
            ChatDrawer(
                state = state,
                title = title,
                busy = busy,
                computerSessions = computerSessions,
                openComputerSession = openComputerSession,
                onClose = { drawer = false },
                onNewChat = {
                    drawer = false
                    onNewChat()
                },
                onOpenChat = {
                    drawer = false
                    onOpenChat(it)
                },
                onOpenCampus = {
                    drawer = false
                    onOpenCampus()
                },
                onPhoneControl = {
                    drawer = false
                    onPhoneControl()
                },
                onOpenComputerSession = {
                    drawer = false
                    onOpenComputerSession(it)
                },
                onModelSettings = {
                    drawer = false
                    onModelSettings()
                },
            )
        }
    }
}

@Composable
private fun ChatCardSave(
    saved: Boolean,
    enabled: Boolean,
    onSave: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (saved) {
            EncoText(stringResource(R.string.campus_chat_saved), size = 12.sp, color = colors.positive)
        } else {
            Box(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.accentTint)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onSave)
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                EncoText(
                    stringResource(R.string.campus_chat_save),
                    size = 13.sp,
                    color = if (enabled) colors.accent else colors.muted,
                    weight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ChatDrawer(
    state: ChatState,
    title: String,
    busy: Boolean,
    computerSessions: List<RelaySession>,
    openComputerSession: String?,
    onClose: () -> Unit,
    onNewChat: () -> Unit,
    onOpenChat: (Long) -> Unit,
    onOpenComputerSession: (String?) -> Unit,
    onOpenCampus: () -> Unit,
    onPhoneControl: () -> Unit,
    onModelSettings: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelWidth = (maxWidth * .85f).coerceAtMost(340.dp)
        val closeLabel = stringResource(R.string.screen_control_close)
        Box(
            Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = .30f))
                .clickable(interactionSource = null, indication = null, onClick = onClose)
                .semantics { contentDescription = closeLabel },
        )
        Column(
            Modifier
                .widthIn(max = panelWidth)
                .fillMaxWidth()
                .fillMaxHeight()
                .clip(shape)
                .background(colors.panel)
                .safeDrawingPadding()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EncoText(
                    stringResource(R.string.app_name),
                    Modifier.weight(1f).padding(start = 8.dp),
                    size = 22.sp,
                    weight = FontWeight.Bold,
                )
                ChatIconButton(ControlSymbol.EDIT, R.string.chat_new, primary = true, enabled = !busy, onClick = onNewChat)
            }
            EncoText(
                stringResource(R.string.chat_sessions),
                Modifier.padding(start = 8.dp, top = 10.dp),
                color = colors.muted,
                size = 12.sp,
            )
            LazyColumn(Modifier.weight(1f)) {
                if (computerSessions.isNotEmpty()) {
                    item {
                        EncoText(
                            stringResource(R.string.relay_sessions),
                            Modifier.padding(start = 8.dp, top = 10.dp, bottom = 2.dp),
                            color = colors.muted,
                            size = 12.sp,
                        )
                    }
                    items(computerSessions, key = { "computer-${it.id}" }) { session ->
                        DrawerRow(
                            ControlSymbol.PHONE,
                            session.title.ifBlank { stringResource(R.string.chat_new) },
                            selected = session.id == openComputerSession,
                            enabled = !busy,
                            tag = R.string.chat_computer_conversation,
                            onClick = { onOpenComputerSession(session.id) },
                        )
                    }
                }
                if (state.messages.isNotEmpty() || state.pending.isNotEmpty()) {
                    item {
                        DrawerRow(
                            ControlSymbol.CHAT,
                            title,
                            selected = openComputerSession == null,
                            tag = R.string.chat_phone_conversation,
                            onClick = onClose,
                        )
                    }
                }
                items(state.otherChats, key = { it.id }) { chat ->
                    DrawerRow(
                        ControlSymbol.CHAT,
                        chat.title.ifBlank { stringResource(R.string.chat_new) },
                        enabled = !busy,
                        tag = R.string.chat_phone_conversation,
                        onClick = { onOpenChat(chat.id) },
                    )
                }
            }
            DrawerRow(ControlSymbol.HOME, stringResource(R.string.campus_title), onClick = onOpenCampus)
            DrawerRow(ControlSymbol.PHONE, stringResource(R.string.screen_control_title), onClick = onPhoneControl)
            DrawerRow(ControlSymbol.LAYERS, stringResource(R.string.model_settings), enabled = !busy, onClick = onModelSettings)
        }
    }
}

@Composable
private fun DrawerRow(
    symbol: ControlSymbol,
    title: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    /** 对话类型：手机对话或电脑对话。 */
    tag: Int? = null,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.accentTint else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ControlIcon(symbol, Modifier.size(17.dp), if (selected) colors.accent else colors.muted)
        EncoText(
            title,
            Modifier.weight(1f),
            color = if (enabled) colors.text else colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (tag != null) {
            EncoText(stringResource(tag), size = 10.sp, color = colors.muted, maxLines = 1)
        }
    }
}

@Composable
private fun TaskProcess(
    process: ChatTaskProcess,
    live: PhoneTaskStatus? = null,
    onStop: () -> Unit = {},
) {
    val colors = LocalEncoColors.current
    var overrideExpanded by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val expanded = overrideExpanded ?: (live?.running == true)
    val terminal =
        if (process.message == R.string.phone_task_finished) {
            stringResource(R.string.chat_task_complete)
        } else {
            stringResource(process.message)
        }
    val summary =
        when {
            live?.running == true -> stringResource(R.string.chat_task_running)
            process.phases.isNotEmpty() -> stringResource(R.string.chat_task_process, terminal, process.phases.size)
            else -> terminal
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = process.phases.isNotEmpty(), role = Role.Button) { overrideExpanded = !expanded }
                .heightIn(min = 42.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EncoLogo(Modifier.size(30.dp))
            EncoText(summary, Modifier.weight(1f), size = 13.sp, color = colors.muted)
            if (process.phases.isNotEmpty()) {
                ControlIcon(if (expanded) ControlSymbol.UP else ControlSymbol.DOWN, Modifier.size(16.dp), colors.muted)
            }
            if (live?.inChat == true && live.running) {
                ChatIconButton(ControlSymbol.STOP, R.string.phone_task_stop, floating = false, onClick = onStop)
            }
        }
        if (live?.inChat == true && live.running) VirtualTaskContents(live)
        if (live != null && live.redactedCount > 0) {
            EncoText(
                stringResource(R.string.privacy_redacted_notice, live.redactedCount),
                Modifier.padding(start = 38.dp, bottom = 4.dp),
                size = 12.sp,
                color = colors.muted,
            )
        }
        if (expanded) {
            val phases = if (live?.running == true) process.phases.takeLast(6) else process.phases
            for (phase in phases) {
                val (symbol, color) =
                    when (phase.phase) {
                        TaskPhase.PLANNING, TaskPhase.REPLANNING -> ControlSymbol.PLAN to colors.accent
                        TaskPhase.OPERATING -> ControlSymbol.PHONE to colors.muted
                        TaskPhase.REFLECTING -> ControlSymbol.CHECK to colors.positive
                    }
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.size(23.dp).background(color.copy(alpha = .10f), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        ControlIcon(symbol, Modifier.size(13.dp), color)
                    }
                    EncoText(phase.phaseText(), Modifier.weight(1f), size = 12.sp, color = colors.muted)
                }
            }
        }
    }
}

@Composable
private fun VirtualTaskContents(task: PhoneTaskStatus) {
    val screenshot = task.preview ?: return
    val colors = LocalEncoColors.current
    var showPreview by rememberSaveable(task.taskId) { mutableStateOf(false) }
    EncoText(
        stringResource(if (showPreview) R.string.phone_task_virtual_hide_preview else R.string.phone_task_virtual_preview),
        Modifier.clickable(role = Role.Button) { showPreview = !showPreview }.padding(vertical = 8.dp),
        color = colors.accent,
        size = 13.sp,
    )
    if (showPreview) {
        val bitmap by produceState<Bitmap?>(null, screenshot) {
            value = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(screenshot.bytes, 0, screenshot.bytes.size) }
        }
        bitmap?.let { PhoneTaskPreview(it) }
    }
}

/**
 * 对话底部的输入栏：手机上的普通对话和转交到电脑的对话共用，两边看起来一致。
 * 左侧的加号和相机、输入框、右侧的发送或停止按钮。
 */
@Composable
internal fun ChatComposer(
    draft: String,
    screenshot: Bitmap?,
    generating: Boolean,
    taskRunning: Boolean,
    phoneTurn: Boolean = false,
    loading: Boolean = false,
    modelConfigured: Boolean = true,
    computerExecution: Boolean,
    executionAvailable: Boolean,
    onEditDraft: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onStopPhoneTask: () -> Unit,
    onPhoneControl: () -> Unit,
    onModelSettings: () -> Unit = {},
    onChoosePhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalEncoColors.current
    val busy = taskRunning || generating || phoneTurn
    Row(
        modifier = modifier.fillMaxWidth().floatingSurface(RoundedCornerShape(30.dp)).padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        ChatIconButton(ControlSymbol.PLUS, R.string.screen_control_title, floating = false, onClick = onPhoneControl)
        ChatIconButton(ControlSymbol.CAPTURE, R.string.composer_photo_add, enabled = !busy, floating = false, onClick = onChoosePhoto)
        val hint =
            stringResource(
                when {
                    busy -> R.string.chat_working
                    screenshot != null -> R.string.composer_photo_hint
                    else -> R.string.chat_placeholder
                },
            )
        BasicTextField(
            value = draft,
            onValueChange = onEditDraft,
            modifier = Modifier.weight(1f).semantics { contentDescription = hint }.padding(vertical = 11.dp),
            enabled = !busy,
            maxLines = 5,
            textStyle = TextStyle(color = colors.text, fontSize = 15.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { input ->
                Box {
                    if (draft.isEmpty()) EncoText(hint, size = 15.sp, color = colors.muted)
                    input()
                }
            },
        )
        when {
            taskRunning -> {
                ChatIconButton(ControlSymbol.STOP, R.string.phone_task_stop, primary = true, floating = false, onClick = onStopPhoneTask)
            }

            generating -> {
                ChatIconButton(ControlSymbol.STOP, R.string.chat_stop, primary = true, floating = false, onClick = onStop)
            }

            else -> {
                ChatIconButton(
                    ControlSymbol.SEND,
                    R.string.chat_send,
                    primary = true,
                    floating = false,
                    enabled =
                        !busy &&
                            if (computerExecution) {
                                executionAvailable && draft.isNotBlank()
                            } else {
                                !loading && (draft.isNotBlank() || screenshot != null)
                            },
                    onClick = if (!computerExecution && !modelConfigured) onModelSettings else onSend,
                )
            }
        }
    }
}

/** 聊天页里显示的一条电脑对话：与转交页用同一个组件。 */
@Composable
private fun ComputerConversation(
    state: RelayState,
    onRespond: (RelayInteraction, kotlinx.serialization.json.JsonObject) -> Unit,
    onOlder: () -> Unit,
    onFile: RelayFileHandler,
) {
    RelayConversation(state = state, modifier = Modifier.fillMaxSize(), onRespond = onRespond, onFile = onFile, onOlder = onOlder)
}

@Composable
internal fun ChatPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .imePadding()
                    .widthIn(max = 700.dp)
                    .fillMaxSize()
                    .padding(horizontal = 13.dp, vertical = 10.dp),
            content = content,
        )
    }
}

/** 对话气泡：手机上的对话和转交到电脑的对话共用，两边看起来一致。 */
@Composable
internal fun ChatBubble(
    text: String,
    user: Boolean,
) {
    val colors = LocalEncoColors.current
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart) {
        val style =
            if (user) {
                Modifier
                    .widthIn(max = maxWidth * .80f)
                    .background(colors.accentTint, RoundedCornerShape(19.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            } else {
                Modifier.padding(horizontal = 3.dp)
            }
        SelectionContainer(style) {
            if (user) {
                EncoText(text, size = 15.sp)
            } else {
                // 电脑和模型的回复常带加粗、列表和代码，按 Markdown 渲染
                MarkdownText(text, color = colors.text)
            }
        }
    }
}

@Composable
internal fun ChatIconButton(
    symbol: ControlSymbol,
    label: Int,
    primary: Boolean = false,
    enabled: Boolean = true,
    floating: Boolean = !primary,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val description = stringResource(label)
    val interaction = remember { MutableInteractionSource() }
    val color =
        if (primary && enabled) {
            colors.onAccent
        } else if (enabled) {
            colors.text
        } else {
            colors.muted
        }
    val surface =
        when {
            floating -> Modifier.floatingSurface()
            primary && enabled -> Modifier.clip(CircleShape).background(colors.accent)
            else -> Modifier.clip(CircleShape).background(colors.inset)
        }
    Box(
        modifier =
            Modifier
                .size(44.dp)
                .then(surface)
                .pressScale(scale = .92f, enabled = enabled, interaction = interaction)
                .clickable(
                    interactionSource = interaction,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        ControlIcon(symbol, Modifier.size(20.dp), color)
    }
}
