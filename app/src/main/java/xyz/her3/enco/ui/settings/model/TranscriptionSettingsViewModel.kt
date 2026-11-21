package xyz.her3.enco.ui.settings.model

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.her3.enco.R
import xyz.her3.enco.llm.ModelSettingsStore
import xyz.her3.enco.llm.transcriptionEndpoint

internal data class TranscriptionSettingsState(
    val endpoint: String = "",
    val model: String = "",
    val hasSavedKey: Boolean = false,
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

    init {
        viewModelScope.launch {
            try {
                val config = store.loadTranscription()
                mutableState.value =
                    TranscriptionSettingsState(
                        endpoint = config?.endpoint?.toString().orEmpty(),
                        model = config?.model.orEmpty(),
                        hasSavedKey = !config?.apiKey.isNullOrEmpty(),
                        loading = false,
                    )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.value = TranscriptionSettingsState(loading = false, notice = R.string.model_load_error)
            }
        }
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
}
