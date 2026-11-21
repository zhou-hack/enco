package xyz.her3.enco.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.VoiceTranscriptCalibrator
import xyz.her3.enco.device.voice.recordVoiceWav
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.llm.TranscriptionClient
import xyz.her3.enco.llm.TranscriptionException
import xyz.her3.enco.llm.TranscriptionFailure

internal enum class VoiceInputPhase {
    IDLE,
    RECORDING,
    TRANSCRIBING,
    CALIBRATING,
}

internal class VoiceInputViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val store = ModelSettingsStore(application)
    private val client = lazy { TranscriptionClient() }
    private val chatClient by lazy { ChatClient() }
    private val mutablePhase = MutableStateFlow(VoiceInputPhase.IDLE)
    val phase = mutablePhase.asStateFlow()
    private var job: Job? = null
    private var released: CompletableDeferred<Unit>? = null

    fun start(
        onTranscript: (text: String, ready: Boolean) -> Unit,
        onNotice: (Int) -> Unit,
    ): Boolean {
        if (job?.isCompleted == false) return false
        val finishRecording = CompletableDeferred<Unit>()
        released = finishRecording
        mutablePhase.value = VoiceInputPhase.RECORDING
        job =
            viewModelScope.launch {
                var failure = R.string.model_load_error
                try {
                    val config = store.loadTranscription()
                    if (config == null) {
                        onNotice(R.string.voice_missing_settings)
                        return@launch
                    }
                    failure = R.string.voice_record_failed
                    val wav = recordVoiceWav(finishRecording)
                    finishRecording.await()
                    if (wav == null) {
                        onNotice(R.string.voice_too_short)
                        return@launch
                    }
                    mutablePhase.value = VoiceInputPhase.TRANSCRIBING
                    failure = R.string.voice_service_failed
                    val transcript = client.value.transcribe(config, wav)
                    if (transcript.isBlank()) {
                        onNotice(R.string.voice_empty)
                        return@launch
                    }
                    mutablePhase.value = VoiceInputPhase.CALIBRATING
                    val corrected = calibrate(transcript)
                    ensureActive()
                    onTranscript(corrected ?: transcript, corrected != null)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: TranscriptionException) {
                    onNotice(
                        when (error.reason) {
                            TranscriptionFailure.AUTHORIZATION -> R.string.voice_auth_failed
                            TranscriptionFailure.INVALID_RESPONSE -> R.string.voice_invalid_response
                            TranscriptionFailure.NETWORK -> R.string.voice_network_failed
                            TranscriptionFailure.SERVICE -> R.string.voice_service_failed
                        },
                    )
                } catch (_: Exception) {
                    onNotice(failure)
                } finally {
                    released = null
                    mutablePhase.value = VoiceInputPhase.IDLE
                }
            }
        return true
    }

    private suspend fun calibrate(transcript: String): String? =
        try {
            withTimeoutOrNull(15_000L) {
                val config = store.load() ?: return@withTimeoutOrNull null
                VoiceTranscriptCalibrator(ChatLlmClient(config, chatClient)).check(transcript)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("enco.voice", "语音校准失败：${error.javaClass.simpleName}")
            null
        }

    fun release() {
        released?.complete(Unit)
    }

    fun cancel() {
        job?.cancel()
    }
}
