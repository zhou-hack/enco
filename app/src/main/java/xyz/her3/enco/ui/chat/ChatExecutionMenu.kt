package xyz.her3.enco.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import xyz.her3.enco.R
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.motion.Motion
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.floatingSurface

@Composable
internal fun ChatExecutionMenu(
    computer: Boolean,
    enabled: Boolean,
    onChangeExecution: () -> Unit,
) {
    val colors = LocalEncoColors.current
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val phoneLabel = stringResource(R.string.chat_execution_phone)
    val computerLabel = stringResource(R.string.chat_execution_computer)
    Box {
        Row(
            Modifier
                .floatingSurface()
                .clickable(enabled = enabled, role = Role.Button) { expanded = !expanded }
                .heightIn(min = 44.dp)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EncoText(
                if (computer) computerLabel else phoneLabel,
                size = 12.sp,
                weight = FontWeight.SemiBold,
                color = if (enabled) colors.text else colors.muted,
                maxLines = 1,
            )
            ControlIcon(ControlSymbol.DOWN, Modifier.size(14.dp), colors.muted)
        }
        if (expanded && enabled) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(LocalDensity.current) { 48.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                val shape = RoundedCornerShape(12.dp)
                // 菜单出现时从上方略微落下并淡入。
                // 首次组合时目标值是 0，下一帧才变成 1，动画才会真正播放。
                var shown by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { shown = true }
                val appear by animateFloatAsState(if (shown) 1f else 0f, Motion.appear(), label = "menuAppear")
                Column(
                    Modifier
                        .width(124.dp)
                        .graphicsLayer {
                            alpha = appear
                            translationY = (1f - appear) * -10.dp.toPx()
                            scaleX = .92f + .08f * appear
                            scaleY = .92f + .08f * appear
                            transformOrigin = TransformOrigin(1f, 0f)
                        }.clip(shape)
                        .background(colors.panel)
                        .padding(4.dp),
                ) {
                    listOf(phoneLabel, computerLabel).forEachIndexed { index, label ->
                        val selected = computer == (index == 1)
                        EncoText(
                            label,
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    expanded = false
                                    if (!selected) onChangeExecution()
                                }.padding(horizontal = 12.dp, vertical = 11.dp),
                            color = if (selected) colors.accent else colors.text,
                            weight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}
