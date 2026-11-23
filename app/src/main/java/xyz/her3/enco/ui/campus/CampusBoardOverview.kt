package xyz.her3.enco.ui.campus

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardGroup
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.campus.CampusOverview
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun CampusBoardOverview(
    overview: CampusOverview,
    requestedSection: CampusCardScope?,
    onSectionShown: () -> Unit,
    renderCard: @Composable (CampusCard, Boolean) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requestedSection) {
        if (requestedSection != null) {
            requester.bringIntoView()
            onSectionShown()
        }
    }
    val headingModifier = Modifier.bringIntoViewRequester(requester)
    val schedule: @Composable (Modifier) -> Unit = { modifier ->
        OverviewPanel(
            R.string.campus_board_important_dates,
            CampusCardTone.SCHEDULE,
            ControlSymbol.CALENDAR,
            modifier.heightIn(min = 132.dp),
            headingModifier.takeIf { requestedSection == CampusCardScope.SCHEDULE } ?: Modifier,
        ) {
            if (overview.importantDates.isEmpty()) OverviewEmpty(R.string.campus_board_empty_dates)
            for (card in overview.importantDates) key(card.id) { renderCard(card, false) }
        }
    }
    val inbox: @Composable (Modifier) -> Unit = { modifier ->
        OverviewPanel(
            R.string.campus_board_parcels,
            CampusCardTone.INBOX,
            ControlSymbol.LAYERS,
            modifier.heightIn(min = 108.dp),
            headingModifier.takeIf { requestedSection == CampusCardScope.PARCEL } ?: Modifier,
        ) {
            if (overview.inbox.isEmpty()) OverviewEmpty(R.string.campus_board_empty_parcels)
            for (card in overview.inbox) key(card.id) { renderCard(card, false) }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 330.dp || fontScale > 1.5f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    schedule(Modifier.fillMaxWidth())
                    inbox(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    schedule(Modifier.weight(.60f))
                    inbox(Modifier.weight(.40f))
                }
            }
        }
        OverviewPanel(
            R.string.campus_board_tasks,
            CampusCardTone.TASK,
            ControlSymbol.CHECK,
            Modifier.heightIn(min = 108.dp),
            headingModifier.takeIf { requestedSection == CampusCardScope.TASK } ?: Modifier,
        ) {
            if (overview.tasks.isEmpty()) {
                OverviewEmpty(R.string.campus_empty_title)
                OverviewEmpty(R.string.campus_empty_hint)
            }
            for (group in listOf(CampusCardGroup.TODAY, CampusCardGroup.WEEK, CampusCardGroup.LATER, CampusCardGroup.INBOX)) {
                val cards = overview.tasks[group] ?: continue
                val title = if (group == CampusCardGroup.INBOX) R.string.campus_board_unscheduled else group.label
                EncoText(
                    stringResource(title),
                    Modifier.padding(start = 2.dp, top = 4.dp),
                    size = 12.sp,
                    color = CampusCardTone.TASK.palette().ink,
                    weight = FontWeight.SemiBold,
                )
                for (card in cards) key(card.id) { renderCard(card, true) }
            }
        }
    }
}

@Composable
private fun OverviewPanel(
    title: Int,
    tone: CampusCardTone,
    icon: ControlSymbol,
    modifier: Modifier = Modifier,
    heading: Modifier = Modifier,
    body: @Composable () -> Unit,
) {
    val colors = LocalEncoColors.current
    val palette = tone.palette()
    val surface = lerp(colors.panel, palette.surface, .55f)
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(surface, shape)
            .border(1.dp, lerp(surface, palette.outline, .82f), shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            heading.padding(start = 2.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControlIcon(icon, Modifier.size(17.dp), palette.ink)
            EncoText(stringResource(title), Modifier.weight(1f).semantics { heading() }, size = 17.sp, weight = FontWeight.Bold)
        }
        body()
    }
}

@Composable
private fun OverviewEmpty(label: Int) {
    EncoText(stringResource(label), Modifier.padding(start = 2.dp), size = 13.sp, color = LocalEncoColors.current.muted)
}
