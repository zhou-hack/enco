package xyz.her3.enco.ui.settings.model

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.llm.TranscriptionMode
import xyz.her3.enco.llm.transcriptionEndpoint
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.chat.ChatPage
import xyz.her3.enco.ui.motion.Motion
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun TranscriptionSettingsScreen(
    state: TranscriptionSettingsState,
    onBack: () -> Unit,
    onUseLocal: () -> Unit,
    onCancelDownload: () -> Unit,
    onSetCalibration: (Boolean) -> Unit,
    onSave: (String, String, String) -> Unit,
) {
    val colors = LocalEncoColors.current
    var endpoint by rememberSaveable(state.endpoint) { mutableStateOf(state.endpoint) }
    var model by rememberSaveable(state.model) { mutableStateOf(state.model) }
    var key by remember { mutableStateOf("") }
    var mode by rememberSaveable(state.mode) { mutableStateOf(state.mode) }
    val enabled = !state.loading && !state.saving
    ChatPage {
        ChatIconButton(ControlSymbol.BACK, R.string.screen_control_back, onClick = onBack)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EncoText(stringResource(R.string.voice_transcription_settings), size = 27.sp, weight = FontWeight.Bold)
            VoiceCalibrationSetting(state.calibrationEnabled, enabled, onSetCalibration)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsButton(R.string.voice_mode_local, enabled, primary = mode == TranscriptionMode.LOCAL) {
                    mode = TranscriptionMode.LOCAL
                }
                SettingsButton(R.string.voice_mode_cloud, enabled, primary = mode == TranscriptionMode.CLOUD) {
                    mode = TranscriptionMode.CLOUD
                }
            }
            if (mode == TranscriptionMode.LOCAL) {
                LocalTranscriptionSettings(state, enabled, onUseLocal, onCancelDownload)
            } else {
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
            }
            val notice = state.notice
            when {
                state.loading -> EncoText(stringResource(R.string.model_loading), color = colors.muted)
                state.saving && state.downloadPercent == null -> EncoText(stringResource(R.string.model_working), color = colors.muted)
                notice != null -> EncoText(stringResource(notice), color = colors.error)
            }
        }
    }
}

@Composable
private fun VoiceCalibrationSetting(
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current
    val shape = RoundedCornerShape(20.dp)
    // 圆钮滑到对面时略微冲过头再弹回，而不是直接跳过去。
    val knobTravel by animateFloatAsState(if (checked) 1f else 0f, Motion.selection(), label = "switchKnob")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.panel)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            EncoText(stringResource(R.string.voice_calibration_setting), weight = FontWeight.SemiBold)
            EncoText(stringResource(R.string.voice_calibration_setting_hint), color = colors.muted, size = 13.sp)
        }
        Box(
            Modifier
                .size(
                    width = 42.dp,
                    height = 24.dp,
                ).background(if (checked) colors.accent else colors.muted, CircleShape)
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .size(18.dp)
                    .graphicsLayer { translationX = 18.dp.toPx() * knobTravel }
                    .background(colors.onAccent, CircleShape),
            )
        }
    }
}

@Composable
private fun LocalTranscriptionSettings(
    state: TranscriptionSettingsState,
    enabled: Boolean,
    onUseLocal: () -> Unit,
    onCancelDownload: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val percent = state.downloadPercent
    Column(
        Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EncoText(stringResource(R.string.voice_local_model_name), weight = FontWeight.SemiBold)
        EncoText(stringResource(R.string.voice_local_model_hint), color = colors.muted, size = 13.sp)
        when {
            percent != null -> {
                EncoText(stringResource(R.string.voice_local_download_progress, percent), color = colors.accent, size = 13.sp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.inset),
                ) {
                    Box(Modifier.fillMaxWidth(percent / 100f).height(4.dp).background(colors.accent))
                }
            }

            state.localReady && state.mode == TranscriptionMode.LOCAL -> {
                EncoText(stringResource(R.string.voice_local_enabled), color = colors.positive, size = 13.sp)
            }

            state.localReady -> {
                EncoText(stringResource(R.string.voice_local_downloaded), color = colors.muted, size = 13.sp)
            }
        }
    }
    if (percent != null) {
        SettingsButton(R.string.voice_local_cancel_download, enabled = true, primary = false, onClick = onCancelDownload)
    } else if (!state.localReady || state.mode != TranscriptionMode.LOCAL) {
        val action = if (state.localReady) R.string.voice_local_enable else R.string.voice_local_download
        SettingsButton(action, enabled, primary = true, onClick = onUseLocal)
    }
}
