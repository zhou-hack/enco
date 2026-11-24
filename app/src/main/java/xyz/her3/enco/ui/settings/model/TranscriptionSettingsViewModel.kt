package xyz.her3.enco.ui.settings.model

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.her3.enco.R
import xyz.her3.enco.device.voice.SenseVoiceModel
import xyz.her3.enco.device.voice.VoiceModelIntegrityException
import xyz.her3.enco.device.voice.VoiceModelSpaceException
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.llm.TranscriptionMode
import xyz.her3.enco.llm.transcriptionEndpoint

internal data class TranscriptionSettingsState(
    val endpoint: String = "",
    val model: String = "",
    val hasSavedKey: Boolean = false,
    val mode: TranscriptionMode = TranscriptionMode.LOCAL,
    val calibrationEnabled: Boolean = false,
    val localReady: Boolean = false,
    val downloadPercent: Int? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val notice: Int? = null,
)

internal class TranscriptionSettingsViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val store = ModelSettingsStore(application)
    private val mutableState = MutableStateFlow(TranscriptionSettingsState())
    val state = mutableState.asStateFlow()
    private var localJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val localReady = localModelReady()
                val mode = store.loadTranscriptionMode()
                val calibrationEnabled = store.voiceCalibrationEnabled()
                mutableState.update { it.copy(localReady = localReady, mode = mode, calibrationEnabled = calibrationEnabled) }
                val config = store.loadTranscription()
                mutableState.update {
                    it.copy(
                        endpoint = config?.endpoint?.toString().orEmpty(),
                        model = config?.model.orEmpty(),
                        hasSavedKey = !config?.apiKey.isNullOrEmpty(),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "读取语音设置失败：${error.javaClass.simpleName}")
                mutableState.update { it.copy(notice = R.string.model_load_error) }
            } finally {
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    fun setCalibration(enabled: Boolean) {
        val current = state.value
        if (current.loading || current.saving || current.calibrationEnabled == enabled) return
        mutableState.update { it.copy(saving = true, notice = null) }
        viewModelScope.launch {
            try {
                store.setVoiceCalibration(enabled)
                mutableState.update { it.copy(calibrationEnabled = enabled) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "保存语音校准设置失败：${error.javaClass.simpleName}")
                mutableState.update { it.copy(notice = R.string.model_save_error) }
            } finally {
                mutableState.update { it.copy(saving = false) }
            }
        }
    }

    fun useLocal() {
        val current = state.value
        if (current.loading || current.saving || current.downloadPercent != null) return
        val downloading = !current.localReady
        mutableState.update { it.copy(saving = true, notice = null, downloadPercent = if (downloading) 0 else null) }
        localJob =
            viewModelScope.launch {
                try {
                    val context = getApplication<Application>()
                    val job = coroutineContext[Job]!!
                    val model = withContext(Dispatchers.IO) { SenseVoiceModel.downloadPackage(context) }
                    model.download { percent ->
                        mutableState.update { if (job.isActive && it.downloadPercent != null) it.copy(downloadPercent = percent) else it }
                    }
                    store.useLocalTranscription()
                    mutableState.update { it.copy(mode = TranscriptionMode.LOCAL, localReady = true) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "配置本机语音识别失败：${error.javaClass.simpleName}")
                    val notice =
                        when (error) {
                            is VoiceModelSpaceException -> R.string.voice_local_no_space
                            is VoiceModelIntegrityException -> R.string.voice_local_integrity_failed
                            else -> if (downloading) R.string.voice_local_download_failed else R.string.model_save_error
                        }
                    mutableState.update { it.copy(notice = notice) }
                } finally {
                    withContext(NonCancellable) {
                        val localReady = localModelReady()
                        mutableState.update { it.copy(saving = false, localReady = localReady, downloadPercent = null) }
                    }
                }
            }
    }

    fun cancelDownload() {
        if (state.value.downloadPercent != null) localJob?.cancel()
    }

    fun save(
        endpoint: String,
        model: String,
        apiKey: String,
        onSaved: () -> Unit,
    ) {
        if (state.value.loading || state.value.saving) return
        val url = transcriptionEndpoint(endpoint)
        val key = apiKey.trim()
        if (url == null || model.isBlank() || key.any { it !in '!'..'~' }) {
            mutableState.update { it.copy(notice = R.string.model_invalid) }
            return
        }
        mutableState.update { it.copy(saving = true, notice = null) }
        viewModelScope.launch {
            try {
                val name = model.trim()
                val canonicalUrl = url.toString()
                store.saveTranscription(url, name, key)
                mutableState.update {
                    it.copy(
                        endpoint = canonicalUrl,
                        model = name,
                        hasSavedKey = key.isNotEmpty() || (it.endpoint == canonicalUrl && it.hasSavedKey),
                        mode = TranscriptionMode.CLOUD,
                    )
                }
                onSaved()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { it.copy(notice = R.string.model_save_error) }
            } finally {
                mutableState.update { it.copy(saving = false) }
            }
        }
    }

    private suspend fun localModelReady(): Boolean =
        withContext(Dispatchers.IO) { SenseVoiceModel.installedDirectory(getApplication<Application>()) != null }

    private companion object {
        const val TAG = "enco.voice"
    }
}
