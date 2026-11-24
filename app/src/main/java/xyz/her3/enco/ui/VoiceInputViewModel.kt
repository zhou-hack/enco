package xyz.her3.enco.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.VoiceRoute
import xyz.her3.enco.core.agent.VoiceTranscriptCalibrator
import xyz.her3.enco.device.voice.SenseVoiceModel
import xyz.her3.enco.device.voice.recordVoice
import xyz.her3.enco.device.voice.transcribeLocally
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.llm.TranscriptionClient
import xyz.her3.enco.llm.TranscriptionException
import xyz.her3.enco.llm.TranscriptionFailure
import xyz.her3.enco.llm.TranscriptionMode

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
        routeHome: Boolean,
        hasCampusQuestion: Boolean,
        onTranscript: (text: String, ready: Boolean, route: VoiceRoute?) -> Unit,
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
                    val mode = store.loadTranscriptionMode()
                    val calibrationEnabled = store.voiceCalibrationEnabled()
                    val config = if (mode == TranscriptionMode.CLOUD) store.loadTranscription() else null
                    val directory =
                        if (mode == TranscriptionMode.LOCAL) {
                            withContext(Dispatchers.IO) { SenseVoiceModel.installedDirectory(getApplication<Application>()) }
                        } else {
                            null
                        }
                    if (mode == TranscriptionMode.LOCAL && directory == null) {
                        onNotice(R.string.voice_local_model_required)
                        return@launch
                    }
                    if (mode == TranscriptionMode.CLOUD && config == null) {
                        onNotice(R.string.voice_missing_settings)
                        return@launch
                    }
                    failure = R.string.voice_record_failed
                    val recording = recordVoice(finishRecording)
                    finishRecording.await()
                    if (recording == null) {
                        onNotice(R.string.voice_too_short)
                        return@launch
                    }
                    mutablePhase.value = VoiceInputPhase.TRANSCRIBING
                    val transcript =
                        if (directory != null) {
                            failure = R.string.voice_local_recognition_failed
                            transcribeLocally(directory, recording)
                        } else {
                            failure = R.string.voice_service_failed
                            client.value.transcribe(checkNotNull(config), recording.toWav())
                        }
                    if (transcript.isBlank()) {
                        onNotice(R.string.voice_empty)
                        return@launch
                    }
                    if (!calibrationEnabled) {
                        ensureActive()
                        onTranscript(transcript, true, null)
                        return@launch
                    }
                    mutablePhase.value = VoiceInputPhase.CALIBRATING
                    val corrected =
                        calibrate { calibrator ->
                            if (routeHome) {
                                calibrator.routeHome(transcript, hasCampusQuestion)?.let { it.text to it.route }
                            } else {
                                calibrator.check(transcript)?.let { it to null }
                            }
                        }
                    ensureActive()
                    onTranscript(corrected?.first ?: transcript, corrected != null, corrected?.second)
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
                } catch (error: LinkageError) {
                    Log.w("enco.voice", "本机语音引擎无法加载：${error.javaClass.simpleName}")
                    onNotice(R.string.voice_local_runtime_failed)
                } catch (error: Exception) {
                    Log.w("enco.voice", "录音或转写失败：${error.javaClass.simpleName}")
                    onNotice(failure)
                } finally {
                    released = null
                    mutablePhase.value = VoiceInputPhase.IDLE
                }
            }
        return true
    }

    private suspend fun calibrate(check: suspend (VoiceTranscriptCalibrator) -> Pair<String, VoiceRoute?>?): Pair<String, VoiceRoute?>? =
        try {
            withTimeoutOrNull(15_000L) {
                val config = store.load() ?: return@withTimeoutOrNull null
                check(VoiceTranscriptCalibrator(ChatLlmClient(config, chatClient)))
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
