package xyz.her3.enco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import xyz.her3.enco.R
import xyz.her3.enco.device.service.PhoneTaskStatus
import xyz.her3.enco.device.shizuku.ShizukuStatus
import xyz.her3.enco.device.stage.PrivilegedTransport
import xyz.her3.enco.ui.chat.ChatIconButton
import xyz.her3.enco.ui.motion.appearScale
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoBackdrop
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

@Composable
internal fun EncoHome(
    status: ShizukuStatus,
    overlayAllowed: Boolean,
    notificationsAllowed: Boolean,
    accessibilityReady: Boolean,
    taskReady: Boolean,
    legacyPhoneControl: Boolean,
    privilegedTransport: PrivilegedTransport,
    wirelessPaired: Boolean,
    wirelessConnected: Boolean,
    wirelessResult: Int?,
    onOpenWirelessSettings: () -> Unit,
    onPairWireless: (String, Int?) -> Unit,
    onSetWirelessPort: (Int) -> Unit,
    autoEnableWireless: Boolean,
    onToggleAutoEnableWireless: (Boolean) -> Unit,
    recoverAccessibility: Boolean,
    accessibilityRecoveryGranted: Boolean,
    onToggleAccessibilityRecovery: () -> Unit,
    screenPreview: String?,
    onReadScreen: () -> Unit,
    onDismissScreenPreview: () -> Unit,
    onChangeControlMode: () -> Unit,
    onChangeTransport: () -> Unit,
    permissionsGranting: Boolean,
    onOpenChat: () -> Unit,
    onOpenShizuku: () -> Unit,
    onRetry: () -> Unit,
    onGrantPermissions: () -> Unit,
    onOverlaySettings: () -> Unit,
    onNotificationSettings: () -> Unit,
    onAccessibilitySettings: () -> Unit,
    onOpenScreenControl: () -> Unit,
    task: PhoneTaskStatus,
    modelReady: Boolean,
    onStartTask: (String) -> Unit,
    onStopTask: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val connected = status == ShizukuStatus.CONNECTED
    val ready = overlayAllowed && (connected || accessibilityReady)
    val groupShape = RoundedCornerShape(22.dp)
    var wirelessSetup by remember { mutableStateOf(false) }

    EncoBackdrop {
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChatIconButton(ControlSymbol.BACK, R.string.campus_detail_back, onClick = onOpenChat)
                StatusLabel(
                    if (taskReady) R.string.screen_control_ready else R.string.screen_control_setup_needed,
                    taskReady,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EncoText(stringResource(R.string.screen_control_title), size = 27.sp, weight = FontWeight.Bold)
                EncoText(stringResource(R.string.screen_control_description), color = colors.muted)
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(groupShape)
                        .background(colors.panel)
                        .clickable(enabled = ready && !task.running, role = Role.Button, onClick = onOpenScreenControl)
                        .heightIn(min = 62.dp)
                        .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier.size(31.dp).background(colors.accentTint, RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    ControlIcon(ControlSymbol.CAPTURE, Modifier.size(17.dp), colors.accent)
                }
                EncoText(
                    stringResource(R.string.screen_control_open),
                    modifier = Modifier.weight(1f),
                    color = if (ready) colors.text else colors.muted,
                    weight = FontWeight.SemiBold,
                )
                ControlIcon(ControlSymbol.NEXT, Modifier.size(18.dp), if (ready) colors.accent else colors.muted)
            }
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                EncoText(
                    stringResource(R.string.screen_control_setup),
                    modifier = Modifier.padding(start = 4.dp),
                    size = 13.sp,
                    color = colors.muted,
                    weight = FontWeight.SemiBold,
                )
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(colors.panel, groupShape)
                            .padding(horizontal = 14.dp, vertical = 2.dp),
                ) {
                    PermissionRow(
                        ControlSymbol.LAYERS,
                        R.string.phone_control_mode,
                        if (legacyPhoneControl) R.string.phone_control_legacy else R.string.phone_control_accessibility_first,
                        taskReady,
                        if (task.running) null else R.string.phone_control_change,
                        if (task.running) null else onChangeControlMode,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    PermissionRow(
                        ControlSymbol.LINK,
                        R.string.phone_control_transport,
                        when (privilegedTransport) {
                            PrivilegedTransport.AUTO -> R.string.phone_control_transport_auto
                            PrivilegedTransport.SHIZUKU -> R.string.shizuku_title
                            PrivilegedTransport.WIRELESS_ADB -> R.string.phone_control_wireless
                            PrivilegedTransport.OFF -> R.string.phone_control_transport_off
                        },
                        when (privilegedTransport) {
                            PrivilegedTransport.AUTO -> connected || wirelessConnected
                            PrivilegedTransport.SHIZUKU -> connected
                            PrivilegedTransport.WIRELESS_ADB -> wirelessConnected
                            PrivilegedTransport.OFF -> false
                        },
                        if (task.running) null else R.string.phone_control_change,
                        if (task.running) null else onChangeTransport,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    PermissionRow(
                        ControlSymbol.LINK,
                        R.string.phone_control_wireless,
                        wirelessResult ?: if (wirelessPaired) R.string.phone_control_paired else R.string.phone_control_unpaired,
                        wirelessPaired,
                        if (task.running) null else R.string.phone_control_wireless_setup,
                        if (task.running) {
                            null
                        } else {
                            { wirelessSetup = true }
                        },
                    )
                    val wirelessConnectionLabel =
                        if (wirelessConnected) R.string.phone_control_wireless_connected else R.string.phone_control_wireless_disconnected
                    EncoText(
                        stringResource(wirelessConnectionLabel),
                        color = colors.muted,
                        size = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    val (actionLabel, action) =
                        when (status) {
                            ShizukuStatus.STOPPED, ShizukuStatus.UPDATE_REQUIRED, ShizukuStatus.MANAGE_PERMISSION -> {
                                R.string.shizuku_open to onOpenShizuku
                            }

                            ShizukuStatus.NEED_PERMISSION -> {
                                R.string.shizuku_grant to onRetry
                            }

                            ShizukuStatus.CONNECTION_FAILED -> {
                                R.string.shizuku_retry to onRetry
                            }

                            else -> {
                                null to null
                            }
                        }
                    PermissionRow(ControlSymbol.LINK, R.string.shizuku_title, status.message, connected, actionLabel, action)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    PermissionRow(
                        ControlSymbol.LAYERS,
                        R.string.screen_control_overlay,
                        if (overlayAllowed) R.string.screen_control_overlay_ready else R.string.screen_control_permission,
                        overlayAllowed,
                        if (overlayAllowed) null else R.string.screen_control_overlay_grant,
                        if (overlayAllowed) null else onOverlaySettings,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    PermissionRow(
                        ControlSymbol.CHAT,
                        R.string.screen_control_notifications,
                        if (notificationsAllowed) {
                            R.string.screen_control_notifications_ready
                        } else {
                            R.string.screen_control_notifications_permission
                        },
                        notificationsAllowed,
                        if (notificationsAllowed) null else R.string.screen_control_notification_settings,
                        if (notificationsAllowed) null else onNotificationSettings,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    PermissionRow(
                        ControlSymbol.CAPTURE,
                        R.string.screen_capture_accessibility_title,
                        if (accessibilityReady) {
                            R.string.screen_control_accessibility_ready
                        } else {
                            R.string.screen_control_accessibility_permission
                        },
                        accessibilityReady,
                        when {
                            !accessibilityReady -> R.string.screen_control_accessibility_settings
                            !task.running -> R.string.phone_control_read_screen
                            else -> null
                        },
                        if (accessibilityReady) onReadScreen else onAccessibilitySettings,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    val recoveryChannelReady =
                        when (privilegedTransport) {
                            PrivilegedTransport.AUTO -> connected || wirelessPaired
                            PrivilegedTransport.SHIZUKU -> connected
                            PrivilegedTransport.WIRELESS_ADB -> wirelessPaired
                            PrivilegedTransport.OFF -> false
                        }
                    val canToggleRecovery = recoverAccessibility || accessibilityRecoveryGranted || recoveryChannelReady
                    PermissionRow(
                        ControlSymbol.LINK,
                        R.string.phone_control_recovery,
                        when {
                            recoverAccessibility && accessibilityRecoveryGranted -> R.string.phone_control_recovery_on
                            accessibilityRecoveryGranted -> R.string.phone_control_recovery_off
                            else -> R.string.phone_control_recovery_needs_permission
                        },
                        recoverAccessibility && accessibilityRecoveryGranted,
                        when {
                            !canToggleRecovery -> null
                            recoverAccessibility -> R.string.phone_control_recovery_disable
                            else -> R.string.phone_control_recovery_enable
                        },
                        if (canToggleRecovery) onToggleAccessibilityRecovery else null,
                    )
                }
                if (connected && (!overlayAllowed || !notificationsAllowed || !accessibilityReady)) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (permissionsGranting) colors.inset else colors.accent)
                                .clickable(enabled = !permissionsGranting, role = Role.Button, onClick = onGrantPermissions)
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        EncoText(
                            stringResource(
                                if (permissionsGranting) R.string.screen_control_granting else R.string.screen_control_grant_all,
                            ),
                            color = if (permissionsGranting) colors.muted else colors.onAccent,
                            weight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            PhoneTaskCard(task, taskReady && modelReady, onStartTask, onStopTask)
        }
    }
    if (wirelessSetup) {
        WirelessSetupDialog(
            onDismiss = { wirelessSetup = false },
            onOpenWirelessSettings = onOpenWirelessSettings,
            onPair = { code, port ->
                onPairWireless(code, port)
                wirelessSetup = false
            },
            onSetPort = { port ->
                onSetWirelessPort(port)
                wirelessSetup = false
            },
            autoEnableWireless = autoEnableWireless,
            canAutoEnableWireless = accessibilityRecoveryGranted && wirelessPaired,
            onToggleAutoEnableWireless = onToggleAutoEnableWireless,
        )
    }
    if (screenPreview != null) {
        Dialog(onDismissRequest = onDismissScreenPreview) {
            Column(
                Modifier
                    .appearScale()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.panel)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EncoText(stringResource(R.string.phone_control_read_screen), weight = FontWeight.SemiBold)
                EncoText(screenPreview, color = colors.muted)
            }
        }
    }
}

@Composable
private fun WirelessSetupDialog(
    onDismiss: () -> Unit,
    onOpenWirelessSettings: () -> Unit,
    onPair: (String, Int?) -> Unit,
    onSetPort: (Int) -> Unit,
    autoEnableWireless: Boolean,
    canAutoEnableWireless: Boolean,
    onToggleAutoEnableWireless: (Boolean) -> Unit,
) {
    val colors = LocalEncoColors.current
    var code by remember { mutableStateOf("") }
    var pairingPort by remember { mutableStateOf("") }
    var connectionPort by remember { mutableStateOf("") }
    var autoEnable by remember(autoEnableWireless) { mutableStateOf(autoEnableWireless) }
    val validPairPort = pairingPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val validConnectionPort = connectionPort.toIntOrNull()?.takeIf { it in 1..65535 }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .appearScale()
                .clip(RoundedCornerShape(22.dp))
                .background(colors.panel)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EncoText(stringResource(R.string.phone_control_wireless), size = 20.sp, weight = FontWeight.SemiBold)
            EncoText(stringResource(R.string.phone_control_wireless_guide), size = 13.sp, color = colors.muted)
            WirelessSetupAction(R.string.phone_control_open_wireless, onClick = onOpenWirelessSettings)
            WirelessSetupField(R.string.phone_control_pairing_code, code, { code = it.take(12) }, secret = true)
            WirelessSetupField(R.string.phone_control_pairing_port, pairingPort, { pairingPort = it.filter(Char::isDigit).take(5) })
            val canPair = code.count(Char::isDigit) == 6 && (pairingPort.isBlank() || validPairPort != null)
            WirelessSetupAction(R.string.phone_control_pair, canPair) {
                onPair(code, validPairPort)
            }
            WirelessSetupField(
                R.string.phone_control_connection_port,
                connectionPort,
                { connectionPort = it.filter(Char::isDigit).take(5) },
            )
            WirelessSetupAction(R.string.phone_control_save_port, validConnectionPort != null) { validConnectionPort?.let(onSetPort) }
            if (canAutoEnableWireless || autoEnable) {
                WirelessSetupAction(if (autoEnable) R.string.phone_control_stop_auto_wireless else R.string.phone_control_auto_wireless) {
                    autoEnable = !autoEnable
                    onToggleAutoEnableWireless(autoEnable)
                }
            }
        }
    }
}

@Composable
private fun WirelessSetupField(
    label: Int,
    value: String,
    onChange: (String) -> Unit,
    secret: Boolean = false,
) {
    val colors = LocalEncoColors.current
    val text = stringResource(label)
    EncoText(text, color = colors.muted, size = 12.sp)
    BasicTextField(
        value,
        onChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = text }
                .background(colors.inset, RoundedCornerShape(10.dp))
                .padding(10.dp),
        textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.accent),
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    )
}

@Composable
private fun WirelessSetupAction(
    label: Int,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Box(
        Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        EncoText(stringResource(label), color = if (enabled) colors.accent else colors.muted, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun PhoneTaskCard(
    task: PhoneTaskStatus,
    ready: Boolean,
    onStart: (String) -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val shape = RoundedCornerShape(22.dp)
    var goal by rememberSaveable { mutableStateOf("") }
    val placeholder = stringResource(R.string.phone_task_placeholder)
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.panel, shape)
                .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EncoText(stringResource(R.string.phone_task_title), size = 17.sp, weight = FontWeight.SemiBold)
        EncoText(stringResource(R.string.phone_task_description), color = colors.muted, size = 12.sp)
        BasicTextField(
            value = goal,
            onValueChange = { goal = it.take(500) },
            enabled = !task.running,
            maxLines = 3,
            textStyle = TextStyle(color = colors.text, fontSize = 14.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.inset, RoundedCornerShape(12.dp))
                    .semantics { contentDescription = placeholder }
                    .padding(12.dp),
            decorationBox = { input ->
                Box {
                    if (goal.isEmpty()) EncoText(placeholder, color = colors.muted)
                    input()
                }
            },
        )
        val enabled = task.running || (ready && goal.isNotBlank())
        Box(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (enabled) colors.accent else colors.inset)
                    .pressScale(enabled = enabled, interaction = interaction)
                    .clickable(
                        interactionSource = interaction,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = { if (task.running) onStop() else onStart(goal) },
                    ).heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            EncoText(
                stringResource(if (task.running) R.string.phone_task_stop else R.string.phone_task_start),
                color = if (enabled) colors.onAccent else colors.muted,
                weight = FontWeight.SemiBold,
            )
        }
        if (!ready && task.message == R.string.phone_task_idle) {
            EncoText(stringResource(R.string.phone_task_setup), color = colors.muted, size = 12.sp)
        } else if (task.message != R.string.phone_task_idle) {
            EncoText(task.statusText(), color = colors.muted)
            if (task.detail.isNotBlank()) EncoText(task.detail)
        }
    }
}

@Composable
private fun StatusLabel(
    label: Int,
    ready: Boolean,
) {
    val colors = LocalEncoColors.current
    val color = if (ready) colors.positive else colors.muted
    Row(
        modifier =
            Modifier
                .padding(horizontal = 5.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        EncoText(stringResource(label), size = 12.sp, color = color, weight = FontWeight.Medium)
    }
}

@Composable
private fun PermissionRow(
    symbol: ControlSymbol,
    title: Int,
    detail: Int,
    ready: Boolean,
    actionLabel: Int?,
    action: (() -> Unit)?,
) {
    val colors = LocalEncoColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(34.dp)
                    .background(if (ready) colors.positiveTint else colors.inset, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ControlIcon(symbol, Modifier.size(18.dp), if (ready) colors.positive else colors.muted)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            EncoText(stringResource(title), weight = FontWeight.SemiBold)
            EncoText(stringResource(detail), size = 12.sp, color = colors.muted)
            if (actionLabel != null && action != null) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button, onClick = action)
                            .heightIn(min = 48.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    EncoText(stringResource(actionLabel), color = colors.accent, weight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private val ShizukuStatus.message: Int
    get() =
        when (this) {
            ShizukuStatus.CHECKING -> R.string.shizuku_checking
            ShizukuStatus.STOPPED -> R.string.shizuku_stopped
            ShizukuStatus.UPDATE_REQUIRED -> R.string.shizuku_update_required
            ShizukuStatus.NEED_PERMISSION -> R.string.shizuku_needs_permission
            ShizukuStatus.REQUESTING_PERMISSION -> R.string.shizuku_requesting_permission
            ShizukuStatus.MANAGE_PERMISSION -> R.string.shizuku_manage_permission
            ShizukuStatus.CONNECTING -> R.string.shizuku_connecting
            ShizukuStatus.CONNECTED -> R.string.shizuku_connected
            ShizukuStatus.CONNECTION_FAILED -> R.string.shizuku_connection_failed
        }
