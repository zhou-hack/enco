package xyz.her3.enco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun EncoSettingsPage(
    model: String,
    onModels: () -> Unit,
    onPhone: () -> Unit,
) {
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
                title = stringResource(R.string.screen_control_title),
                detail = stringResource(R.string.enco_settings_phone_hint),
                symbol = ControlSymbol.PHONE,
                onOpen = onPhone,
            )
        }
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
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.panel)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(14.dp),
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
