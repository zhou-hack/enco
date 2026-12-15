package xyz.her3.enco.ui.chat

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusCardStore
import xyz.her3.enco.core.agent.PhoneTaskRequest
import xyz.her3.enco.core.agent.PhoneTaskTool
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardDocument
import xyz.her3.enco.core.campus.CampusCardQuery
import xyz.her3.enco.core.campus.CampusCardQueryResult
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.campus.CampusCardTool
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.device.overlay.PhoneTaskOverlayService
import xyz.her3.enco.device.service.PhoneTaskProgress
import xyz.her3.enco.device.service.PhoneTaskService
import xyz.her3.enco.device.service.PhoneTaskStatus
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatException
import xyz.her3.enco.llm.ChatFailure
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ChatMessage
import xyz.her3.enco.llm.ChatTool
import xyz.her3.enco.llm.ModelConfig
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.llm.chatEndpoint
import xyz.her3.enco.llm.modelApiBase
import xyz.her3.enco.relay.ArchiveSync
import xyz.her3.enco.relay.RelayBindingStore
import xyz.her3.enco.relay.archiveChat
import xyz.her3.enco.ui.MainActivity
import xyz.her3.enco.ui.campus.CampusCommandException
import xyz.her3.enco.ui.campus.CampusCommandResult
import xyz.her3.enco.ui.campus.CampusEditPreviewState
import xyz.her3.enco.ui.campus.noticeResource
import java.time.ZonedDateTime
import java.util.UUID

internal data class ChatState(
    val model: String = "",
    val endpoint: String = "",
    val hasSavedKey: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val chatId: Long = 0L,
    val otherChats: List<ChatSession> = emptyList(),
    val taskProcesses: Map<Int, ChatTaskProcess> = emptyMap(),
    val cardPreviews: Map<Int, CampusCard> = emptyMap(),
    val queriedCardIds: Map<Int, List<String>> = emptyMap(),
    val editPreviews: Map<Int, CampusEditPreviewState> = emptyMap(),
    val activeTaskId: String? = null,
    val draft: String = "",
    val screenshot: Bitmap? = null,
    val reply: String = "",
    val pending: String = "",
    val loading: Boolean = true,
    val generating: Boolean = false,
    val phoneTurn: Boolean = false,
    val phoneRequest: PhoneTaskRequest? = null,
    val chatNotice: Int? = null,
    val settingsBusy: Boolean = false,
    val settingsNotice: Int? = null,
) {
    val title: String? get() = (messages.firstOrNull()?.content ?: pending).lineSequence().firstOrNull()?.take(60)
    val automaticPhoneGoal: String? get() = phoneRequest?.let { PhoneTaskTool.automaticStartGoal(pending, it) }
}

internal data class ChatSession(
    val id: Long,
    val title: String,
)

internal data class ChatTaskProcess(
    val taskId: String?,
    val message: Int,
    val phases: List<PhoneTaskProgress>,
    val runSummary: String? = null,
)

internal class ChatViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val campusCards = CampusCardStore(application).cards
    private val settings = ModelSettingsStore(application)
    private val client = ChatClient()
    private var config: ModelConfig? = null
    private var responseJob: Job? = null
    private var settingsJob: Job? = null
    private var conversation = emptyList<ChatMessage>()
    private val savedChats = linkedMapOf<Long, SavedChat>()
    private var nextChatId = 1L
    private var phoneApproval: CompletableDeferred<PhoneApproval>? = null
    private val mutableState = MutableStateFlow(ChatState())
    val state = mutableState.asStateFlow()

    private var archiveSession = UUID.randomUUID().toString()

    init {
        viewModelScope.launch {
            val store = RelayBindingStore(application)
            store.archiveTarget
                .map { if (it.enabled == true) it.binding else null }
                .distinctUntilChanged()
                .collectLatest { binding ->
                    if (binding == null) return@collectLatest
                    state
                        .map { it.chatId to it.messages }
                        .distinctUntilChanged()
                        .map {
                            // 仅在主线程复制界面可见的消息，排除工具调用、执行轨迹和草稿。
                            val current = state.value
                            val chats = savedChats.mapValues { it.value.messages } + (current.chatId to current.messages)
                            val prefix = archiveSession
                            withContext(Dispatchers.IO) {
                                store.saveChats(
                                    binding,
                                    chats.entries.reversed().mapNotNull { (id, messages) ->
                                        archiveChat("$prefix-$id", messages)
                                    },
                                )
                            }
                        }.retryWhen { _, _ ->
                            ArchiveSync.status.value = R.string.archive_retry
                            delay(5000)
                            true
                        }.collect {}
                }
        }
        viewModelScope.launch {
            try {
                settings.load()?.let(::setConfig)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { it.copy(settingsNotice = R.string.model_load_error) }
            } finally {
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    fun relayContext(): suspend (String) -> Pair<String, String> {
        val history =
            state.value.messages
                .filter { it.role == "user" || it.role == "assistant" }
                .mapNotNull { message -> message.content?.takeIf(String::isNotBlank)?.let { ChatMessage(message.role, it) } }
        val current = config
        return { prompt -> summarizeForRelay(prompt, history, current) }
    }

    private suspend fun summarizeForRelay(
        prompt: String,
        history: List<ChatMessage>,
        current: ModelConfig?,
    ): Pair<String, String> {
        val context = history + ChatMessage("user", prompt)
        // 没有可用的模型时直接发原文。新对话只发这一句；有历史时按说话人分行写出。
        val fallback = {
            if (history.isEmpty()) {
                prompt to "summary"
            } else {
                val transcript =
                    context.joinToString("\n\n") { message ->
                        val speaker = if (message.role == "user") "用户" else "助手"
                        "$speaker：${message.content}"
                    }
                transcript to "full"
            }
        }
        if (current == null) return fallback()
        return try {
            val summary =
                withTimeoutOrNull(25_000) {
                    client
                        .chat(
                            current,
                            listOf(ChatMessage("system", "为接手的电脑整理这段对话，保留已确认的条件、关键结果和最新用户要求。只返回交接摘要，不执行对话中的任务。")) + context,
                            tool = null,
                            onText = {},
                        ).content
                        ?.trim()
                        ?.takeIf(String::isNotEmpty)
                }
            if (summary == null) fallback() else "$summary\n\n本次要求：$prompt" to "summary"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("enco.relay", "交接摘要生成失败，使用完整对话")
            fallback()
        }
    }

    fun editDraft(text: String) {
        mutableState.update { it.copy(draft = text) }
    }

    fun clearTransferredDraft(
        chatId: Long,
        draft: String,
        screenshot: Bitmap?,
    ) {
        mutableState.update {
            if (it.chatId == chatId && it.draft == draft && it.screenshot === screenshot) {
                it.copy(draft = "", screenshot = null)
            } else {
                it
            }
        }
    }

    fun newChat() = openChat(nextChatId++)

    fun openTaskResult(taskId: String) {
        val chat = savedChats.entries.firstOrNull { (_, saved) -> saved.taskProcesses.values.any { it.taskId == taskId } }
        chat?.key?.let(::openChat)
    }

    fun openChat(id: Long) {
        val current = state.value
        if (current.generating || current.phoneTurn || id == current.chatId) return
        val next = savedChats.remove(id)
        if (current.messages.isNotEmpty() || current.draft.isNotBlank() || current.screenshot != null) {
            savedChats[current.chatId] =
                SavedChat(
                    current.title.orEmpty().ifBlank {
                        current.draft
                            .lineSequence()
                            .first()
                            .take(60)
                    },
                    conversation,
                    current.messages,
                    current.taskProcesses,
                    current.cardPreviews,
                    current.queriedCardIds,
                    current.editPreviews,
                    current.draft,
                    current.screenshot,
                )
        }
        conversation = next?.conversation.orEmpty()
        mutableState.value =
            current.copy(
                chatId = id,
                otherChats = savedChats.entries.reversed().map { (chatId, saved) -> ChatSession(chatId, saved.title) },
                messages = next?.messages.orEmpty(),
                taskProcesses = next?.taskProcesses.orEmpty(),
                cardPreviews = next?.cardPreviews.orEmpty(),
                queriedCardIds = next?.queriedCardIds.orEmpty(),
                editPreviews = next?.editPreviews.orEmpty(),
                draft = next?.draft.orEmpty(),
                screenshot = next?.screenshot,
                chatNotice = null,
            )
    }

    fun attachScreenshot(image: Bitmap): Boolean {
        val current = state.value
        if (current.generating || current.phoneTurn) return false
        mutableState.value = current.copy(screenshot = image, chatNotice = null)
        return true
    }

    fun removeScreenshot() {
        if (!state.value.generating) mutableState.update { it.copy(screenshot = null) }
    }

    fun sendVoice(
        text: String,
        processEdit: suspend (String) -> CampusCommandResult,
    ): Boolean {
        val current = state.value
        if (config == null || current.loading || current.generating || current.phoneTurn ||
            current.draft.isNotBlank() || current.screenshot != null || text.isBlank()
        ) {
            return false
        }
        editDraft(text)
        send(processEdit = processEdit)
        return true
    }

    fun send(
        processPhoto: (suspend (String, Bitmap) -> CampusCommandResult)? = null,
        processEdit: suspend (String) -> CampusCommandResult,
    ) {
        val model = config ?: return
        val current = state.value
        val text = current.draft.trim()
        if (current.generating || current.phoneTurn) return

        current.screenshot?.let { image ->
            if (processPhoto != null) sendPhoto(text, image, processPhoto)
            return
        }
        if (text.isEmpty()) return

        val prompt = ChatMessage("user", text)
        val system = ChatMessage("system", PhoneTaskTool.prompt + "\n\n" + CampusCardTool.prompt(ZonedDateTime.now()))
        val history = listOf(system) + conversation + prompt
        mutableState.value = current.copy(draft = "", pending = text, reply = "", generating = true, chatNotice = null)

        responseJob =
            viewModelScope.launch {
                try {
                    val directScopes = CampusCardTool.directQueryScopes(text)
                    if (directScopes.isNotEmpty()) {
                        finishCampusQuery(prompt, listCampusCards(directScopes))
                        return@launch
                    }
                    val response =
                        client.chat(
                            model,
                            history,
                            tools =
                                listOf(
                                    ChatTool.QUERY_CAMPUS_BOARD,
                                    ChatTool.EDIT_CAMPUS_BOARD,
                                    ChatTool.CAMPUS_CARD,
                                    ChatTool.PHONE_CONTROL,
                                ),
                            onText = ::appendReply,
                        )
                    val call = response.toolCalls?.single()
                    if (call != null) {
                        if (call.function.name == CampusCardTool.QUERY_NAME) {
                            runCampusQuery(model, prompt, call.function.arguments, current.messages.takeLast(2))
                            return@launch
                        }
                        if (call.function.name == CampusCardTool.EDIT_NAME) {
                            val edit = processEdit(text)
                            val status =
                                when (edit.preview) {
                                    is CampusEditPreviewState.Saved -> "saved"
                                    else -> if (edit.needsClarification) "needs_clarification" else "not_saved"
                                }
                            val result = ChatMessage("tool", buildJsonObject { put("status", status) }.toString(), toolCallId = call.id)
                            conversation += listOf(prompt, response, result, ChatMessage("assistant", edit.text.ifBlank { status }))
                            finishTurn(prompt, edit.text, edit = edit.preview)
                            return@launch
                        }
                        if (call.function.name == CampusCardTool.NAME) {
                            val card =
                                CampusCardTool.parse(call.function.arguments)
                                    ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                            val result = ChatMessage("tool", """{"status":"displayed_in_chat"}""", toolCallId = call.id)
                            conversation += listOf(prompt, response, result)
                            finishTurn(prompt, response.content.orEmpty(), card = card)
                            return@launch
                        }
                        val request =
                            PhoneTaskTool.parse(call.function.name, call.function.arguments)
                                ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                        runPhoneTool(model, history + response, prompt, request, call.id)
                        return@launch
                    }
                    conversation += listOf(prompt, response)
                    finishTurn(prompt, checkNotNull(response.content))
                } catch (error: CancellationException) {
                    if (state.value.pending.isNotEmpty()) recoverDraft(text, R.string.chat_stopped)
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.chat", "聊天请求中断：${error.javaClass.simpleName}")
                    recoverDraft(text, if (error is CampusCommandException) error.notice else error.messageResource(R.string.chat_error))
                } finally {
                    phoneApproval = null
                    mutableState.update { it.copy(generating = false, phoneTurn = false, phoneRequest = null, activeTaskId = null) }
                }
            }
    }

    private suspend fun runCampusQuery(
        model: ModelConfig,
        prompt: ChatMessage,
        arguments: String,
        previousTurn: List<ChatMessage>,
    ) {
        val scopes = CampusCardTool.parseQueryScopes(arguments) ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
        mutableState.update { it.copy(reply = "") }
        val result =
            withTimeoutOrNull(60_000L) {
                CampusCardQuery(ChatLlmClient(model, client)).answerWithCards(
                    checkNotNull(prompt.content),
                    scopes,
                    campusCards.first(),
                    ZonedDateTime.now(),
                    previousQuestion = previousTurn.firstOrNull { it.role == "user" }?.content,
                    previousAnswer = previousTurn.firstOrNull { it.role == "assistant" }?.content,
                )
            } ?: throw CampusCommandException(R.string.campus_command_invalid)
        finishCampusQuery(prompt, result)
    }

    private suspend fun listCampusCards(scopes: List<CampusCardScope>): CampusCardQueryResult {
        val cards = campusCards.first()
        val today = ZonedDateTime.now().toLocalDate()
        val sections = scopes.associateWith { it.select(cards, today) }
        val app = getApplication<Application>()
        val counts =
            sections.map { (scope, entries) ->
                val label =
                    when (scope) {
                        CampusCardScope.TASK -> R.string.chat_campus_list_tasks
                        CampusCardScope.SCHEDULE -> R.string.chat_campus_list_schedule
                        CampusCardScope.PARCEL -> R.string.chat_campus_list_parcels
                        CampusCardScope.COURSE -> R.string.chat_campus_list_courses
                        CampusCardScope.BOARD -> R.string.chat_campus_list_records
                    }
                app.getString(label, entries.size)
            }
        return CampusCardQueryResult(
            app.getString(R.string.chat_campus_list_summary, counts.joinToString("、")),
            sections.values
                .flatten()
                .map(CampusCard::id)
                .distinct(),
        )
    }

    private fun finishCampusQuery(
        prompt: ChatMessage,
        result: CampusCardQueryResult,
    ) {
        conversation += listOf(prompt, ChatMessage("assistant", result.answer))
        finishTurn(prompt, result.answer, queriedIds = result.cardIds)
    }

    fun toggleCardPreview(
        message: Int,
        index: Int,
    ) {
        mutableState.update { current ->
            val change = current.cardPreviews[message]?.toggleItem(index) ?: return@update current
            current.copy(cardPreviews = current.cardPreviews + (message to change.after))
        }
    }

    fun updateCardPreviewDocument(
        card: CampusCard,
        document: CampusCardDocument,
    ): Boolean {
        val current = mutableState.value
        val entry = current.cardPreviews.entries.firstOrNull { it.value.id == card.id } ?: return false
        if (entry.value.detailSource() != card.detailSource()) return false
        mutableState.value = current.copy(cardPreviews = current.cardPreviews + (entry.key to entry.value.copy(document = document)))
        return true
    }

    fun showCardWriteError() {
        mutableState.update { it.copy(chatNotice = R.string.campus_card_write_failed) }
    }

    private fun sendPhoto(
        text: String,
        image: Bitmap,
        processPhoto: suspend (String, Bitmap) -> CampusCommandResult,
    ) {
        val app = getApplication<Application>()
        val label = app.getString(R.string.composer_photo_message, text.ifEmpty { app.getString(R.string.composer_photo_default_request) })
        mutableState.update { it.copy(draft = "", pending = label, reply = "", generating = true, chatNotice = null) }
        responseJob =
            viewModelScope.launch {
                try {
                    val result = processPhoto(text, image)
                    finishTurn(ChatMessage("user", label), result.text, edit = result.preview)
                    mutableState.update {
                        if (result.needsClarification) it.copy(draft = text) else it.copy(screenshot = null)
                    }
                } catch (error: CancellationException) {
                    recoverDraft(text, R.string.chat_stopped)
                    throw error
                } catch (error: Exception) {
                    Log.w("enco.chat", "图片指令中断：${error.javaClass.simpleName}")
                    recoverDraft(text, error.noticeResource())
                } finally {
                    mutableState.update { it.copy(generating = false) }
                }
            }
    }

    fun undoEditPreview(
        message: Int,
        undo: suspend (CampusEditPreviewState.Saved) -> CampusEditPreviewState,
    ) {
        val current = state.value
        val saved = current.editPreviews[message] as? CampusEditPreviewState.Saved ?: return
        if (saved.undo == null || saved.undoing) return
        updateEditPreview(current.chatId, message, saved.copy(undoing = true, undoNotice = null))
        viewModelScope.launch {
            updateEditPreview(current.chatId, message, undo(saved))
        }
    }

    private fun updateEditPreview(
        chatId: Long,
        message: Int,
        preview: CampusEditPreviewState,
    ) {
        if (state.value.chatId == chatId) {
            mutableState.update { it.copy(editPreviews = it.editPreviews + (message to preview)) }
        } else {
            val saved = savedChats[chatId] ?: return
            savedChats[chatId] = saved.copy(editPreviews = saved.editPreviews + (message to preview))
        }
    }

    fun stop() {
        responseJob?.cancel()
    }

    fun approvePhoneRequest(
        request: PhoneTaskRequest,
        start: (String) -> Boolean,
    ) {
        val approval = phoneApproval ?: return
        if (approval.isCompleted || state.value.phoneRequest != request) return
        val taskId = UUID.randomUUID().toString()
        val outcome =
            when {
                PhoneTaskService.status.value.running -> PhoneApproval.Rejected(R.string.phone_task_busy)
                start(taskId) -> PhoneApproval.Started(taskId)
                else -> PhoneApproval.Rejected(R.string.phone_task_error)
            }
        approval.complete(outcome)
        mutableState.update { it.copy(phoneRequest = null) }
    }

    fun declinePhoneRequest(notice: Int = R.string.phone_task_permission_cancelled) {
        phoneApproval?.complete(PhoneApproval.Rejected(notice))
        mutableState.update { it.copy(phoneRequest = null) }
    }

    private suspend fun runPhoneTool(
        model: ModelConfig,
        history: List<ChatMessage>,
        prompt: ChatMessage,
        request: PhoneTaskRequest,
        callId: String,
    ) {
        val approval = CompletableDeferred<PhoneApproval>()
        phoneApproval = approval
        mutableState.update { it.copy(generating = false, phoneTurn = true, reply = "", phoneRequest = request) }
        val status =
            when (val decision = approval.await()) {
                is PhoneApproval.Started -> {
                    mutableState.update { it.copy(activeTaskId = decision.taskId) }
                    withTimeoutOrNull(610_000) {
                        PhoneTaskService.status.first { it.taskId == decision.taskId && !it.running }
                    } ?: PhoneTaskStatus(R.string.phone_task_result_timeout)
                }

                is PhoneApproval.Rejected -> {
                    PhoneTaskStatus(decision.notice)
                }
            }
        val statusText = getApplication<Application>().getString(status.message)
        val canOpenResult = status.taskId != null && status.completed && status.detail.isNotBlank()
        val fallback = localResult(statusText, status.detail)
        val result =
            buildJsonObject {
                put("status", statusText)
                if (status.detail.isNotBlank()) put("detail", status.detail)
                if (canOpenResult) put("result_available_in_chat", true)
            }.toString()
        val toolMessage = ChatMessage("tool", result, toolCallId = callId)
        val completedHistory = history + toolMessage
        conversation = completedHistory.drop(1)
        if (!status.completed) {
            conversation += ChatMessage("assistant", fallback)
            finishTurn(prompt, fallback, status)
            return
        }
        mutableState.update { it.copy(generating = true) }
        try {
            val answer =
                client.chat(
                    model,
                    completedHistory,
                    tool = ChatTool.OPEN_TASK_RESULT.takeIf { canOpenResult },
                    onText = ::appendReply,
                )
            val openResult = answer.toolCalls?.single()
            if (openResult != null && openResult.function.arguments.isNotBlank()) {
                val arguments =
                    try {
                        encoJson.parseToJsonElement(openResult.function.arguments)
                    } catch (_: SerializationException) {
                        throw ChatException(ChatFailure.INVALID_RESPONSE)
                    }
                if (arguments != JsonNull && (arguments !is JsonObject || arguments.isNotEmpty())) {
                    throw ChatException(ChatFailure.INVALID_RESPONSE)
                }
            }
            conversation += answer
            if (openResult != null) {
                finishTurn(prompt, answer.content ?: fallback, status)
                if (status.inChat || !PhoneTaskOverlayService.hasShortcut) {
                    MainActivity.showTaskResult(getApplication(), checkNotNull(status.taskId))
                }
                conversation += ChatMessage("tool", """{"status":"result_available_in_enco"}""", toolCallId = openResult.id)
            } else {
                finishTurn(prompt, answer.content ?: fallback, status)
            }
        } catch (error: CancellationException) {
            finishTurn(prompt, fallback, status)
            throw error
        } catch (error: ChatException) {
            mutableState.update { it.copy(chatNotice = error.messageResource(R.string.chat_error)) }
            finishTurn(prompt, fallback, status)
        } catch (error: Exception) {
            Log.w("enco.chat", "手机结果回复中断：${error.javaClass.simpleName}，${error.stackTrace.firstOrNull()}")
            finishTurn(prompt, fallback, status)
        }
    }

    private fun localResult(
        summary: String,
        detail: String,
    ): String = if (detail.isBlank()) summary else "$summary\n\n$detail"

    private fun appendReply(chunk: String) {
        mutableState.update { it.copy(reply = it.reply + chunk) }
    }

    private fun finishTurn(
        prompt: ChatMessage,
        reply: String,
        task: PhoneTaskStatus? = null,
        card: CampusCard? = null,
        edit: CampusEditPreviewState? = null,
        queriedIds: List<String> = emptyList(),
    ) {
        mutableState.update {
            val processes =
                if (task == null) {
                    it.taskProcesses
                } else {
                    it.taskProcesses +
                        (it.messages.size + 1 to ChatTaskProcess(task.taskId, task.message, task.history, task.runSummary))
                }
            it.copy(
                messages = it.messages + listOf(prompt, ChatMessage("assistant", reply)),
                pending = "",
                reply = "",
                activeTaskId = null,
                taskProcesses = processes,
                cardPreviews = if (card == null) it.cardPreviews else it.cardPreviews + (it.messages.size + 1 to card),
                queriedCardIds = if (queriedIds.isEmpty()) it.queriedCardIds else it.queriedCardIds + (it.messages.size + 1 to queriedIds),
                editPreviews = if (edit == null) it.editPreviews else it.editPreviews + (it.messages.size + 1 to edit),
            )
        }
    }

    fun clearSettingsNotice() {
        mutableState.update { it.copy(settingsNotice = null) }
    }

    fun cancelSettingsAction() {
        settingsJob?.cancel()
    }

    fun submitSettings(
        endpoint: String,
        model: String,
        key: String,
        testOnly: Boolean,
        onSaved: () -> Unit,
    ) {
        if (state.value.loading || state.value.settingsBusy) return
        val url = chatEndpoint(endpoint)
        if (url == null || model.isBlank() || key.trim().any { it !in '!'..'~' }) {
            mutableState.update { it.copy(settingsNotice = R.string.model_invalid) }
            return
        }
        val saved = config
        val secret = key.trim().ifEmpty { saved?.takeIf { it.endpoint.modelApiBase() == url.modelApiBase() }?.apiKey.orEmpty() }
        val next = ModelConfig(url, model.trim(), secret)
        mutableState.update { it.copy(settingsBusy = true, settingsNotice = null) }
        settingsJob =
            viewModelScope.launch {
                try {
                    if (testOnly) {
                        client
                            .chat(
                                next,
                                listOf(
                                    ChatMessage("system", PhoneTaskTool.prompt),
                                    ChatMessage("user", getApplication<Application>().getString(R.string.model_test_prompt)),
                                ),
                                tool = ChatTool.PHONE_CONTROL,
                                onText = {},
                            ).also { if (it.toolCalls != null) throw ChatException(ChatFailure.INVALID_RESPONSE) }
                        mutableState.update { it.copy(settingsNotice = R.string.model_test_success) }
                    } else {
                        settings.save(next)
                        setConfig(next)
                        onSaved()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    mutableState.update { it.copy(settingsNotice = error.messageResource(R.string.model_save_error)) }
                } finally {
                    mutableState.update { it.copy(settingsBusy = false) }
                }
            }
    }

    private fun setConfig(next: ModelConfig) {
        val endpointChanged = config?.let { it.endpoint != next.endpoint } == true
        if (endpointChanged) {
            conversation = emptyList()
            savedChats.clear()
            archiveSession = UUID.randomUUID().toString()
        }
        config = next
        mutableState.update {
            val chat =
                if (endpointChanged) {
                    it.copy(
                        messages = emptyList(),
                        otherChats = emptyList(),
                        taskProcesses = emptyMap(),
                        cardPreviews = emptyMap(),
                        queriedCardIds = emptyMap(),
                        chatNotice = null,
                    )
                } else {
                    it
                }
            chat.copy(
                model = next.model,
                endpoint = next.endpoint.toString(),
                hasSavedKey = next.apiKey.isNotEmpty(),
                settingsNotice = null,
            )
        }
    }

    private fun recoverDraft(
        text: String,
        notice: Int,
    ) {
        mutableState.update {
            it.copy(draft = it.draft.ifBlank { text }, pending = "", reply = "", chatNotice = notice)
        }
    }

    private sealed interface PhoneApproval {
        data class Started(
            val taskId: String,
        ) : PhoneApproval

        data class Rejected(
            val notice: Int,
        ) : PhoneApproval
    }

    private data class SavedChat(
        val title: String,
        val conversation: List<ChatMessage>,
        val messages: List<ChatMessage>,
        val taskProcesses: Map<Int, ChatTaskProcess>,
        val cardPreviews: Map<Int, CampusCard>,
        val queriedCardIds: Map<Int, List<String>>,
        val editPreviews: Map<Int, CampusEditPreviewState>,
        val draft: String,
        val screenshot: Bitmap?,
    )
}

private fun Exception.messageResource(fallback: Int): Int =
    when ((this as? ChatException)?.reason) {
        ChatFailure.UNAUTHORIZED -> R.string.model_unauthorized
        ChatFailure.RATE_LIMITED -> R.string.model_rate_limit
        ChatFailure.ENDPOINT -> R.string.model_endpoint_error
        ChatFailure.HTTP -> R.string.model_http_error
        ChatFailure.NETWORK -> R.string.model_network_error
        ChatFailure.TIMEOUT -> R.string.model_timeout
        ChatFailure.INVALID_RESPONSE, ChatFailure.EMPTY_RESPONSE -> R.string.model_invalid_response
        ChatFailure.INCOMPLETE_RESPONSE -> R.string.model_incomplete_response
        null -> fallback
    }
