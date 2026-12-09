package xyz.her3.enco.ui.relay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import xyz.her3.enco.relay.RelayQuestion
import xyz.her3.enco.relay.RelayTask
import xyz.her3.enco.ui.chat.ChatExecutionMenu
import xyz.her3.enco.ui.chat.ChatPage
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun RelayScreen(
    model: RelayViewModel,
    active: Boolean,
    onPhoneExecution: () -> Unit,
    onBack: () -> Unit,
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
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents(), model::attach)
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
        if (state.device == null && !state.loading) {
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
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.interactions.asReversed(), key = { "interaction-${it.event.id}" }) { interaction ->
                        RelayInteractionCard(interaction, state.busy) { model.respond(interaction, it) }
                    }
                    item {
                        RelayTaskDetails(state.tasks, state.events, state.busy) { file ->
                            pendingFile = file
                            save.launch(file.name)
                        }
                    }
                    items(state.messages.asReversed(), key = { "message-${it.id}" }) { message ->
                        RelayCard {
                            EncoText(
                                stringResource(if (message.role == "user") R.string.relay_user else R.string.relay_assistant),
                                color = colors.muted,
                                weight = FontWeight.Bold,
                            )
                            EncoText(message.content)
                        }
                    }
                    if (state.hasOlder) item { RelayAction(R.string.relay_older, !state.busy, onClick = model::older) }
                }
            }
            RelayField(
                state.draft.prompt,
                model::editPrompt,
                if (session ==
                    null
                ) {
                    R.string.relay_first_prompt
                } else {
                    R.string.relay_next_prompt
                },
                enabled = !state.busy,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (session == null && state.screenshot != null) {
                    RelayAction(stringResource(R.string.relay_remove_screenshot), !state.busy, onClick = model::removeScreenshot)
                }
                state.draft.attachments.forEach { attachment ->
                    RelayAction(
                        stringResource(R.string.relay_remove_attachment, attachment.name),
                        !state.busy,
                    ) { model.removeAttachment(attachment.uri) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelayAction(R.string.relay_attach, !state.busy) { choose.launch("*/*") }
                RelayAction(
                    if (session == null) R.string.relay_open else R.string.relay_send,
                    !state.busy && state.draft.prompt.isNotBlank(),
                    primary = true,
                ) {
                    if (state.retryConfirmationRequired) confirmRetry = true else model.submit(false)
                }
            }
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
private fun RelayTaskDetails(
    tasks: List<RelayTask>,
    events: Map<String, List<RelayEvent>>,
    busy: Boolean,
    onSave: (RelayFile) -> Unit,
) {
    if (tasks.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    RelayCard {
        val lastTask = tasks.last()
        EncoText(stringResource(R.string.relay_task_status, stringResource(relayTaskStatus(lastTask.status))), weight = FontWeight.Bold)
        RelayTaskResult(lastTask, events[lastTask.id].orEmpty(), busy, onSave)
        RelayAction(if (expanded) R.string.relay_hide_tasks else R.string.relay_view_tasks) { expanded = !expanded }
        if (expanded) {
            tasks.asReversed().forEach { task ->
                EncoText(stringResource(relayTaskStatus(task.status)), weight = FontWeight.Bold)
                EncoText(task.prompt, maxLines = 4)
                events[task.id].orEmpty().filter { it.type in setOf("progress", "tool_call", "tool_result") }.takeLast(8).forEach { event ->
                    val label =
                        when (event.type) {
                            "tool_call" -> R.string.relay_tool_call
                            "tool_result" -> R.string.relay_tool_result
                            else -> R.string.relay_progress
                        }
                    val text = listOf("message", "text", "name", "result").firstNotNullOfOrNull(event::text)
                    EncoText(listOfNotNull(stringResource(label), text).joinToString(" · "), maxLines = 4)
                }
                if (task.id != lastTask.id) RelayTaskResult(task, events[task.id].orEmpty(), busy, onSave)
                task.files.filter { it.direction == "input" }.forEach { EncoText(stringResource(R.string.relay_input_file, it.name)) }
            }
        }
    }
}

@Composable
private fun RelayTaskResult(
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
    task.files.filter { it.direction == "output" }.forEach { file ->
        EncoText(stringResource(R.string.relay_file_info, file.name, file.size))
        RelayAction(if (file.expired) R.string.relay_expired_file else R.string.relay_download, !busy && !file.expired) { onSave(file) }
    }
}

@Composable
private fun RelayInteractionCard(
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

private fun RelayEvent.text(key: String): String? = (payload[key] as? JsonPrimitive)?.contentOrNull

private fun relayTaskStatus(status: String): Int =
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
private fun RelayCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.fillMaxWidth().background(LocalEncoColors.current.panel, RoundedCornerShape(13.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun RelayAction(
    label: Int,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) = RelayAction(stringResource(label), enabled, primary, onClick)

@Composable
private fun RelayAction(
    label: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    EncoText(
        label,
        Modifier
            .heightIn(min = 42.dp)
            .background(if (primary && enabled) colors.accent else colors.inset, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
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
        RelayCard(Modifier.verticalScroll(rememberScrollState())) {
            EncoText(stringResource(title), size = 18.sp, weight = FontWeight.Bold)
            content()
        }
    }
}
