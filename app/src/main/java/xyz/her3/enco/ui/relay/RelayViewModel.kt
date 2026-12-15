package xyz.her3.enco.ui.relay

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import xyz.her3.enco.R
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.llm.ChatMessage
import xyz.her3.enco.relay.ArchiveSync
import xyz.her3.enco.relay.RELAY_FILE_LIMIT
import xyz.her3.enco.relay.RelayBinding
import xyz.her3.enco.relay.RelayBindingStore
import xyz.her3.enco.relay.RelayClient
import xyz.her3.enco.relay.RelayEvent
import xyz.her3.enco.relay.RelayFile
import xyz.her3.enco.relay.RelayFileIntegrityException
import xyz.her3.enco.relay.RelayFileTooLargeException
import xyz.her3.enco.relay.RelayHttpException
import xyz.her3.enco.relay.RelayMessage
import xyz.her3.enco.relay.RelayOfflineException
import xyz.her3.enco.relay.RelayPairing
import xyz.her3.enco.relay.RelaySession
import xyz.her3.enco.relay.RelaySubmissionUnknownException
import xyz.her3.enco.relay.RelayTask
import xyz.her3.enco.relay.readRelayFile
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal data class RelayPairConfirmation(
    val qr: RelayPairing,
    val target: HttpUrl,
)

internal data class RelayAttachment(
    val uri: Uri,
    val name: String,
)

internal data class RelayInteraction(
    val taskId: String,
    val event: RelayEvent,
)

internal data class RelayDraft(
    val prompt: String = "",
    val attachments: List<RelayAttachment> = emptyList(),
)

internal data class RelayState(
    val loading: Boolean = true,
    val archiveProfile: String? = null,
    val archiveStatus: Int? = null,
    val campusEnabled: Boolean = false,
    val campusStatus: Int? = null,
    val device: String? = null,
    val pair: RelayPairConfirmation? = null,
    val online: Boolean? = null,
    val sessions: List<RelaySession> = emptyList(),
    val session: RelaySession? = null,
    val messages: List<RelayMessage> = emptyList(),
    val hasOlder: Boolean = false,
    val tasks: List<RelayTask> = emptyList(),
    val events: Map<String, List<RelayEvent>> = emptyMap(),
    val draft: RelayDraft = RelayDraft(),
    val screenshot: Bitmap? = null,
    val busy: Boolean = false,
    val notice: Int? = null,
    val syncNotice: Int? = null,
    val preview: RelayPreview? = null,
    val retryConfirmationRequired: Boolean = false,
) {
    val interactions: List<RelayInteraction> get() =
        tasks.filter(RelayTask::active).flatMap { task ->
            val taskEvents = events[task.id].orEmpty()
            val answered =
                taskEvents
                    .filter { it.type == "phone_response" }
                    .mapNotNull { (it.payload["request_event_id"] as? JsonPrimitive)?.longOrNull }
                    .toSet()
            taskEvents
                .filter { it.type in setOf("approval_request", "question_request") && it.id !in answered }
                .map { RelayInteraction(task.id, it) }
        }
}

internal class RelayViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val client = RelayClient()
    private val store = RelayBindingStore(application)
    private val resolver = application.contentResolver
    private val mutable = MutableStateFlow(RelayState())
    val state = mutable.asStateFlow()
    private var binding: RelayBinding? = null
    private val drafts = mutableMapOf<String?, RelayDraft>()
    private val uncertainDrafts = mutableSetOf<String?>()
    private var openedFromChat: Long? = null
    private var sourcePrompt = ""
    private var onTransferSubmitted: () -> Unit = {}
    private var sourceScreenshot: Bitmap? = null
    private var summarize: suspend (String) -> Pair<String, String> = { prompt ->
        encoJson.encodeToString(listOf(ChatMessage("user", prompt))) to "full"
    }
    private var syncedTerminalTasks = emptySet<String>()
    private var eventCursors = emptyMap<String, Long>()

    fun toggleCampus() =
        act {
            val target = binding ?: return@act
            withContext(Dispatchers.IO) { store.setCampus(target.credential.deviceId, !state.value.campusEnabled) }
        }

    fun setArchive(profile: String?) =
        act {
            val target = binding ?: return@act
            withContext(Dispatchers.IO) { store.setArchive(target.credential.deviceId, profile) }
        }

    init {
        viewModelScope.launch {
            store.archiveTarget.map { it.profile }.distinctUntilChanged().collect { value ->
                val profile =
                    try {
                        value?.let { withContext(Dispatchers.IO) { store.decodeProfile(it) } }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        ArchiveSync.status.value = R.string.archive_retry
                        ""
                    }
                mutable.update { it.copy(archiveProfile = profile) }
            }
        }
        viewModelScope.launch {
            ArchiveSync.status.collect { status -> mutable.update { it.copy(archiveStatus = status) } }
        }
        viewModelScope.launch {
            store.campusTarget.collect { (_, enabled) -> mutable.update { it.copy(campusEnabled = enabled == true) } }
        }
        viewModelScope.launch {
            xyz.her3.enco.relay.CampusSync.status
                .collect { status -> mutable.update { it.copy(campusStatus = status) } }
        }
        act {
            try {
                binding = store.load()
                mutable.update { it.copy(device = binding?.deviceName) }
            } finally {
                mutable.update { it.copy(loading = false) }
            }
        }
    }

    fun prepareTransfer(
        chatId: Long,
        prompt: String,
        screenshot: Bitmap?,
        summarize: suspend (String) -> Pair<String, String>,
        onSubmitted: () -> Unit,
    ) {
        if (state.value.busy && !state.value.loading) return
        val fromDifferentChat = openedFromChat != chatId
        if (fromDifferentChat) {
            drafts.remove(null)
            uncertainDrafts.remove(null)
        }
        if (fromDifferentChat || sourcePrompt != prompt) {
            drafts[null] = (drafts[null] ?: RelayDraft()).copy(prompt = prompt)
        }
        if (fromDifferentChat || sourceScreenshot !== screenshot) {
            mutable.update { it.copy(screenshot = screenshot) }
        }
        openedFromChat = chatId
        sourcePrompt = prompt
        sourceScreenshot = screenshot
        this.summarize = summarize
        onTransferSubmitted = onSubmitted
        // 对话留在聊天页里连续进行：已经停在一条电脑对话上时接着聊，不重新开一条。
        val current = state.value.session?.id
        if (current != null && state.value.draft.prompt != prompt) {
            mutable.update { it.copy(draft = it.draft.copy(prompt = prompt)) }
        }
    }

    fun open(session: RelaySession?) {
        val current = state.value
        if ((current.busy && !current.loading) || (session != null && current.session?.id == session.id)) return
        eventCursors = emptyMap()
        syncedTerminalTasks = emptySet()
        mutable.update {
            it.copy(
                session = session,
                messages = emptyList(),
                tasks = emptyList(),
                events = emptyMap(),
                hasOlder = false,
                draft = drafts[session?.id] ?: RelayDraft(),
                notice = null,
                retryConfirmationRequired = session?.id in uncertainDrafts,
            )
        }
    }

    fun scan(raw: String) =
        act {
            val qr =
                try {
                    client.parsePairing(raw)
                } catch (error: IllegalArgumentException) {
                    throw RelayUiException(R.string.relay_invalid_qr, error)
                }
            val target = client.resolvePairing(qr)
            mutable.update { it.copy(pair = RelayPairConfirmation(qr, target)) }
        }

    fun clearPairing() {
        if (!state.value.busy) mutable.update { it.copy(pair = null) }
    }

    fun confirmPair(phoneName: String) =
        act {
            val pair = state.value.pair ?: return@act
            val linked =
                try {
                    client.pair(pair.qr, pair.target, phoneName)
                } catch (error: RelayHttpException) {
                    if (error.status == 404) {
                        mutable.update { it.copy(pair = null) }
                        throw RelayUiException(R.string.relay_expired_qr, error)
                    }
                    throw error
                }
            store.save(linked)
            binding = linked
            mutable.update { it.copy(device = linked.deviceName, pair = null, syncNotice = null) }
        }

    fun unlink(wholeDevice: Boolean) =
        act {
            binding?.let {
                try {
                    client.unlink(it, wholeDevice)
                } catch (error: RelayHttpException) {
                    if (error.status !in setOf(401, 404)) throw error
                }
            }
            store.clear()
            pendingDownload = null
            binding = null
            val now = state.value
            drafts.keys.retainAll(setOf(null))
            uncertainDrafts.clear()
            eventCursors = emptyMap()
            mutable.value = RelayState(loading = false, draft = drafts[null] ?: RelayDraft(), screenshot = now.screenshot)
        }

    fun editPrompt(text: String) = editDraft { it.copy(prompt = text) }

    fun attach(uris: List<Uri>) =
        act {
            val additions =
                withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        val name =
                            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                                if (!it.moveToFirst()) return@use null
                                if (!it.isNull(1) && it.getLong(1) > RELAY_FILE_LIMIT) {
                                    throw RelayFileTooLargeException()
                                }
                                it.getString(0)
                            }
                        RelayAttachment(
                            uri,
                            name ?: uri.lastPathSegment
                                .orEmpty()
                                .substringAfterLast('/')
                                .ifBlank { "attachment" },
                        )
                    }
                }
            editDraft { it.copy(attachments = (it.attachments + additions).distinctBy(RelayAttachment::uri)) }
        }

    fun removeAttachment(uri: Uri) = editDraft { it.copy(attachments = it.attachments.filterNot { item -> item.uri == uri }) }

    fun removeScreenshot() {
        if (!state.value.busy) mutable.update { it.copy(screenshot = null) }
    }

    private fun editDraft(edit: (RelayDraft) -> RelayDraft) {
        mutable.update {
            val draft = edit(it.draft)
            drafts[it.session?.id] = draft
            it.copy(draft = draft)
        }
    }

    fun submit(retry: Boolean) =
        act {
            val target = binding ?: return@act
            val snapshot = state.value
            val id = snapshot.session?.id
            Log.d("enco.relay", "发送：当前会话=${id ?: "无（将新建会话）"}")
            val prompt = snapshot.draft.prompt.trim()
            if (prompt.isBlank() || (id in uncertainDrafts && !retry)) return@act
            if (!client.online(target)) {
                mutable.update { it.copy(online = false) }
                throw RelayOfflineException()
            }
            val title = prompt.lineSequence().first().take(100)
            val known = if (id == null) client.sessions(target).map { it.id }.toSet() else client.tasks(target, id).map { it.id }.toSet()
            val files =
                snapshot.draft.attachments
                    .map { item ->
                        val (type, bytes) =
                            withContext(Dispatchers.IO) {
                                val content = resolver.openInputStream(item.uri)?.readRelayFile() ?: throw IOException("无法读取附件")
                                (resolver.getType(item.uri) ?: "application/octet-stream") to content
                            }
                        client.upload(target, item.name, type, bytes).id
                    }.toMutableList()
            if (id == null && snapshot.screenshot != null) {
                val bytes =
                    withContext(Dispatchers.Default) {
                        val output = ByteArrayOutputStream()
                        check(snapshot.screenshot.compress(Bitmap.CompressFormat.PNG, 100, output))
                        output.toByteArray()
                    }
                files += client.upload(target, "screenshot.png", "image/png", bytes).id
            }
            val context = if (id == null) summarize(prompt) else null
            uncertainDrafts.add(id)
            try {
                val submission =
                    if (context != null) {
                        client.create(target, title, context.first, context.second, files)
                    } else {
                        client.continueSession(target, requireNotNull(id), prompt, files)
                    }
                val session = RelaySession(submission.sessionId, snapshot.session?.title ?: title, submission.status)
                finishSubmission(id, session)
            } catch (error: RelaySubmissionUnknownException) {
                // 服务端没有幂等键。先查服务端记录，再允许用户确认重发。
                val recovered =
                    try {
                        if (id == null) {
                            client.sessions(target).singleOrNull {
                                it.id !in known && it.lastMessage == context?.first?.take(200) && it.title == title
                            }
                        } else {
                            val task = client.tasks(target, id).singleOrNull { it.id !in known && it.prompt == prompt }
                            task?.let { requireNotNull(snapshot.session).copy(latestTaskStatus = it.status) }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (refreshError: Exception) {
                        error.addSuppressed(refreshError)
                        null
                    }
                if (recovered != null) finishSubmission(id, recovered) else throw error
            } catch (error: UnknownHostException) {
                uncertainDrafts.remove(id)
                throw error
            } catch (error: RelayHttpException) {
                uncertainDrafts.remove(id)
                if (error.status == 409 && error.detail == "Computer is offline") mutable.update { it.copy(online = false) }
                throw error
            } finally {
                mutable.update { it.copy(retryConfirmationRequired = it.session?.id in uncertainDrafts) }
            }
        }

    private fun finishSubmission(
        previousId: String?,
        session: RelaySession,
    ) {
        drafts.remove(previousId)
        uncertainDrafts.remove(previousId)
        // 每次发送成功都通知界面，让它清空输入框
        onTransferSubmitted()
        onTransferSubmitted = {}
        if (previousId == null) {
            eventCursors = emptyMap()
        }
        mutable.update {
            it.copy(session = session, draft = RelayDraft(), screenshot = if (previousId == null) null else it.screenshot)
        }
    }

    fun older() =
        act {
            val target = binding ?: return@act
            val before =
                state.value.messages
                    .firstOrNull()
                    ?.id ?: return@act
            val id = state.value.session?.id ?: return@act
            val page = client.messages(target, id, before = before)
            if (!matches(target, id)) return@act
            mutable.update {
                it.copy(messages = (page + it.messages).distinctBy(RelayMessage::id).sortedBy(RelayMessage::id), hasOlder = page.size == 30)
            }
        }

    fun respond(
        interaction: RelayInteraction,
        response: JsonObject,
    ) = act {
        val target = binding ?: return@act
        client.respond(target, interaction.taskId, interaction.event.id, response)
        mutable.update {
            val remaining = it.events[interaction.taskId].orEmpty().filterNot { event -> event.id == interaction.event.id }
            it.copy(events = it.events + (interaction.taskId to remaining))
        }
    }

    // 从系统选择器返回前网络可能已被系统暂停，先校验完整内容再创建文档。
    private var pendingDownload: Pair<RelayBinding, ByteArray>? = null

    fun download(
        file: RelayFile,
        action: RelayFileAction,
        open: (android.content.Intent) -> Unit,
        chooseDestination: (String) -> Unit,
    ) = act {
        val target = binding ?: return@act
        val bytes =
            try {
                client.download(target, file)
            } catch (error: RelayHttpException) {
                if (error.status == 410 && binding === target) {
                    mutable.update { current ->
                        current.copy(
                            messages =
                                current.messages.map { message ->
                                    message.copy(
                                        artifacts =
                                            message.artifacts.map {
                                                if (it["file_id"] == JsonPrimitive(file.id)) {
                                                    JsonObject(it + ("expired" to JsonPrimitive(true)))
                                                } else {
                                                    it
                                                }
                                            },
                                    )
                                },
                        )
                    }
                }
                throw error
            }
        if (binding !== target) return@act
        if (action == RelayFileAction.OPEN) {
            if (isRelayImage(file.name)) {
                val bitmap = withContext(Dispatchers.IO) { decodeRelayImage(bytes) }
                if (binding !== target) return@act
                if (bitmap != null) {
                    mutable.update { it.copy(preview = RelayPreview(file.name, bytes, bitmap)) }
                    return@act
                }
            }
            val chooser = withContext(Dispatchers.IO) { relayViewer(getApplication(), file.name, bytes) }
            if (binding === target) open(chooser)
            return@act
        }
        pendingDownload = target to bytes
        try {
            chooseDestination(file.name)
        } catch (error: Exception) {
            pendingDownload = null
            throw error
        }
    }

    fun dismissPreview() {
        mutable.update { it.copy(preview = null) }
    }

    fun openPreviewExternally(open: (android.content.Intent) -> Unit) =
        act {
            val preview = state.value.preview ?: return@act
            val chooser = withContext(Dispatchers.IO) { relayViewer(getApplication(), preview.name, preview.bytes) }
            if (state.value.preview === preview) open(chooser)
        }

    fun saveDownload(destination: Uri?) {
        val (target, bytes) = pendingDownload ?: return
        pendingDownload = null
        if (destination == null || binding !== target) return
        act {
            withContext(Dispatchers.IO) {
                val out = resolver.openOutputStream(destination, "wt") ?: throw IOException("无法写入文件")
                out.use { it.write(bytes) }
            }
            mutable.update { it.copy(notice = R.string.relay_saved_file) }
        }
    }

    suspend fun watch(sessionId: String?) {
        val target = binding ?: return
        while (true) {
            if (!state.value.busy && state.value.session?.id == sessionId) {
                try {
                    if (sessionId == null) {
                        val online = client.online(target)
                        val sessions = client.sessions(target)
                        if (!matches(target, sessionId)) continue
                        mutable.update { it.copy(online = online, sessions = sessions, syncNotice = null) }
                    } else {
                        syncConversation(target, sessionId)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (matches(target, sessionId)) mutable.update { it.copy(syncNotice = error.notice()) }
                    if (error is RelayHttpException && error.status == 401) return
                }
            }
            // 电脑正在处理时每秒拉取一次，回复的文字片段更连贯；其余情况间隔长一些
            val working = sessionId != null && state.value.tasks.any(RelayTask::active)
            delay(
                when {
                    sessionId == null -> 6_000
                    working -> 1_000
                    else -> 2_500
                },
            )
        }
    }

    private fun matches(
        target: RelayBinding,
        sessionId: String?,
    ) = binding === target && state.value.session?.id == sessionId

    private suspend fun syncConversation(
        target: RelayBinding,
        id: String,
    ) {
        val snapshot = state.value
        val session = if (snapshot.messages.isEmpty()) client.session(target, id) else null
        var after = snapshot.messages.lastOrNull()?.id
        var page: List<RelayMessage>
        var initialOlder: Boolean? = null
        val received = mutableListOf<RelayMessage>()
        do {
            page = client.messages(target, id, after = after)
            if (after == null) initialOlder = page.size == 20
            received += page
            after = page.lastOrNull()?.id ?: after
        } while (page.size == 50)
        val tasks = client.tasks(target, id)
        if (!matches(target, id)) return
        mutable.update {
            it.copy(
                session = session?.copy(latestTaskStatus = tasks.lastOrNull()?.status) ?: it.session,
                messages = (it.messages + received).distinctBy(RelayMessage::id).sortedBy(RelayMessage::id),
                hasOlder = initialOlder ?: it.hasOlder,
                tasks = tasks,
                syncNotice = null,
            )
        }
        for (task in tasks) {
            if (!task.active && task.id in syncedTerminalTasks) continue
            var cursor = eventCursors[task.id] ?: 0L
            do {
                val events = client.events(target, task.id, cursor)
                if (!matches(target, id)) return
                if (events.isNotEmpty()) {
                    cursor = events.last().id
                    eventCursors = eventCursors + (task.id to cursor)
                    val visible = events.filter { it.type in visibleEvents }
                    mutable.update {
                        val taskEvents = (it.events[task.id].orEmpty() + visible).distinctBy(RelayEvent::id)
                        it.copy(events = it.events + (task.id to taskEvents))
                    }
                }
            } while (events.size == 200)
            if (!task.active) syncedTerminalTasks = syncedTerminalTasks + task.id
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("enco.relay", "Relay 操作失败：${error.javaClass.simpleName}: ${error.message}", error)
                mutable.update { it.copy(notice = error.notice()) }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    private companion object {
        val visibleEvents =
            setOf(
                "approval_request",
                "question_request",
                "phone_response",
                "failed",
                "progress",
                "tool_call",
                "tool_result",
            )
    }
}

private class RelayUiException(
    val notice: Int,
    cause: Exception,
) : IOException(cause)

private fun Exception.notice(): Int =
    when (this) {
        is android.content.ActivityNotFoundException -> {
            R.string.relay_no_viewer
        }

        is RelayUiException -> {
            notice
        }

        is UnknownHostException -> {
            R.string.relay_dns_error
        }

        is SSLException -> {
            R.string.relay_tls_error
        }

        is RelayOfflineException -> {
            R.string.relay_offline
        }

        is RelayFileTooLargeException -> {
            R.string.relay_file_limit
        }

        is RelayFileIntegrityException -> {
            R.string.relay_bad_file
        }

        is RelaySubmissionUnknownException -> {
            R.string.relay_unknown_submission
        }

        is RelayHttpException -> {
            when {
                status == 401 -> R.string.relay_invalid_binding
                status == 403 || status == 404 -> R.string.relay_missing
                status == 409 && detail == "Computer is offline" -> R.string.relay_offline
                status == 409 && detail == "Device key has already been registered" -> R.string.relay_already_registered
                status == 409 -> R.string.relay_conflict
                status == 410 -> R.string.relay_expired_file
                status == 413 -> R.string.relay_file_limit
                status == 422 -> R.string.relay_invalid_request
                else -> R.string.relay_service_error
            }
        }

        else -> {
            R.string.relay_network_error
        }
    }
