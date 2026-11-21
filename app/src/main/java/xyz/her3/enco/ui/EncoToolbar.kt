package xyz.her3.enco.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.ui.theme.EncoBackdrop
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

internal enum class EncoTab(
    val title: Int,
    val symbol: ControlSymbol,
) {
    HOME(R.string.enco_tab_home, ControlSymbol.HOME),
    COURSE(R.string.enco_tab_course, ControlSymbol.CALENDAR),
    CHAT(R.string.chat_title, ControlSymbol.CHAT),
    SETTINGS(R.string.enco_tab_settings, ControlSymbol.SETTINGS),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EncoShell(
    active: EncoTab?,
    pageHandlesIme: Boolean,
    onTab: (EncoTab) -> Unit,
    voiceButton: @Composable (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val ime = WindowInsets.ime
    val imeSource = WindowInsets.imeAnimationSource
    val imeTarget = WindowInsets.imeAnimationTarget
    val systemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val density = LocalDensity.current
    val keyboardVisible by
        remember(ime, systemInsets, density) {
            derivedStateOf { ime.getBottom(density) > systemInsets.getBottom(density) }
        }
    val keyboardTargetVisible by
        remember(imeTarget, systemInsets, density) {
            derivedStateOf { imeTarget.getBottom(density) > systemInsets.getBottom(density) }
        }
    EncoBackdrop {
        Layout(
            modifier =
                Modifier
                    .fillMaxSize()
                    .preferredFrameRate(FrameRateCategory.High)
                    .windowInsetsPadding(systemInsets.only(WindowInsetsSides.Bottom)),
            content = {
                Box(if (pageHandlesIme) Modifier else Modifier.consumeWindowInsets(ime)) { content() }
                if (active != null && !keyboardTargetVisible) {
                    EncoToolbar(
                        modifier =
                            Modifier.graphicsLayer {
                                // 跟随键盘的退场进度，在系统输入法动画结束时同时到位。
                                val bottom = systemInsets.getBottom(this)
                                val start = (imeSource.getBottom(this) - bottom).coerceAtLeast(1)
                                val covered = (ime.getBottom(this) - bottom).coerceIn(0, start) / start.toFloat()
                                alpha = 1f - covered
                                translationY = 12.dp.toPx() * covered
                            },
                        active = active,
                        enabled = !keyboardVisible,
                        onTab = onTab,
                        voiceButton = voiceButton,
                    )
                }
            },
        ) { children, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val toolbar = children.getOrNull(1)?.measure(Constraints(maxWidth = width, maxHeight = height))
            val toolbarHeight = toolbar?.height ?: 0
            val keyboardHeight = if (pageHandlesIme) 0 else ime.getBottom(this) - systemInsets.getBottom(this)
            val pageHeight = (height - maxOf(toolbarHeight, keyboardHeight)).coerceAtLeast(0)
            val page = children.first().measure(Constraints.fixed(width, pageHeight))
            layout(width, height) {
                page.place(0, 0)
                toolbar?.place((width - toolbar.width) / 2, height - toolbar.height)
            }
        }
    }
}

@Composable
private fun EncoToolbar(
    modifier: Modifier,
    active: EncoTab,
    enabled: Boolean,
    onTab: (EncoTab) -> Unit,
    voiceButton: @Composable (Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .widthIn(max = 468.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .background(colors.panel.copy(alpha = .94f), shape)
            .border(1.dp, colors.line.copy(alpha = .76f), shape)
            .selectableGroup()
            .padding(horizontal = 5.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolbarTab(Modifier.weight(1f), EncoTab.HOME, active, enabled, onTab)
        ToolbarTab(Modifier.weight(1f), EncoTab.COURSE, active, enabled, onTab)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            voiceButton(enabled)
        }
        ToolbarTab(Modifier.weight(1f), EncoTab.CHAT, active, enabled, onTab)
        ToolbarTab(Modifier.weight(1f), EncoTab.SETTINGS, active, enabled, onTab)
    }
}

@Composable
internal fun EncoVoiceButton(
    enabled: Boolean,
    phase: VoiceInputPhase,
    onStart: () -> Boolean,
    onEnd: (Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current
    val recording = phase == VoiceInputPhase.RECORDING
    val label =
        stringResource(
            when (phase) {
                VoiceInputPhase.IDLE -> R.string.campus_open_voice
                VoiceInputPhase.RECORDING -> R.string.voice_finish_recording
                VoiceInputPhase.TRANSCRIBING -> R.string.voice_cancel_transcription
            },
        )
    val holdLabel = stringResource(R.string.voice_hold_to_record)
    val onClick = {
        when (phase) {
            VoiceInputPhase.IDLE -> {
                onStart()
            }

            VoiceInputPhase.RECORDING -> {
                onEnd(true)
            }

            VoiceInputPhase.TRANSCRIBING -> {
                onEnd(false)
            }
        }
        Unit
    }
    val currentClick by rememberUpdatedState(onClick)
    val startHold by rememberUpdatedState { recording || (phase == VoiceInputPhase.IDLE && onStart()) }
    val finishHold by rememberUpdatedState(onEnd)
    val haptics = LocalHapticFeedback.current
    val background = if (recording) colors.error else colors.accent
    val foreground = if (recording) colors.panel else colors.onAccent
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(17.dp))
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    // 触摸在抬手时结束录音，按钮语义保留键盘和无障碍操作。
                    awaitFirstDown(pass = PointerEventPass.Initial).consume()
                    var endedEarly = false
                    val tap =
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation(PointerEventPass.Initial).also { endedEarly = true }
                        }
                    if (endedEarly) {
                        if (tap != null) {
                            tap.consume()
                            currentClick()
                        }
                    } else if (startHold()) {
                        var released = false
                        try {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val up = waitForUpOrCancellation(PointerEventPass.Initial)
                            if (up != null) {
                                up.consume()
                                released = true
                            }
                        } finally {
                            finishHold(released)
                        }
                    }
                }
            }.combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onLongClickLabel = holdLabel,
                onLongClick = { startHold() },
                onClick = onClick,
            ).semantics { contentDescription = label }
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
    ) {
        val symbol = if (phase == VoiceInputPhase.IDLE) ControlSymbol.MIC else ControlSymbol.STOP
        Box(Modifier.size(42.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
            ControlIcon(symbol, Modifier.size(22.dp), foreground)
        }
        val status =
            when (phase) {
                VoiceInputPhase.IDLE -> R.string.enco_tab_voice
                VoiceInputPhase.RECORDING -> R.string.voice_recording
                VoiceInputPhase.TRANSCRIBING -> R.string.voice_transcribing
            }
        EncoText(stringResource(status), maxLines = 1, size = 10.sp, color = background, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun ToolbarTab(
    modifier: Modifier,
    tab: EncoTab,
    active: EncoTab,
    enabled: Boolean,
    onTab: (EncoTab) -> Unit,
) {
    val colors = LocalEncoColors.current
    val selected = tab == active
    val color = if (selected) colors.accent else colors.muted
    val indicator =
        animateColorAsState(
            if (selected) colors.accentTint else colors.accentTint.copy(alpha = 0f),
            animationSpec = tween(140),
            label = "toolbarSelection",
        )
    Column(
        modifier
            .clip(RoundedCornerShape(17.dp))
            .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = { onTab(tab) })
            .heightIn(min = 48.dp)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier
                .size(width = 40.dp, height = 30.dp)
                .drawBehind {
                    val highlightHeight = 25.dp.toPx()
                    drawRoundRect(
                        indicator.value,
                        topLeft = Offset(0f, (size.height - highlightHeight) / 2),
                        size = Size(size.width, highlightHeight),
                        cornerRadius = CornerRadius(highlightHeight / 2),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            ControlIcon(tab.symbol, Modifier.size(19.dp), color)
        }
        EncoText(stringResource(tab.title), size = 10.sp, color = color, weight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}
