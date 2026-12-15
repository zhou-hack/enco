package xyz.her3.enco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import xyz.her3.enco.R
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.settings.model.ModelField
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun EncoSettingsPage(
    model: String,
    notificationsAllowed: Boolean,
    exactRemindersAllowed: Boolean,
    onReminderNotifications: () -> Unit,
    onExactReminders: () -> Unit,
    onModels: () -> Unit,
    onTranscription: () -> Unit,
    onPhone: () -> Unit,
    /** 已绑定的电脑名称；未绑定时为 null。 */
    computer: String?,
    campusEnabled: Boolean,
    campusStatus: Int?,
    onToggleCampus: () -> Unit,
    archiveProfile: String?,
    archiveStatus: Int?,
    onArchive: (String?) -> Unit,
    onUnbindComputer: () -> Unit,
    onReconnectComputer: () -> Unit,
    onDemo: () -> Unit,
) {
    var confirmArchive by remember(computer, archiveProfile) { mutableStateOf(false) }
    var confirmCampus by remember(computer, campusEnabled) { mutableStateOf(false) }
    val campusAction = if (campusEnabled) R.string.relay_campus_disable else R.string.relay_campus_enable
    var confirmUnbind by remember { mutableStateOf(false) }
    val colors = LocalEncoColors.current
    EncoContentPage {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EncoText(stringResource(R.string.enco_tab_settings), size = 32.sp, weight = FontWeight.Bold)
            SettingsEntry(
                title = stringResource(R.string.model_settings),
                detail = model.ifBlank { stringResource(R.string.chat_session_unconfigured) },
                symbol = ControlSymbol.LAYERS,
                onOpen = onModels,
            )
            SettingsEntry(
                title = stringResource(R.string.voice_transcription_settings),
                detail = stringResource(R.string.voice_transcription_hint),
                symbol = ControlSymbol.MIC,
                onOpen = onTranscription,
            )
            SettingsEntry(
                title = stringResource(R.string.screen_control_title),
                detail = stringResource(R.string.enco_settings_phone_hint),
                symbol = ControlSymbol.PHONE,
                onOpen = onPhone,
            )
            SettingsEntry(
                title = stringResource(R.string.demo_entry),
                detail = stringResource(R.string.demo_entry_hint),
                symbol = ControlSymbol.PLAN,
                onOpen = onDemo,
            )
            SettingsEntry(
                title = stringResource(R.string.relay_sessions),
                detail =
                    if (computer != null) {
                        stringResource(R.string.settings_computer_connected, computer)
                    } else {
                        stringResource(R.string.settings_computer_disconnected)
                    },
                symbol = ControlSymbol.CHAT,
                onOpen = onReconnectComputer,
            )
            if (computer != null) {
                SettingsEntry(
                    title = stringResource(campusAction),
                    detail = stringResource(campusStatus ?: R.string.relay_campus_info),
                    symbol = ControlSymbol.CALENDAR,
                    onOpen = { confirmCampus = true },
                )
                SettingsEntry(
                    title = stringResource(R.string.archive_title),
                    detail = stringResource(archiveStatus ?: R.string.archive_off),
                    symbol = ControlSymbol.CHAT,
                    onOpen = { confirmArchive = true },
                )
                SettingsEntry(
                    title = stringResource(R.string.settings_computer_unbind),
                    detail = stringResource(R.string.relay_unlink_warning),
                    symbol = ControlSymbol.CLOSE,
                    onOpen = { confirmUnbind = true },
                )
            }
            SettingsEntry(
                title = stringResource(R.string.campus_reminder_settings),
                detail =
                    stringResource(
                        if (notificationsAllowed) R.string.campus_reminder_settings_hint else R.string.campus_reminder_enable,
                    ),
                symbol = ControlSymbol.CALENDAR,
                onOpen = onReminderNotifications,
            )
            if (notificationsAllowed && !exactRemindersAllowed) {
                SettingsEntry(
                    title = stringResource(R.string.campus_reminder_exact),
                    detail = stringResource(R.string.campus_reminder_exact_hint),
                    symbol = ControlSymbol.SETTINGS,
                    onOpen = onExactReminders,
                )
            }
        }
    }
    if (confirmArchive && computer != null) {
        var text by remember { mutableStateOf(archiveProfile.orEmpty()) }
        Dialog(onDismissRequest = { confirmArchive = false }) {
            Column(
                Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.panel)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EncoText(stringResource(R.string.settings_computer_connected, computer), size = 18.sp, weight = FontWeight.SemiBold)
                EncoText(stringResource(R.string.archive_info))
                ModelField(R.string.archive_profile, text, { text = it }, enabled = true)
                val action = if (archiveProfile == null) R.string.archive_enable else R.string.archive_save
                UnbindAction(action, primary = true, modifier = Modifier.fillMaxWidth()) {
                    confirmArchive = false
                    onArchive(text.trim())
                }
                if (archiveProfile != null) {
                    UnbindAction(R.string.archive_disable, primary = false, modifier = Modifier.fillMaxWidth()) {
                        confirmArchive = false
                        onArchive(null)
                    }
                }
                UnbindAction(R.string.relay_cancel, primary = false, modifier = Modifier.fillMaxWidth()) { confirmArchive = false }
            }
        }
    }
    if (confirmCampus && computer != null) {
        Dialog(onDismissRequest = { confirmCampus = false }) {
            Column(
                Modifier.clip(RoundedCornerShape(22.dp)).background(colors.panel).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EncoText(stringResource(R.string.settings_computer_connected, computer), size = 18.sp, weight = FontWeight.SemiBold)
                EncoText(stringResource(if (campusEnabled) R.string.relay_campus_disable else R.string.relay_campus_info))
                UnbindAction(campusAction, primary = true, modifier = Modifier.fillMaxWidth()) {
                    confirmCampus = false
                    onToggleCampus()
                }
                UnbindAction(R.string.relay_cancel, primary = false, modifier = Modifier.fillMaxWidth()) { confirmCampus = false }
            }
        }
    }
    if (confirmUnbind) {
        Dialog(onDismissRequest = { confirmUnbind = false }) {
            Column(
                Modifier.clip(RoundedCornerShape(22.dp)).background(colors.panel).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EncoText(stringResource(R.string.settings_computer_unbind), size = 20.sp, weight = FontWeight.SemiBold)
                EncoText(stringResource(R.string.relay_unlink_warning), size = 14.sp, color = colors.muted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UnbindAction(R.string.relay_cancel, primary = false, modifier = Modifier.weight(1f)) { confirmUnbind = false }
                    UnbindAction(R.string.settings_computer_unbind, primary = true, modifier = Modifier.weight(1f)) {
                        confirmUnbind = false
                        onUnbindComputer()
                    }
                }
            }
        }
    }
}

/** 解绑确认框里的按钮。 */
@Composable
private fun UnbindAction(
    label: Int,
    primary: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) colors.accent else colors.inset)
            .pressScale(interaction = interaction)
            .clickable(interactionSource = interaction, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(
            stringResource(label),
            color = if (primary) colors.onAccent else colors.text,
            weight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SettingsEntry(
    title: String,
    detail: String,
    symbol: ControlSymbol,
    onOpen: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.panel)
            .pressScale(interaction = interaction)
            .clickable(
                interactionSource = interaction,
                role = Role.Button,
                onClick = onOpen,
            ).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier.size(36.dp).background(colors.accentTint, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ControlIcon(symbol, Modifier.size(18.dp), colors.accent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            EncoText(title, weight = FontWeight.SemiBold, size = 16.sp)
            EncoText(detail, color = colors.muted, size = 12.sp)
        }
        ControlIcon(ControlSymbol.NEXT, Modifier.size(16.dp), colors.muted)
    }
}
