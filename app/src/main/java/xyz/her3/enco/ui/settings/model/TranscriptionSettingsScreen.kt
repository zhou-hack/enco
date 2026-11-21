package xyz.her3.enco.ui.settings.model

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.llm.transcriptionEndpoint
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.chat.ChatPage
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun TranscriptionSettingsScreen(
    state: TranscriptionSettingsState,
    onBack: () -> Unit,
    onSave: (String, String, String) -> Unit,
) {
    val colors = LocalEncoColors.current
    var endpoint by rememberSaveable(state.endpoint) { mutableStateOf(state.endpoint) }
    var model by rememberSaveable(state.model) { mutableStateOf(state.model) }
    var key by remember { mutableStateOf("") }
    val enabled = !state.loading && !state.saving
    ChatPage {
        ChatIconButton(ControlSymbol.BACK, R.string.screen_control_back, onClick = onBack)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EncoText(stringResource(R.string.voice_transcription_settings), size = 27.sp, weight = FontWeight.Bold)
            Column(
                Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(20.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModelField(R.string.model_base_url, endpoint, { endpoint = it }, enabled, keyboardType = KeyboardType.Uri)
                EncoText(stringResource(R.string.voice_transcription_url_hint), color = colors.muted, size = 12.sp)
                ModelField(R.string.model_name, model, { model = it }, enabled)
                ModelField(R.string.model_api_key, key, { key = it }, enabled, keyboardType = KeyboardType.Password)
                val keepKey = state.hasSavedKey && transcriptionEndpoint(endpoint)?.toString() == state.endpoint
                val hint = if (keepKey) R.string.model_keep_key else R.string.model_key_optional
                EncoText(stringResource(hint), color = colors.muted, size = 12.sp)
            }
            SettingsButton(R.string.model_save, enabled, primary = true) { onSave(endpoint, model, key) }
            val notice = state.notice
            when {
                state.loading -> EncoText(stringResource(R.string.model_loading), color = colors.muted)
                state.saving -> EncoText(stringResource(R.string.model_working), color = colors.muted)
                notice != null -> EncoText(stringResource(notice), color = colors.error)
            }
        }
    }
}
