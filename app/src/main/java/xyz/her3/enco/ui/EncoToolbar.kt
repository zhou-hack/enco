package xyz.her3.enco.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.ui.theme.EncoBackdrop
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

private val NavigationItemShape = RoundedCornerShape(15.dp)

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
    onSystemNavigationAppearance: (dark: Boolean, coveredByApp: Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val ime = WindowInsets.ime
    val imeSource = WindowInsets.imeAnimationSource
    val imeTarget = WindowInsets.imeAnimationTarget
    val navigationInsets = WindowInsets.navigationBars
    val systemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val bottomInsets = systemInsets.only(WindowInsetsSides.Bottom)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val keyboardVisible by
        remember(ime, systemInsets, density) {
            derivedStateOf { ime.getBottom(density) > systemInsets.getBottom(density) }
        }
    val keyboardTargetVisible by
        remember(imeTarget, systemInsets, density) {
            derivedStateOf { imeTarget.getBottom(density) > systemInsets.getBottom(density) }
        }
    val showNavigation = active != null && !keyboardTargetVisible
    val systemDark = isSystemInDarkTheme()
    val navigationColors = LocalEncoColors.current.navigation
    val systemNavigationOnSide by
        remember(navigationInsets, density, layoutDirection) {
            derivedStateOf {
                navigationInsets.getLeft(density, layoutDirection) > 0 || navigationInsets.getRight(density, layoutDirection) > 0
            }
        }
    // 横屏时 Android 可能把三键导航移到侧边，底部背景只覆盖底边的系统栏。
    val coversSystemNavigation = showNavigation && !systemNavigationOnSide
    val applyNavigationAppearance by rememberUpdatedState(onSystemNavigationAppearance)
    LaunchedEffect(coversSystemNavigation, systemDark) {
        applyNavigationAppearance(systemDark, coversSystemNavigation)
    }
    EncoBackdrop {
        Layout(
            modifier =
                Modifier
                    .fillMaxSize()
                    .preferredFrameRate(FrameRateCategory.High),
            content = {
                Box(Modifier.consumeWindowInsets(bottomInsets).then(if (pageHandlesIme) Modifier else Modifier.consumeWindowInsets(ime))) {
                    content()
                }
                if (active != null && showNavigation) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    // 跟随键盘的退场进度，在系统输入法动画结束时同时到位。
                                    val bottom = systemInsets.getBottom(this)
                                    val start = (imeSource.getBottom(this) - bottom).coerceAtLeast(1)
                                    val covered = (ime.getBottom(this) - bottom).coerceIn(0, start) / start.toFloat()
                                    alpha = 1f - covered
                                    translationY = 12.dp.toPx() * covered
                                }.background(navigationColors.backdrop)
                                .windowInsetsPadding(systemInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                        contentAlignment = Alignment.Center,
                    ) {
                        EncoToolbar(active, enabled = !keyboardVisible, onTab, voiceButton)
                    }
                }
            },
        ) { children, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val toolbar = children.getOrNull(1)?.measure(Constraints(maxWidth = width, maxHeight = height))
            val bottomHeight = toolbar?.height ?: bottomInsets.getBottom(this)
            val keyboardHeight = if (pageHandlesIme) 0 else ime.getBottom(this)
            val pageHeight = (height - maxOf(bottomHeight, keyboardHeight)).coerceAtLeast(0)
            val page = children.first().measure(Constraints.fixed(width, pageHeight))
            layout(width, height) {
                page.place(0, 0)
                toolbar?.place(0, height - toolbar.height)
            }
        }
    }
}

@Composable
private fun EncoToolbar(
    active: EncoTab,
    enabled: Boolean,
    onTab: (EncoTab) -> Unit,
    voiceButton: @Composable (Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current.navigation
    BoxWithConstraints(Modifier.widthIn(max = 468.dp).fillMaxWidth()) {
        val margin = if (maxWidth < 300.dp) 8.dp else 16.dp
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = margin, vertical = 6.dp)
                .background(colors.surface, RoundedCornerShape(24.dp))
                .selectableGroup()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarTab(Modifier.weight(1f), EncoTab.HOME, active, enabled, onTab)
            ToolbarTab(Modifier.weight(1f), EncoTab.COURSE, active, enabled, onTab)
            Box(Modifier.weight(1f)) { voiceButton(enabled) }
            ToolbarTab(Modifier.weight(1f), EncoTab.CHAT, active, enabled, onTab)
            ToolbarTab(Modifier.weight(1f), EncoTab.SETTINGS, active, enabled, onTab)
        }
    }
}

@Composable
internal fun EncoVoiceButton(
    enabled: Boolean,
    phase: VoiceInputPhase,
    onStart: () -> Boolean,
    onEnd: (Boolean) -> Unit,
) {
    val recording = phase == VoiceInputPhase.RECORDING
    val label =
        stringResource(
            when (phase) {
                VoiceInputPhase.IDLE -> R.string.campus_open_voice
                VoiceInputPhase.RECORDING -> R.string.voice_finish_recording
                VoiceInputPhase.TRANSCRIBING -> R.string.voice_cancel_transcription
                VoiceInputPhase.CALIBRATING -> R.string.voice_cancel_calibration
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

            VoiceInputPhase.TRANSCRIBING, VoiceInputPhase.CALIBRATING -> {
                onEnd(false)
            }
        }
        Unit
    }
    val currentClick by rememberUpdatedState(onClick)
    val startHold by rememberUpdatedState { recording || (phase == VoiceInputPhase.IDLE && onStart()) }
    val finishHold by rememberUpdatedState(onEnd)
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val keyPressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    var touchPressed by remember { mutableStateOf(false) }
    val status =
        when (phase) {
            VoiceInputPhase.IDLE -> R.string.enco_tab_voice
            VoiceInputPhase.RECORDING -> R.string.voice_recording
            VoiceInputPhase.TRANSCRIBING -> R.string.voice_transcribing
            VoiceInputPhase.CALIBRATING -> R.string.voice_calibrating
        }
    NavigationItem(
        title = status,
        symbol = if (phase == VoiceInputPhase.IDLE) ControlSymbol.MIC else ControlSymbol.STOP,
        highlighted = phase != VoiceInputPhase.IDLE,
        pressedOrFocused = touchPressed || keyPressed || focused,
        enabled = enabled,
        modifier =
            Modifier
                .fillMaxWidth()
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        // 触摸在抬手时结束录音，按钮语义保留键盘和无障碍操作。
                        awaitFirstDown(pass = PointerEventPass.Initial).consume()
                        touchPressed = true
                        try {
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
                        } finally {
                            touchPressed = false
                        }
                    }
                }.combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = label,
                    onLongClickLabel = holdLabel,
                    onLongClick = { startHold() },
                    onClick = onClick,
                ).semantics { contentDescription = label },
    )
}

@Composable
private fun ToolbarTab(
    modifier: Modifier,
    tab: EncoTab,
    active: EncoTab,
    enabled: Boolean,
    onTab: (EncoTab) -> Unit,
) {
    val selected = tab == active
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    NavigationItem(
        title = tab.title,
        symbol = tab.symbol,
        highlighted = selected,
        pressedOrFocused = pressed || focused,
        enabled = enabled,
        modifier =
            modifier.selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Tab,
                onClick = { onTab(tab) },
            ),
    )
}

@Composable
private fun NavigationItem(
    title: Int,
    symbol: ControlSymbol,
    highlighted: Boolean,
    pressedOrFocused: Boolean,
    enabled: Boolean,
    modifier: Modifier,
) {
    val colors = LocalEncoColors.current.navigation
    val foreground =
        when {
            !enabled -> colors.disabledContent
            highlighted || pressedOrFocused -> colors.selectedContent
            else -> colors.mutedContent
        }
    val background by
        animateColorAsState(
            when {
                enabled && pressedOrFocused -> colors.pressed
                highlighted -> colors.selected
                else -> colors.surface
            },
            animationSpec = tween(120),
            label = "navigationBackground",
        )
    Column(
        modifier
            .heightIn(min = 52.dp)
            .clip(NavigationItemShape)
            .background(background)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        ControlIcon(symbol, Modifier.size(22.dp), foreground)
        EncoText(
            stringResource(title),
            size = 10.sp,
            color = foreground,
            weight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
