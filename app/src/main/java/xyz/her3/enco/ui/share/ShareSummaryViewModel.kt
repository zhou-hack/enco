package xyz.her3.enco.ui.share

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.SharedContentSummarizer
import xyz.her3.enco.core.agent.SharedContentSummary
import xyz.her3.enco.device.share.SharedDocument
import xyz.her3.enco.device.share.SharedDocumentReader
import xyz.her3.enco.device.share.SharedFile
import xyz.her3.enco.device.share.SharedFileException
import xyz.her3.enco.device.share.SharedFileFailure
import xyz.her3.enco.device.share.SharedInput
import xyz.her3.enco.device.share.SharedPageReader
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore

internal sealed interface ShareSummaryState {
    data object Loading : ShareSummaryState

    data class Ready(
        val summary: SharedContentSummary,
        val partial: Boolean,
    ) : ShareSummaryState

    data class Notice(
        val message: Int,
    ) : ShareSummaryState
}

internal sealed interface ShareRequest {
    data class Text(
        val input: SharedInput,
    ) : ShareRequest

    data class File(
        val input: SharedFile,
    ) : ShareRequest
}

internal class ShareSummaryViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val settings = ModelSettingsStore(app)
    private val pages by lazy { SharedPageReader() }
    private val documents by lazy { SharedDocumentReader(app) }
    private val client by lazy { ChatClient() }
    private val mutableState = MutableStateFlow<ShareSummaryState>(ShareSummaryState.Loading)
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var started = false

    fun startIfNeeded(input: ShareRequest?) {
        if (!started) start(input)
    }

    fun start(input: ShareRequest?) {
        started = true
        job?.cancel()
        mutableState.value = ShareSummaryState.Loading
        job =
            viewModelScope.launch {
                val result =
                    try {
                        summarize(input)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: SharedFileException) {
                        ShareSummaryState.Notice(error.reason.message)
                    } catch (_: SecurityException) {
                        ShareSummaryState.Notice(R.string.share_summary_file_access)
                    } catch (error: Exception) {
                        Log.w("enco.share", "分享摘要失败：${error.javaClass.simpleName}")
                        ShareSummaryState.Notice(R.string.share_summary_failed)
                    }
                ensureActive()
                mutableState.value = result
            }
    }

    private suspend fun summarize(input: ShareRequest?): ShareSummaryState {
        if (input == null) return ShareSummaryState.Notice(R.string.share_summary_empty)
        val config = settings.load() ?: return ShareSummaryState.Notice(R.string.share_summary_model_required)
        val article =
            when (input) {
                is ShareRequest.Text -> {
                    val text = pages.read(input.input) ?: return ShareSummaryState.Notice(R.string.share_summary_unreadable)
                    SharedDocument(text.title, text.body)
                }

                is ShareRequest.File -> {
                    withTimeoutOrNull(30_000L) { documents.read(input.input) }
                        ?: return ShareSummaryState.Notice(R.string.share_summary_file_read)
                }
            }
        val summarizer = SharedContentSummarizer(ChatLlmClient(config, client))
        return withTimeoutOrNull(40_000L) {
            val summary = summarizer.summarize(article.title, article.body, article.pageImages)
            when {
                summary != null -> ShareSummaryState.Ready(summary, article.partial)
                input is ShareRequest.File -> ShareSummaryState.Notice(R.string.share_summary_file_read)
                else -> ShareSummaryState.Notice(R.string.share_summary_unreadable)
            }
        } ?: ShareSummaryState.Notice(R.string.share_summary_failed)
    }
}

private val SharedFileFailure.message: Int
    get() =
        when (this) {
            SharedFileFailure.ACCESS -> R.string.share_summary_file_access
            SharedFileFailure.UNSUPPORTED -> R.string.share_summary_file_unsupported
            SharedFileFailure.LOCKED -> R.string.share_summary_file_locked
            SharedFileFailure.LIMIT -> R.string.share_summary_file_limit
            SharedFileFailure.READ -> R.string.share_summary_file_read
        }
