package xyz.her3.enco.ui.settings.model

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.llm.chatEndpoint
import xyz.her3.enco.llm.modelApiBase
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.chat.ChatPage
import xyz.her3.enco.ui.chat.ChatState
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun ModelSettingsScreen(
    state: ChatState,
    onBack: () -> Unit,
    onSubmit: (String, String, String, Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current
    var url by rememberSaveable(state.endpoint) { mutableStateOf(state.endpoint) }
    var model by rememberSaveable(state.model) { mutableStateOf(state.model) }
    var apiKey by remember { mutableStateOf("") }
    val enabled = !state.loading && !state.settingsBusy

    ChatPage {
        ChatIconButton(ControlSymbol.BACK, R.string.screen_control_back, onClick = onBack)
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EncoText(stringResource(R.string.model_settings), size = 27.sp, weight = FontWeight.Bold)
            Column(
                modifier = Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(20.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ModelField(R.string.model_base_url, url, { url = it }, enabled, keyboardType = KeyboardType.Uri)
                EncoText(stringResource(R.string.model_generation_url_hint), color = colors.muted, size = 12.sp)
                ModelField(R.string.model_name, model, { model = it }, enabled)
                ModelField(R.string.model_api_key, apiKey, { apiKey = it }, enabled, keyboardType = KeyboardType.Password)
                val keepKey = state.hasSavedKey && chatEndpoint(url)?.modelApiBase() == chatEndpoint(state.endpoint)?.modelApiBase()
                val keyHint = if (keepKey) R.string.model_keep_key else R.string.model_key_optional
                EncoText(stringResource(keyHint), color = colors.muted, size = 12.sp)
                if (state.endpoint.isNotEmpty()) {
                    EncoText(stringResource(R.string.model_change_endpoint), color = colors.muted, size = 12.sp)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsButton(R.string.model_test, enabled, primary = false) { onSubmit(url, model, apiKey, true) }
                SettingsButton(R.string.model_save, enabled, primary = true) { onSubmit(url, model, apiKey, false) }
            }
            val notice = if (state.settingsBusy) R.string.model_working else state.settingsNotice
            if (notice != null) {
                EncoText(
                    stringResource(notice),
                    color =
                        when (notice) {
                            R.string.model_test_success -> colors.positive
                            R.string.model_working -> colors.muted
                            else -> colors.error
                        },
                )
            }
        }
    }
}

@Composable
internal fun ModelField(
    label: Int,
    value: String,
    onEdit: (String) -> Unit,
    enabled: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val colors = LocalEncoColors.current
    val fieldLabel = stringResource(label)
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EncoText(fieldLabel, weight = FontWeight.SemiBold)
        BasicTextField(
            value = value,
            onValueChange = onEdit,
            enabled = enabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = false),
            visualTransformation =
                if (keyboardType == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.inset, shape)
                    .semantics { contentDescription = fieldLabel }
                    .padding(horizontal = 12.dp, vertical = 13.dp),
        )
    }
}

@Composable
internal fun SettingsButton(
    label: Int,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val shape = RoundedCornerShape(24.dp)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier =
            Modifier
                .clip(shape)
                .background(if (primary && enabled) colors.accent else colors.panel)
                .pressScale(enabled = enabled, interaction = interaction)
                .clickable(
                    interactionSource = interaction,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ).heightIn(min = 48.dp)
                .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(
            stringResource(label),
            color = if (primary && enabled) colors.onAccent else colors.muted,
            weight = FontWeight.SemiBold,
        )
    }
}
