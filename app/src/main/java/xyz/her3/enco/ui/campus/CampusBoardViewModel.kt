package xyz.her3.enco.ui.campus

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusCardStore
import xyz.her3.enco.campus.CampusEventWarning
import xyz.her3.enco.core.agent.VoiceAction
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardChange
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CampusCardDecision
import xyz.her3.enco.core.campus.CampusCardDetailWriter
import xyz.her3.enco.core.campus.CampusCardDocument
import xyz.her3.enco.core.campus.CampusCardEditor
import xyz.her3.enco.core.campus.CampusCardQuery
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.campus.CampusChangePreview
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.moveCourse
import xyz.her3.enco.core.campus.previewCampusRecords
import xyz.her3.enco.core.campus.removeDuplicateCreates
import xyz.her3.enco.device.ScreenCapture
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore
import java.time.ZonedDateTime

internal data class CampusBoardState(
    val cards: List<CampusCard> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val busy: Boolean = false,
    val notice: Int? = null,
    val batchSize: Int = 0,
    val question: String? = null,
    val answer: String? = null,
    val canUndo: Boolean = false,
    val pendingDeletion: List<String> = emptyList(),
    val photo: Bitmap? = null,
    val editPreview: CampusEditPreviewState? = null,
) {
    val canWrite: Boolean get() = !loading && !loadFailed && !busy && pendingDeletion.isEmpty() && editPreview == null
}

internal data class CampusDetailState(
    val cardId: String? = null,
    val loading: Boolean = false,
    val error: Int? = null,
)

internal class CampusBoardViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val store = CampusCardStore(application)
    private val settings = ModelSettingsStore(application)
    private val client = ChatClient()
    private val mutableState = MutableStateFlow(CampusBoardState())
    val state = mutableState.asStateFlow()
    private val mutableDetail = MutableStateFlow(CampusDetailState())
    val detail = mutableDetail.asStateFlow()
    private var detailJob: Job? = null
    private var previousInstruction: String? = null
    private var boardUndo: CampusCardChange? = null
    private var pendingChange: CampusCardChange? = null

    init {
        loadCards()
    }

    fun retryLoad() {
        if (mutableState.value.loadFailed) loadCards()
    }

    fun submit(text: String) {
        runCommand(text, CampusCardScope.BOARD, query = false)
    }

    fun submitCourse(text: String) {
        runCommand(text, CampusCardScope.COURSE, query = false)
    }

    fun attachPhoto(photo: Bitmap?) {
        if (state.value.canWrite) mutableState.update { it.copy(photo = photo, notice = null) }
    }

    fun submitPhoto(
        text: String,
        onSent: () -> Unit,
    ) {
        val photo = state.value.photo ?: return
        if (!state.value.canWrite) return
        viewModelScope.launch {
            try {
                val result = processPhoto(text, photo)
                mutableState.update {
                    it.copy(
                        answer = result.text.takeIf(String::isNotBlank),
                        photo = photo.takeIf { result.needsClarification },
                        editPreview = result.preview,
                    )
                }
                if (!result.needsClarification) onSent()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "图片指令失败：${error.javaClass.simpleName}")
                showNotice(error.noticeResource())
            }
        }
    }

    suspend fun processPhoto(
        text: String,
        photo: Bitmap,
    ): CampusCommandResult {
        if (!state.value.canWrite) throw CampusCommandException(R.string.campus_working)
        mutableState.update { it.copy(busy = true, notice = null, answer = null) }
        try {
            val config = settings.load() ?: throw CampusCommandException(R.string.campus_model_required)
            val cards = store.cards.first()
            val now = ZonedDateTime.now()
            val imageUrl = ScreenCapture.imageDataUrl(photo, 2048)
            val decision =
                withTimeoutOrNull(90_000L) {
                    CampusCardEditor(ChatLlmClient(config, client)).decideImage(text.trim(), imageUrl, cards, now, store.periods.first())
                } ?: throw CampusCommandException(R.string.campus_photo_failed)
            return when (decision) {
                is CampusCardDecision.Clarify -> {
                    CampusCommandResult(decision.question, needsClarification = true)
                }

                is CampusCardDecision.Answer -> {
                    CampusCommandResult(decision.text)
                }

                is CampusCardChange -> {
                    val change =
                        decision.removeDuplicateCreates(cards)
                            ?: return CampusCommandResult(getApplication<Application>().getString(R.string.screenshot_campus_duplicates))
                    val preview =
                        change.previewCampusRecords(cards, now.toLocalDate(), includeAll = true)
                            ?: throw CampusCommandException(R.string.campus_card_changed)
                    CampusCommandResult(preview = completeEdit(preview, photo = true))
                }
            }
        } finally {
            mutableState.update { it.copy(busy = false) }
        }
    }

    suspend fun processChatEdit(text: String): CampusCommandResult {
        if (!state.value.canWrite) throw CampusCommandException(R.string.campus_working)
        mutableState.update { it.copy(busy = true, notice = null, answer = null) }
        try {
            val config = settings.load() ?: throw CampusCommandException(R.string.campus_model_required)
            val cards = store.cards.first()
            val now = ZonedDateTime.now()
            val decision =
                withTimeoutOrNull(60_000L) {
                    CampusCardEditor(ChatLlmClient(config, client)).decide(
                        text.trim(),
                        cards,
                        now,
                        periods = store.periods.first(),
                        voiceInput = true,
                    )
                } ?: throw CampusCommandException(R.string.campus_command_invalid)
            return when (decision) {
                is CampusCardDecision.Clarify -> {
                    CampusCommandResult(decision.question, needsClarification = true)
                }

                is CampusCardDecision.Answer -> {
                    CampusCommandResult(decision.text)
                }

                is CampusCardChange -> {
                    val draft =
                        decision.previewCampusRecords(cards, now.toLocalDate(), includeAll = true)
                            ?: throw CampusCommandException(R.string.campus_card_changed)
                    CampusCommandResult(preview = completeEdit(draft, photo = false))
                }
            }
        } finally {
            mutableState.update { it.copy(busy = false) }
        }
    }

    fun submitVoice(
        text: String,
        scope: CampusCardScope,
        action: VoiceAction,
    ): Boolean =
        when (action) {
            VoiceAction.QUERY -> runCommand(text, scope, query = true)
            VoiceAction.EDIT -> runCommand(text, scope, query = false, voiceInput = true)
            else -> false
        }

    fun dismissAnswer() {
        mutableState.update { it.copy(answer = null) }
    }

    fun dismissEditPreview() {
        val preview = mutableState.value.editPreview ?: return
        if (preview is CampusEditPreviewState.Ready) {
            if (preview.saving) return
            previousInstruction = null
            mutableState.update { it.copy(editPreview = null, question = null) }
        } else {
            mutableState.update { it.copy(editPreview = null) }
        }
    }

    fun confirmEditPreview() {
        val current = mutableState.value
        val preview = current.editPreview as? CampusEditPreviewState.Ready ?: return
        if (preview.saving || current.busy) return
        mutableState.update { it.copy(editPreview = preview.copy(saving = true, failed = false)) }
        viewModelScope.launch {
            val saved = saveEditPreview(preview)
            mutableState.update { it.copy(editPreview = saved) }
        }
    }

    suspend fun saveChatEditPreview(preview: CampusEditPreviewState.Ready): CampusEditPreviewState =
        if (state.value.canWrite) saveEditPreview(preview) else preview.copy(saving = false, failed = true)

    private suspend fun completeEdit(
        draft: CampusChangePreview,
        photo: Boolean,
    ): CampusEditPreviewState {
        val preview = CampusEditPreviewState.Ready(draft, photo = photo)
        if (draft.removed.isNotEmpty()) return preview
        val result = persistEdit(preview)
        return if (result is CampusEditPreviewState.Ready) CampusEditPreviewState.Failed(photo) else result
    }

    private suspend fun saveEditPreview(preview: CampusEditPreviewState.Ready): CampusEditPreviewState {
        mutableState.update { it.copy(busy = true) }
        return try {
            persistEdit(preview)
        } finally {
            mutableState.update { it.copy(busy = false) }
        }
    }

    private suspend fun persistEdit(preview: CampusEditPreviewState.Ready): CampusEditPreviewState {
        val draft = preview.draft
        try {
            val scheduleIds = draft.schedules.map(CampusCard::id).toSet()
            val result = store.applyWithEventWarnings(draft.change, scheduleIds, deduplicateCreates = preview.photo)
            if (result == null) {
                previousInstruction = null
                mutableState.update { it.copy(question = null) }
                return CampusEditPreviewState.Changed(preview.photo)
            }
            publishAppliedChange(draft.change)
            return CampusEditPreviewState.Saved(draft, result.warnings, preview.photo, result.undo)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "保存看板预览失败：${error.javaClass.simpleName}")
            return preview.copy(saving = false, failed = true)
        }
    }

    fun undoEditPreview() {
        val saved = state.value.editPreview as? CampusEditPreviewState.Saved ?: return
        if (state.value.busy || saved.undoing || saved.undo == null) return
        mutableState.update { it.copy(editPreview = saved.copy(undoing = true, undoNotice = null)) }
        viewModelScope.launch {
            val result = undoSavedEdit(saved)
            mutableState.update { it.copy(editPreview = result) }
        }
    }

    suspend fun undoSavedEdit(saved: CampusEditPreviewState.Saved): CampusEditPreviewState {
        val change = saved.undo ?: return saved
        if (state.value.busy) return saved.copy(undoing = false, undoNotice = R.string.campus_working)
        mutableState.update { it.copy(busy = true) }
        return try {
            if (store.apply(change)) {
                showNotice(R.string.campus_changes_undone)
                CampusEditPreviewState.Undone(saved.photo)
            } else {
                saved.copy(undo = null, undoing = false, undoNotice = R.string.campus_undo_changed)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "撤销看板改动失败：${error.javaClass.simpleName}")
            saved.copy(undoing = false, undoNotice = R.string.campus_card_write_failed)
        } finally {
            mutableState.update { it.copy(busy = false) }
        }
    }

    private fun runCommand(
        text: String,
        scope: CampusCardScope,
        query: Boolean,
        voiceInput: Boolean = false,
    ): Boolean {
        val instruction = text.trim()
        val current = mutableState.value
        if (instruction.isEmpty() || !current.canWrite) return false
        mutableState.update { it.copy(busy = true, notice = null, answer = null) }
        viewModelScope.launch {
            try {
                val config = settings.load()
                if (config == null) {
                    showNotice(R.string.campus_model_required)
                    return@launch
                }
                val cards = store.cards.first()
                val model = ChatLlmClient(config, client)
                val now = ZonedDateTime.now()
                if (query) {
                    val answer = withTimeoutOrNull(60_000L) { CampusCardQuery(model).answer(instruction, scope, cards, now) }
                    if (answer == null) showNotice(R.string.campus_command_invalid) else mutableState.update { it.copy(answer = answer) }
                    return@launch
                }
                val decision =
                    withTimeoutOrNull(60_000L) {
                        CampusCardEditor(model).decide(
                            instruction,
                            cards,
                            now,
                            previousInstruction,
                            current.question,
                            scope,
                            store.periods.first(),
                            voiceInput,
                        )
                    }
                when (decision) {
                    null -> {
                        showNotice(R.string.campus_command_invalid)
                    }

                    is CampusCardDecision.Clarify -> {
                        previousInstruction = previousInstruction ?: instruction
                        mutableState.update { it.copy(question = decision.question, notice = null) }
                    }

                    is CampusCardDecision.Answer -> {
                        mutableState.update { it.copy(answer = decision.text) }
                    }

                    is CampusCardChange -> {
                        val preview = if (voiceInput) decision.previewCampusRecords(cards, now.toLocalDate()) else null
                        if (preview != null) {
                            val result = completeEdit(preview, photo = false)
                            mutableState.update { it.copy(editPreview = result) }
                            return@launch
                        }
                        val deletions = decision.deletions()
                        if (deletions.isEmpty()) {
                            applyChange(decision)
                        } else {
                            pendingChange = decision
                            mutableState.update { it.copy(pendingDeletion = deletions.map(CampusCard::title)) }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "卡片指令失败：${error.javaClass.simpleName}")
                showNotice(R.string.campus_command_failed)
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
        return true
    }

    fun generateDetail(
        card: CampusCard,
        saved: Boolean,
        onPreview: (CampusCard, CampusCardDocument) -> Boolean,
    ) {
        if (mutableDetail.value.let { it.cardId == card.id && it.loading }) return
        detailJob?.cancel()
        mutableDetail.value = CampusDetailState(card.id, loading = true)
        detailJob =
            viewModelScope.launch {
                val error =
                    try {
                        val config = settings.load()
                        if (config == null) {
                            R.string.campus_model_required
                        } else {
                            val document = withTimeoutOrNull(60_000L) { CampusCardDetailWriter(ChatLlmClient(config, client)).write(card) }
                            if (document == null) {
                                R.string.campus_detail_failed
                            } else if (applyDocument(card, document, saved, onPreview)) {
                                null
                            } else {
                                R.string.campus_card_changed
                            }
                        }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        Log.w(TAG, "整理卡片详情失败：${failure.javaClass.simpleName}")
                        R.string.campus_detail_failed
                    }
                mutableDetail.value = CampusDetailState(card.id, error = error)
            }
    }

    fun closeDetail() {
        detailJob?.cancel()
        mutableDetail.value = CampusDetailState()
    }

    private suspend fun applyDocument(
        card: CampusCard,
        document: CampusCardDocument,
        saved: Boolean,
        onPreview: (CampusCard, CampusCardDocument) -> Boolean,
    ): Boolean {
        val latest = store.cards.first().firstOrNull { it.id == card.id }
        return when {
            latest == null -> {
                !saved && onPreview(card, document)
            }

            latest.detailSource() == card.detailSource() -> {
                store.apply(CampusCardChange.Update(latest, latest.copy(document = document)))
            }

            else -> {
                false
            }
        }
    }

    fun saveChatCard(
        card: CampusCard,
        onFailure: () -> Unit,
    ) {
        writeLocalChange(CampusCardChange.Create(card), onFailure)
    }

    fun toggleItem(
        card: CampusCard,
        index: Int,
        onFailure: () -> Unit = {},
    ) {
        card.toggleItem(index)?.let { writeLocalChange(it, onFailure) }
    }

    fun toggleTask(card: CampusCard) {
        card.toggleTask()?.let { writeLocalChange(it) {} }
    }

    fun moveCourse(
        card: CampusCard,
        weekday: Int,
        target: CoursePeriodRef?,
    ) = editCourse {
        val periods = store.periods.first()
        val moved = card.moveCourse(weekday, target, periods)
        if (moved == null) {
            showNotice(R.string.schedule_course_move_unavailable)
        } else if (moved != card) {
            applyChange(CampusCardChange.Update(card, moved), periods)
        }
    }

    fun deleteCourse(card: CampusCard) {
        if (card.content is CampusCardContent.Course) editCourse { applyChange(CampusCardChange.Delete(card)) }
    }

    fun resolveDeletion(confirmed: Boolean) {
        val change = pendingChange ?: return
        pendingChange = null
        previousInstruction = null
        mutableState.update {
            it.copy(pendingDeletion = emptyList(), question = null, notice = if (confirmed) null else R.string.campus_batch_cancelled)
        }
        if (confirmed) editCourse { applyChange(change) }
    }

    private fun editCourse(operation: suspend () -> Unit) {
        if (!mutableState.value.canWrite) return
        mutableState.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                operation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "保存课表操作失败：${error.javaClass.simpleName}")
                showNotice(R.string.campus_card_write_failed)
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun writeLocalChange(
        change: CampusCardChange,
        onFailure: () -> Unit,
    ) {
        if (!mutableState.value.canWrite) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            val applied =
                try {
                    store.apply(change)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "卡片操作失败：${error.javaClass.simpleName}")
                    false
                } finally {
                    mutableState.update { it.copy(busy = false) }
                }
            if (!applied) {
                showNotice(R.string.campus_card_write_failed)
                onFailure()
            }
        }
    }

    fun undo() {
        val restore = boardUndo ?: return
        if (!mutableState.value.canWrite) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                if (store.apply(restore)) {
                    boardUndo = null
                    mutableState.update { it.copy(notice = R.string.campus_changes_undone, canUndo = false) }
                } else {
                    boardUndo = null
                    mutableState.update { it.copy(notice = R.string.campus_undo_changed, canUndo = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "撤销卡片改动失败：${error.javaClass.simpleName}")
                showNotice(R.string.campus_command_failed)
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun loadCards() {
        mutableState.update { it.copy(loading = true, loadFailed = false) }
        viewModelScope.launch {
            try {
                store.cards.collect { cards ->
                    mutableState.update { it.copy(cards = cards, loading = false, loadFailed = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "读取校园卡片失败：${error.javaClass.simpleName}")
                mutableState.update { it.copy(loading = false, loadFailed = true) }
            }
        }
    }

    private suspend fun applyChange(
        change: CampusCardChange,
        expectedPeriods: List<CoursePeriod>? = null,
    ) {
        val saved = store.applyWithEventWarnings(change, emptySet(), expectedPeriods = expectedPeriods)
        if (saved == null) {
            showNotice(R.string.campus_card_changed)
            return
        }
        publishAppliedChange(change, saved.undo)
    }

    private fun publishAppliedChange(
        change: CampusCardChange,
        undo: CampusCardChange? = null,
    ) {
        previousInstruction = null
        val notice =
            when (change) {
                is CampusCardChange.Create -> R.string.campus_card_created
                is CampusCardChange.Update -> R.string.campus_card_updated
                is CampusCardChange.Delete -> R.string.campus_card_deleted
                is CampusCardChange.Batch -> R.string.campus_batch_applied
            }
        boardUndo = undo
        mutableState.update {
            it.copy(
                question = null,
                notice = notice,
                batchSize = (change as? CampusCardChange.Batch)?.changes?.size ?: 0,
                canUndo = undo != null,
            )
        }
    }

    private fun CampusCardChange.deletions(): List<CampusCard> =
        when (this) {
            is CampusCardChange.Delete -> listOf(card)
            is CampusCardChange.Batch -> changes.filterIsInstance<CampusCardChange.Delete>().map(CampusCardChange.Delete::card)
            else -> emptyList()
        }

    private fun showNotice(message: Int) {
        mutableState.update { it.copy(notice = message) }
    }

    private companion object {
        const val TAG = "enco.campus"
    }
}

internal sealed interface CampusEditPreviewState {
    val photo: Boolean

    data class Ready(
        val draft: CampusChangePreview,
        val saving: Boolean = false,
        val failed: Boolean = false,
        override val photo: Boolean = false,
    ) : CampusEditPreviewState

    data class Saved(
        val draft: CampusChangePreview,
        val warnings: List<CampusEventWarning>,
        override val photo: Boolean,
        val undo: CampusCardChange?,
        val undoing: Boolean = false,
        val undoNotice: Int? = null,
    ) : CampusEditPreviewState

    data class Failed(
        override val photo: Boolean,
    ) : CampusEditPreviewState

    data class Undone(
        override val photo: Boolean,
    ) : CampusEditPreviewState

    data class Changed(
        override val photo: Boolean,
    ) : CampusEditPreviewState

    data object Cancelled : CampusEditPreviewState {
        override val photo: Boolean = true
    }
}

internal data class CampusCommandResult(
    val text: String = "",
    val needsClarification: Boolean = false,
    val preview: CampusEditPreviewState? = null,
)

internal class CampusCommandException(
    val notice: Int,
) : IllegalStateException()

internal fun Exception.noticeResource(): Int = (this as? CampusCommandException)?.notice ?: R.string.campus_photo_failed
