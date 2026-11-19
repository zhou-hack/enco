package xyz.her3.enco.ui.campus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardGroup
import xyz.her3.enco.core.campus.CampusOverview
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun CampusBoardOverview(
    overview: CampusOverview,
    minHeight: Dp,
    renderCard: @Composable (CampusCard, Boolean) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val schedule: @Composable (Modifier) -> Unit = { modifier ->
        OverviewPanel(R.string.campus_board_important_dates, modifier.heightIn(min = 149.dp)) {
            if (overview.importantDates.isEmpty()) OverviewEmpty(R.string.campus_board_empty_dates)
            for (card in overview.importantDates) key(card.id) { renderCard(card, false) }
        }
    }
    val tasks: @Composable (Dp) -> Unit = { height ->
        OverviewPanel(R.string.campus_board_tasks, Modifier.heightIn(min = maxOf(148.dp, height))) {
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
                    color = LocalEncoColors.current.accent,
                    weight = FontWeight.SemiBold,
                )
                for (card in cards) key(card.id) { renderCard(card, true) }
            }
        }
    }
    val supporting: @Composable (Modifier, Dp) -> Unit = { modifier, height ->
        val panelHeight = (height - 10.dp).coerceAtLeast(0.dp)
        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tasks(panelHeight * .58f)
            OverviewPanel(R.string.campus_inbox, Modifier.heightIn(min = maxOf(118.dp, panelHeight * .42f))) {
                if (overview.inbox.isEmpty()) OverviewEmpty(R.string.campus_board_empty_inbox)
                for (card in overview.inbox) key(card.id) { renderCard(card, false) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 330.dp || fontScale > 1.5f) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                schedule(Modifier.fillMaxWidth())
                supporting(Modifier.fillMaxWidth(), 0.dp)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                schedule(Modifier.weight(.60f).fillMaxHeight())
                supporting(Modifier.weight(.40f), minHeight)
            }
        }
    }
}

@Composable
private fun OverviewPanel(
    title: Int,
    modifier: Modifier = Modifier,
    body: @Composable () -> Unit,
) {
    val colors = LocalEncoColors.current
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.panel.copy(alpha = .55f), RoundedCornerShape(18.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EncoText(
            stringResource(title),
            Modifier.padding(start = 2.dp, bottom = 2.dp).semantics { heading() },
            size = 16.sp,
            weight = FontWeight.Bold,
        )
        body()
    }
}

@Composable
private fun OverviewEmpty(label: Int) {
    EncoText(stringResource(label), Modifier.padding(start = 2.dp), size = 12.sp, color = LocalEncoColors.current.muted)
}
