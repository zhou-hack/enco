package xyz.her3.enco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.floatingSurface

@Composable
internal fun PreviewPanel(
    title: Int,
    icon: ControlSymbol,
    modifier: Modifier,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalEncoColors.current
    Column(
        modifier
            .floatingSurface(RoundedCornerShape(22.dp))
            .then(if (footer == null) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ControlIcon(icon, Modifier.size(17.dp), colors.accent)
            EncoText(stringResource(title), size = 14.sp, weight = FontWeight.SemiBold, color = colors.accent)
        }
        if (footer == null) {
            content()
        } else {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                content = content,
            )
            footer()
        }
    }
}

@Composable
internal fun PreviewAction(
    label: Int,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (primary && enabled) colors.accent else colors.inset)
            .pressScale(enabled = enabled, interaction = interaction)
            .clickable(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ).heightIn(min = 44.dp)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val color = if (primary && enabled) colors.onAccent else colors.text
        EncoText(stringResource(label), color = color, size = 13.sp, weight = FontWeight.SemiBold)
    }
}
