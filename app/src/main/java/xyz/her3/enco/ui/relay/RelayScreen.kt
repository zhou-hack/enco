package xyz.her3.enco.ui.relay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.R
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.relay.RelayEvent
import xyz.her3.enco.relay.RelayFile
import xyz.her3.enco.relay.RelayMessage
import xyz.her3.enco.relay.RelayQuestion
import xyz.her3.enco.relay.RelayTask
import xyz.her3.enco.ui.ComposerPhoto
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatBubble
import xyz.her3.enco.ui.chat.ChatComposer
import xyz.her3.enco.ui.chat.ChatExecutionMenu
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.chat.ChatPage
import xyz.her3.enco.ui.motion.appearScale
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.MarkdownText

@Composable
internal fun RelayScreen(
    model: RelayViewModel,
    active: Boolean,
    onPhoneExecution: () -> Unit,
    onBack: () -> Unit,
    /** 为 true 时进入配对模式：即使已经绑定电脑，也直接打开扫码界面，用来重新连接电脑。 */
    pairingMode: Boolean = false,
) {
    val state by model.state.collectAsState()
    var revokeDevice by remember { mutableStateOf<Boolean?>(null) }
    var confirmRetry by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<RelayFile?>(null) }
    val context = LocalContext.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    var cameraNotice by rememberSaveable { mutableStateOf<Int?>(null) }
    val cameraPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            scanning = granted
            cameraNotice = if (granted) null else R.string.relay_camera_permission
        }
    val startScan = {
        cameraNotice = null
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            scanning = true
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }
    // 从设置页进来重新连接电脑：直接打开相机
    LaunchedEffect(pairingMode, active) {
        if (pairingMode && active) startScan()
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents(), model::attach)
    // 相机按钮：选一张图片作为附件，与手机上的普通对话一致
    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) model.attach(listOf(uri))
        }
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val file = pendingFile
            pendingFile = null
            if (file != null && uri != null) model.download(file, uri)
        }
    val session = state.session
    LaunchedEffect(active, state.device, session?.id) {
        if (active && state.device != null) model.watch(session?.id)
    }
    val back = {
        when {
            scanning -> scanning = false
            session != null -> model.open(null)
            else -> onBack()
        }
    }
    BackHandler { back() }
    val colors = LocalEncoColors.current
    ChatPage {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RelayAction(R.string.relay_back, enabled = session == null || !state.busy, onClick = back)
            EncoText(
                session?.title ?: stringResource(R.string.relay_open),
                Modifier.weight(1f).padding(start = 10.dp),
                20.sp,
                weight = FontWeight.Bold,
                maxLines = 2,
            )
            ChatExecutionMenu(computer = true, enabled = !state.busy || state.loading, onChangeExecution = onPhoneExecution)
        }
        if (state.loading || state.busy) EncoText(stringResource(R.string.relay_working), color = colors.muted)
        state.syncNotice?.takeIf { it != state.notice }?.let { EncoText(stringResource(it), color = colors.error) }
        state.notice?.let {
            EncoText(stringResource(it), color = if (it == R.string.relay_saved_file) colors.text else colors.error)
        }
        if ((state.device == null || pairingMode) && !state.loading) {
            if (scanning && state.pair == null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EncoText(stringResource(R.string.relay_scan_hint), color = colors.muted)
                    if (active && context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        RelayQrPreview(
                            onResult = { raw ->
                                scanning = false
                                model.scan(raw)
                            },
                            onCameraError = {
                                scanning = false
                                cameraNotice = R.string.relay_camera_unavailable
                            },
                        )
                    }
                    RelayAction(R.string.relay_cancel) { scanning = false }
                }
            } else {
                EncoText(stringResource(R.string.relay_pair_help), Modifier.padding(vertical = 12.dp))
                cameraNotice?.let { EncoText(stringResource(it), color = colors.error) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RelayAction(R.string.relay_scan, enabled = !state.busy, primary = true, onClick = startScan)
                    if (cameraNotice == R.string.relay_camera_permission) {
                        RelayAction(R.string.relay_camera_settings) {
                            val appUri = Uri.fromParts("package", context.packageName, null)
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
                        }
                    }
                }
                if (state.draft.prompt.isNotBlank()) EncoText(stringResource(R.string.relay_draft_kept), Modifier.padding(top = 12.dp))
            }
        } else if (state.device != null) {
            if (session == null) {
                EncoText(
                    stringResource(
                        R.string.relay_device_status,
                        state.device.orEmpty(),
                        stringResource(
                            when (state.online) {
                                true -> R.string.relay_online
                                false -> R.string.relay_offline_short
                                null -> R.string.relay_checking
                            },
                        ),
                    ),
                    Modifier.padding(vertical = 5.dp),
                )
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RelayAction(R.string.relay_unlink, !state.busy) { revokeDevice = false }
                            RelayAction(R.string.relay_revoke_device, !state.busy) { revokeDevice = true }
                        }
                    }
                    item { EncoText(stringResource(R.string.relay_sessions), weight = FontWeight.Bold) }
                    if (state.sessions.isEmpty()) item { EncoText(stringResource(R.string.relay_no_sessions), color = colors.muted) }
                    items(state.sessions, key = { it.id }) { item ->
                        RelayCard(Modifier.clickable(enabled = !state.busy, role = Role.Button) { model.open(item) }) {
                            EncoText(item.title, weight = FontWeight.Bold)
                            item.latestTaskStatus?.let { EncoText(stringResource(relayTaskStatus(it)), color = colors.accent) }
                            item.lastMessage?.let { EncoText(it, maxLines = 2, color = colors.muted) }
                        }
                    }
                }
            } else {
                // 消息和任务过程按发生的时间排成一条对话流，和手机上的普通对话一致。
                // 在 LazyColumn 之外计算：列表的内容 lambda 不是可组合作用域，不能调用 remember。
                val flow =
                    remember(state.messages, state.tasks) {
                        buildList {
                            state.messages.forEach { add(FlowItem.Message(it)) }
                            state.tasks.forEach { add(FlowItem.Task(it)) }
                        }.sortedWith(compareBy({ it.sortKey }, { it.order }))
                    }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(vertical = 13.dp),
                ) {
                    items(flow.asReversed(), key = { it.key }) { item ->
                        when (item) {
                            is FlowItem.Message -> {
                                ChatBubble(item.message.content, user = item.message.role == "user")
                            }

                            is FlowItem.Task -> {
                                // 电脑处理这条消息的过程：状态、进度和结果文件。
                                RelayTaskProcess(item.task, state.events[item.task.id].orEmpty(), state.busy) { file ->
                                    pendingFile = file
                                    save.launch(file.name)
                                }
                                // 电脑需要手机回答的提问和审批，紧跟着这个过程显示。
                                state.interactions.filter { it.taskId == item.task.id }.forEach { interaction ->
                                    RelayInteractionCard(interaction, state.busy) { model.respond(interaction, it) }
                                }
                            }
                        }
                    }
                    if (state.hasOlder) item { RelayAction(R.string.relay_older, !state.busy, onClick = model::older) }
                }
            }
            // 截图和附件显示在输入栏上方，与手机上的普通对话一致。
            state.screenshot?.let { image ->
                Box(Modifier.padding(bottom = 8.dp)) { ComposerPhoto(image, !state.busy, model::removeScreenshot) }
            }
            state.draft.attachments.forEach { attachment ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ControlIcon(ControlSymbol.PLAN, Modifier.size(18.dp), colors.muted)
                    EncoText(
                        attachment.name,
                        Modifier.weight(1f),
                        size = 13.sp,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ChatIconButton(ControlSymbol.CLOSE, R.string.relay_remove_attachment_button, enabled = !state.busy) {
                        model.removeAttachment(attachment.uri)
                    }
                }
            }
            ChatComposer(
                draft = state.draft.prompt,
                screenshot = state.screenshot,
                generating = false,
                taskRunning = state.busy,
                computerExecution = true,
                executionAvailable = true,
                onEditDraft = model::editPrompt,
                onSend = { if (state.retryConfirmationRequired) confirmRetry = true else model.submit(false) },
                onStop = {},
                onStopPhoneTask = {},
                onPhoneControl = { choose.launch("*/*") },
                onChoosePhoto = {
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
        }
    }
    state.pair?.let { pair ->
        RelayDialog(R.string.relay_confirm_pair, { model.clearPairing() }) {
            EncoText(stringResource(R.string.relay_pair_target, pair.qr.deviceName, pair.target.toString()))
            state.notice?.let { EncoText(stringResource(it), color = colors.error) }
            RelayAction(R.string.relay_confirm_pair, !state.busy, primary = true) {
                model.confirmPair(Build.MODEL.ifBlank { "Android" })
            }
            RelayAction(R.string.relay_cancel, !state.busy, onClick = model::clearPairing)
        }
    }
    revokeDevice?.let { all ->
        val label = if (all) R.string.relay_revoke_device else R.string.relay_unlink
        RelayDialog(label, { revokeDevice = null }) {
            EncoText(stringResource(if (all) R.string.relay_revoke_warning else R.string.relay_unlink_warning))
            RelayAction(label, primary = true) {
                revokeDevice = null
                model.unlink(all)
            }
            RelayAction(R.string.relay_cancel) { revokeDevice = null }
        }
    }
    if (confirmRetry) {
        RelayDialog(R.string.relay_retry, { confirmRetry = false }) {
            EncoText(stringResource(R.string.relay_retry_warning))
            RelayAction(R.string.relay_retry, primary = true) {
                confirmRetry = false
                model.submit(true)
            }
            RelayAction(R.string.relay_cancel) { confirmRetry = false }
        }
    }
}

@Composable
internal fun RelayTaskResult(
    task: RelayTask,
    events: List<RelayEvent>,
    busy: Boolean,
    onSave: (RelayFile) -> Unit,
) {
    if (task.status == "failed") {
        val reason = events.lastOrNull { it.type == "failed" }?.text("reason")
        val text =
            when (reason) {
                "computer_offline" -> stringResource(R.string.relay_failed_offline)
                "lease_expired" -> stringResource(R.string.relay_failed_lease)
                else -> task.result ?: reason ?: stringResource(R.string.relay_failed)
            }
        EncoText(text, color = LocalEncoColors.current.error)
    }
    RelayArtifacts(
        files = task.files.filter { it.direction == "output" }.map { RelayArtifact(it.name, it.size, true, it.expired) },
        edited = editedFiles(events),
        busy = busy,
        onSave = { index ->
            task.files
                .filter { it.direction == "output" }
                .getOrNull(index)
                ?.let(onSave)
        },
    )
}

@Composable
internal fun RelayInteractionCard(
    interaction: RelayInteraction,
    busy: Boolean,
    send: (kotlinx.serialization.json.JsonObject) -> Unit,
) {
    val event = interaction.event
    RelayCard {
        if (event.type == "approval_request") {
            EncoText(stringResource(R.string.relay_approval), weight = FontWeight.Bold)
            event.text("command")?.let { EncoText(stringResource(R.string.relay_command, it)) }
            event.text("cwd")?.let { EncoText(stringResource(R.string.relay_cwd, it)) }
            event.text("risk")?.let { EncoText(stringResource(R.string.relay_risk, it), color = LocalEncoColors.current.error) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelayAction(R.string.relay_reject, !busy) { send(buildJsonObject { put("approved", false) }) }
                RelayAction(R.string.relay_approve, !busy, primary = true) { send(buildJsonObject { put("approved", true) }) }
            }
        } else {
            EncoText(stringResource(R.string.relay_questions), weight = FontWeight.Bold)
            val questions =
                remember(event.id) {
                    runCatching {
                        encoJson.decodeFromJsonElement<List<RelayQuestion>>(
                            event.payload.getValue("questions"),
                        )
                    }.getOrNull().orEmpty()
                }
            val answers = remember(event.id) { mutableStateMapOf<String, JsonElement>() }
            questions.forEach { question ->
                EncoText(question.question, weight = FontWeight.SemiBold)
                RelayAnswer(question, answers[question.id], !busy) { value -> answers[question.id] = value }
            }
            val complete = questions.isNotEmpty() && questions.all { !it.required || answers[it.id] != null }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelayAction(R.string.relay_skip, !busy) { send(buildJsonObject { put("dismissed", true) }) }
                RelayAction(R.string.relay_answer, !busy && complete, primary = true) {
                    send(
                        buildJsonObject {
                            put(
                                "answers",
                                JsonArray(
                                    questions.map { question ->
                                        buildJsonObject {
                                            put("id", question.id)
                                            put("value", answers[question.id] ?: JsonNull)
                                        }
                                    },
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RelayAnswer(
    question: RelayQuestion,
    value: JsonElement?,
    enabled: Boolean,
    setValue: (JsonElement) -> Unit,
) {
    when (question.type) {
        "text" -> {
            RelayField(
                (value as? JsonPrimitive)?.contentOrNull.orEmpty(),
                { setValue(JsonPrimitive(it)) },
                R.string.relay_answer_hint,
                enabled,
            )
        }

        "boolean" -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelayAction(R.string.relay_yes, enabled, value == JsonPrimitive(true)) { setValue(JsonPrimitive(true)) }
                RelayAction(R.string.relay_no, enabled, value == JsonPrimitive(false)) { setValue(JsonPrimitive(false)) }
            }
        }

        "single", "multiple" -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                question.options.forEach { option ->
                    val label = JsonPrimitive(option.label)
                    val multiple = question.type == "multiple"
                    val current = (value as? JsonArray).orEmpty()
                    RelayAction(option.label, enabled, if (multiple) label in current else value == label) {
                        setValue(if (multiple) JsonArray(if (label in current) current - label else current + label) else label)
                    }
                }
            }
        }
    }
}

internal fun RelayEvent.text(key: String): String? = (payload[key] as? JsonPrimitive)?.contentOrNull

internal fun relayTaskStatus(status: String): Int =
    when (status) {
        "pending" -> R.string.relay_pending
        "claimed" -> R.string.relay_claimed
        "running" -> R.string.relay_running
        "completed" -> R.string.relay_completed
        "failed" -> R.string.relay_failed
        "cancelled" -> R.string.relay_cancelled
        else -> R.string.relay_checking
    }

@Composable
internal fun RelayCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.fillMaxWidth().background(LocalEncoColors.current.panel, RoundedCornerShape(13.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
internal fun RelayAction(
    label: Int,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) = RelayAction(stringResource(label), enabled, primary, onClick)

@Composable
internal fun RelayAction(
    label: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    EncoText(
        label,
        Modifier
            .heightIn(min = 42.dp)
            .background(if (primary && enabled) colors.accent else colors.inset, RoundedCornerShape(10.dp))
            .pressScale(enabled = enabled, interaction = interaction)
            .clickable(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ).padding(horizontal = 12.dp, vertical = 10.dp),
        color =
            if (!enabled) {
                colors.muted
            } else if (primary) {
                colors.onAccent
            } else {
                colors.text
            },
        weight = FontWeight.SemiBold,
        maxLines = 2,
    )
}

@Composable
private fun RelayField(
    value: String,
    edit: (String) -> Unit,
    hint: Int,
    enabled: Boolean,
) {
    val colors = LocalEncoColors.current
    BasicTextField(
        value,
        edit,
        modifier = Modifier.fillMaxWidth().background(colors.inset, RoundedCornerShape(10.dp)).padding(12.dp),
        enabled = enabled,
        textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
        cursorBrush = SolidColor(colors.accent),
        minLines = 2,
        maxLines = 4,
        decorationBox = { field ->
            androidx.compose.foundation.layout.Box {
                if (value.isEmpty()) EncoText(stringResource(hint), color = colors.muted)
                field()
            }
        },
    )
}

@Composable
private fun RelayDialog(
    title: Int,
    dismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = dismiss) {
        RelayCard(Modifier.appearScale().verticalScroll(rememberScrollState())) {
            EncoText(stringResource(title), size = 18.sp, weight = FontWeight.Bold)
            content()
        }
    }
}

/** 对话流中的一项：一条消息，或者电脑处理某条消息的过程。 */
internal sealed interface FlowItem {
    /** 排序用的时间；服务端按统一格式输出 UTC 时间，可以直接按文字比较。 */
    val sortKey: String

    /** 时间相同时的先后：消息排在同一时间创建的任务之前。 */
    val order: Int
    val key: String

    data class Message(
        val message: RelayMessage,
    ) : FlowItem {
        override val sortKey get() = message.createdAt ?: ""
        override val order get() = 0
        override val key get() = "message-${message.id}"
    }

    data class Task(
        val task: RelayTask,
    ) : FlowItem {
        override val sortKey get() = task.createdAt ?: ""
        override val order get() = 1
        override val key get() = "task-${task.id}"
    }
}

/** 电脑处理一条消息的过程：当前状态、进度、结果和可下载的文件。 */
@Composable
internal fun RelayTaskProcess(
    task: RelayTask,
    events: List<RelayEvent>,
    busy: Boolean,
    onSave: (RelayFile) -> Unit,
) {
    val colors = LocalEncoColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EncoText(
            stringResource(R.string.relay_task_status, stringResource(relayTaskStatus(task.status))),
            size = 13.sp,
            weight = FontWeight.SemiBold,
            color = if (task.status == "failed") colors.error else colors.muted,
        )
        // 随这条消息一起发给电脑的附件
        task.files.filter { it.direction == "input" }.forEach { file ->
            EncoText(stringResource(R.string.relay_input_file, file.name), size = 13.sp, color = colors.muted)
        }
        // 进行中的任务把电脑陆续发来的文字片段拼起来显示，回复随着生成逐步出现
        if (task.active) {
            val streamed = events.filter { it.type == "message_delta" }.mapNotNull { it.text("text") }.joinToString("")
            if (streamed.isNotBlank()) {
                MarkdownText(streamed, color = colors.text)
            }
        }
        // 进行中的任务显示最近的进度；已结束的任务只显示结果
        val progress = events.filter { it.type in setOf("progress", "tool_call", "tool_result") }
        if (task.active) {
            progress.takeLast(3).forEach { event ->
                val label =
                    when (event.type) {
                        "tool_call" -> R.string.relay_tool_call
                        "tool_result" -> R.string.relay_tool_result
                        else -> R.string.relay_progress
                    }
                val text = listOf("message", "text", "name", "result").firstNotNullOfOrNull(event::text)
                EncoText(listOfNotNull(stringResource(label), text).joinToString(" · "), size = 13.sp, color = colors.muted, maxLines = 2)
            }
        }
        RelayTaskResult(task, events, busy, onSave)
    }
}
