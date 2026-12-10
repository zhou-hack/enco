package xyz.her3.enco.ui.campus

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun CampusCardDetailScreen(
    card: CampusCard?,
    state: CampusDetailState,
    boardLoading: Boolean,
    onBack: () -> Unit,
    onGenerate: () -> Unit,
    onToggleItem: ((Int) -> Unit)?,
    onSave: (() -> Unit)?,
) {
    val colors = LocalEncoColors.current
    val today = rememberCampusDate()
    val loading = card != null && state.cardId == card.id && state.loading
    val error = state.error.takeIf { state.cardId == card?.id }
    LaunchedEffect(card?.id) {
        if (card != null && card.document == null) onGenerate()
    }
    EncoContentPage {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ChatIconButton(ControlSymbol.BACK, R.string.campus_detail_back, onClick = onBack)
            EncoText(stringResource(R.string.campus_card_open), Modifier.weight(1f), size = 23.sp, weight = FontWeight.Bold)
        }
        if (card == null) {
            val message = if (boardLoading) R.string.campus_loading else R.string.campus_detail_missing
            EncoText(stringResource(message), color = colors.muted)
        } else {
            val document = card.document
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { CampusCardView(card, today, onToggleItem = onToggleItem) }
                item {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EncoText(
                            stringResource(R.string.campus_detail_ai_title),
                            Modifier.weight(1f),
                            size = 18.sp,
                            weight = FontWeight.Bold,
                        )
                        if (!loading) {
                            val label = if (document == null) R.string.campus_detail_generate else R.string.campus_detail_regenerate
                            DetailAction(label, onGenerate)
                        }
                    }
                    if (loading || error != null) {
                        EncoText(
                            stringResource(error ?: R.string.campus_detail_loading),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            size = 13.sp,
                            color = if (error == null) colors.muted else colors.error,
                        )
                    }
                }
                if (document != null) {
                    item { DetailSection(stringResource(R.string.campus_detail_summary), document.summary) }
                    items(document.sections) { section -> DetailSection(section.title, section.text) }
                }
                if (onSave != null && !loading) item { DetailAction(R.string.campus_chat_save, onSave) }
            }
        }
    }
}

@Composable
private fun DetailSection(
    title: String,
    text: String,
) {
    val colors = LocalEncoColors.current
    Column(
        Modifier.fillMaxWidth().background(colors.panel, RoundedCornerShape(17.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EncoText(title, size = 15.sp, weight = FontWeight.Bold)
        SelectionContainer { EncoText(text, size = 14.sp, color = colors.muted) }
    }
}

@Composable
private fun DetailAction(
    title: Int,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.accentTint)
            .pressScale(interaction = interaction)
            .clickable(
                interactionSource = interaction,
                role = Role.Button,
                onClick = onClick,
            ).heightIn(min = 44.dp)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(stringResource(title), color = colors.accent, size = 13.sp, weight = FontWeight.SemiBold)
    }
}
