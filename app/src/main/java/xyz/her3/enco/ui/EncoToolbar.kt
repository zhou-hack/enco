package xyz.her3.enco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.ui.theme.EncoBackdrop
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.glassSurface

internal enum class EncoTab(
    val title: Int,
    val symbol: ControlSymbol,
) {
    HOME(R.string.enco_tab_home, ControlSymbol.HOME),
    COURSE(R.string.enco_tab_course, ControlSymbol.CALENDAR),
    CHAT(R.string.chat_title, ControlSymbol.CHAT),
    SETTINGS(R.string.enco_tab_settings, ControlSymbol.SETTINGS),
}

@Composable
internal fun EncoShell(
    active: EncoTab?,
    onTab: (EncoTab) -> Unit,
    onKeyboard: () -> Unit,
    onVoice: () -> Unit,
    content: @Composable () -> Unit,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    EncoBackdrop {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (active != null && !keyboardVisible) EncoToolbar(active, onTab, onKeyboard, onVoice)
        }
    }
}

@Composable
private fun EncoToolbar(
    active: EncoTab,
    onTab: (EncoTab) -> Unit,
    onKeyboard: () -> Unit,
    onVoice: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val keyboardLabel = stringResource(R.string.campus_open_keyboard)
    val shape = RoundedCornerShape(32.dp)
    Row(
        Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 5.dp)
            .glassSurface(shape)
            .selectableGroup()
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolbarTab(Modifier.weight(1f), EncoTab.HOME, active, onTab)
        ToolbarTab(Modifier.weight(1f), EncoTab.COURSE, active, onTab)
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(22.dp))
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = keyboardLabel,
                    onLongClickLabel = stringResource(R.string.campus_open_voice),
                    onLongClick = onVoice,
                    onClick = onKeyboard,
                ).semantics { contentDescription = keyboardLabel }
                .padding(vertical = 1.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                Modifier
                    .size(39.dp)
                    .background(Brush.verticalGradient(listOf(colors.accent, colors.accent.copy(alpha = .8f))), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                ControlIcon(ControlSymbol.MIC, Modifier.size(20.dp), colors.onAccent)
            }
            EncoText(stringResource(R.string.enco_tab_voice), size = 10.sp, color = colors.text, weight = FontWeight.SemiBold)
        }
        ToolbarTab(Modifier.weight(1f), EncoTab.CHAT, active, onTab)
        ToolbarTab(Modifier.weight(1f), EncoTab.SETTINGS, active, onTab)
    }
}

@Composable
private fun ToolbarTab(
    modifier: Modifier,
    tab: EncoTab,
    active: EncoTab,
    onTab: (EncoTab) -> Unit,
) {
    val colors = LocalEncoColors.current
    val selected = tab == active
    val color = if (selected) colors.accent else colors.text
    val shape = RoundedCornerShape(23.dp)
    Column(
        modifier
            .clip(shape)
            .then(if (selected) Modifier.background(colors.accentTint.copy(alpha = .88f)) else Modifier)
            .selectable(selected = selected, role = Role.Tab, onClick = { onTab(tab) })
            .heightIn(min = 52.dp)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        ControlIcon(tab.symbol, Modifier.size(21.dp), color)
        EncoText(stringResource(tab.title), size = 11.sp, color = color, weight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}
