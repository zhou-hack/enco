package xyz.her3.enco.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.her3.enco.R
import xyz.her3.enco.ui.motion.Motion
import xyz.her3.enco.ui.theme.EncoBackdrop
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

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
    voicePhase: VoiceInputPhase,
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
                                }.windowInsetsPadding(systemInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                        contentAlignment = Alignment.Center,
                    ) {
                        EncoToolbar(active, enabled = !keyboardVisible, onTab, voiceButton)
                    }
                    if (voicePhase == VoiceInputPhase.RECORDING) VoiceRecordingIndicator()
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
            val recording = children.getOrNull(2)?.measure(Constraints(maxWidth = width, maxHeight = pageHeight))
            layout(width, height) {
                page.place(0, 0)
                toolbar?.place(0, height - toolbar.height)
                recording?.place((width - recording.width) / 2, pageHeight - recording.height)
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
        // 槽位顺序是 主页、课表、语音、聊天、设置，与枚举的声明顺序不同。
        val slot =
            when (active) {
                EncoTab.HOME -> 0
                EncoTab.COURSE -> 1
                EncoTab.CHAT -> 3
                EncoTab.SETTINGS -> 4
            }
        val slide by animateFloatAsState(slot.toFloat(), Motion.selection(), label = "navigationSelection")
        BoxWithConstraints(
            Modifier
                .padding(horizontal = margin, vertical = 6.dp)
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(24.dp))
                .selectableGroup()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            // 选中项的底色是一块在槽位之间滑动的色块。宽度按五个等宽槽位和间距算出，
            // 高度与同一行里的标签相同，所以始终包在工具栏内部。
            val slotWidth = (maxWidth - 8.dp) / 5
            Box(
                Modifier
                    .offset(x = (slotWidth + 2.dp) * slide)
                    .width(slotWidth)
                    .height(52.dp)
                    .clip(NavigationItemShape)
                    .background(colors.selected),
            )
            Row(
                Modifier.fillMaxWidth(),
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
}

@Composable
internal fun EncoVoiceButton(
    enabled: Boolean,
    phase: VoiceInputPhase,
    onStart: () -> Boolean,
    onEnd: (Boolean) -> Unit,
) {
    val recording = phase == VoiceInputPhase.RECORDING
    val cancelLabel =
        when (phase) {
            VoiceInputPhase.TRANSCRIBING -> stringResource(R.string.voice_cancel_transcription)
            VoiceInputPhase.CALIBRATING -> stringResource(R.string.voice_cancel_calibration)
            else -> null
        }
    val canStart by rememberUpdatedState(phase == VoiceInputPhase.IDLE)
    val startHold by rememberUpdatedState(onStart)
    val finishHold by rememberUpdatedState(onEnd)
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    var touchPressed by remember { mutableStateOf(false) }
    val status =
        when (phase) {
            VoiceInputPhase.IDLE -> R.string.voice_hold_to_record
            VoiceInputPhase.RECORDING -> R.string.voice_recording
            VoiceInputPhase.TRANSCRIBING -> R.string.voice_transcribing
            VoiceInputPhase.CALIBRATING -> R.string.voice_calibrating
        }
    val action =
        if (cancelLabel == null) {
            Modifier.semantics(mergeDescendants = true) { role = Role.Button }
        } else {
            Modifier
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = cancelLabel,
                    onClick = { onEnd(false) },
                ).semantics { contentDescription = cancelLabel }
        }
    NavigationItem(
        title = status,
        symbol = if (cancelLabel == null) ControlSymbol.MIC else ControlSymbol.STOP,
        highlighted = phase != VoiceInputPhase.IDLE,
        pressedOrFocused = touchPressed || pressed || focused,
        enabled = enabled,
        recording = recording,
        modifier =
            Modifier
                .fillMaxWidth()
                .pointerInput(enabled, haptics) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Initial)
                        if (!canStart) return@awaitEachGesture
                        down.consume()
                        touchPressed = true
                        try {
                            val held =
                                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                    waitForUpOrCancellation(PointerEventPass.Initial)?.consume()
                                    false
                                } == null
                            if (held && canStart && startHold()) {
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
                }.then(action),
    )
}

@Composable
private fun VoiceRecordingIndicator() {
    val colors = LocalEncoColors.current
    val pulse = rememberInfiniteTransition(label = "voiceRecording")
    val phase by pulse.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Restart),
        label = "voiceWave",
    )
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .widthIn(max = 208.dp)
            .fillMaxWidth()
            .background(colors.positive, RoundedCornerShape(22.dp))
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(Modifier.width(68.dp).height(27.dp)) {
            val barWidth = 4.dp.toPx()
            val spacing = (size.width - barWidth) / 8
            repeat(9) { index ->
                val wave = (sin((phase + index * .16f) * 2 * PI).toFloat() + 1f) / 2f
                val envelope = 1f - abs(index - 4) * .14f
                val height = size.height * (.22f + .78f * wave * envelope)
                drawRoundRect(
                    color = colors.background,
                    topLeft = Offset(index * spacing, (size.height - height) / 2f),
                    size = Size(barWidth, height),
                    cornerRadius = CornerRadius(barWidth / 2),
                )
            }
        }
        EncoText(
            stringResource(R.string.voice_recording),
            size = 16.sp,
            color = colors.background,
            weight = FontWeight.SemiBold,
        )
        EncoText(stringResource(R.string.voice_release_to_transcribe), size = 13.sp, color = colors.background)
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
    recording: Boolean = false,
) {
    val theme = LocalEncoColors.current
    val colors = theme.navigation
    val foreground =
        when {
            !enabled -> colors.disabledContent
            recording -> theme.background
            highlighted || pressedOrFocused -> colors.selectedContent
            else -> colors.mutedContent
        }
    val background by
        animateColorAsState(
            when {
                recording -> theme.positive

                // 选中的底色由工具栏上滑动的那块色块负责，标签自己保持透明。
                else -> Color.Transparent
            },
            animationSpec = Motion.appear(),
            label = "navigationBackground",
        )
    // 按压进度从 0 过渡到 1，缩放跟着它走，松手后由弹簧带回。
    val press by animateFloatAsState(if (pressedOrFocused && enabled) 1f else 0f, Motion.press(), label = "navigationPress")
    Column(
        modifier
            .heightIn(min = 52.dp)
            .clip(NavigationItemShape)
            .background(background)
            // 按下时盖一层比选中色更深的颜色，按在选中项上同样看得到。
            .background(if (enabled) colors.pressed.copy(alpha = press) else Color.Transparent)
            .graphicsLayer {
                val scale = 1f - press * .04f
                scaleX = scale
                scaleY = scale
            }.padding(vertical = 4.dp),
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
