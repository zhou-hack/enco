package xyz.her3.enco.device.overlay

import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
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
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CampusScheduleConflict
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.campus.campusEventTime
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.EncoTheme
import xyz.her3.enco.ui.theme.LocalEncoColors
import xyz.her3.enco.ui.theme.floatingSurface
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal sealed interface ScreenshotScheduleState {
    data object Loading : ScreenshotScheduleState

    data class Preview(
        val card: CampusCard,
        val saving: Boolean = false,
        val failed: Boolean = false,
    ) : ScreenshotScheduleState

    data class Notice(
        val message: Int,
    ) : ScreenshotScheduleState

    data class Saved(
        val card: CampusCard,
        val conflicts: List<CampusScheduleConflict>,
    ) : ScreenshotScheduleState
}

internal class ScreenshotScheduleOverlay(
    private val context: Context,
    accessibilityWindow: Boolean,
    private val onDismiss: () -> Unit,
    private val onConfirm: (CampusCard) -> Unit,
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var view: ComposeView? = null
    private var owner: OverlayContentOwner? = null
    private var hidden = false
    private var maxHeight by mutableStateOf(420.dp)
    var state by mutableStateOf<ScreenshotScheduleState?>(null)
        private set
    private val params =
        WindowManager
            .LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (accessibilityWindow) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                },
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setFitInsetsTypes(0)
                title = context.getString(R.string.screenshot_schedule_title)
            }

    fun show(next: ScreenshotScheduleState): Boolean {
        if (!power.isInteractive || keyguard.isKeyguardLocked) return false
        state = next
        if (view != null) return true
        updatePlacement()
        val compose = ComposeView(context)
        val contentOwner = OverlayContentOwner()
        return try {
            contentOwner.attach(compose)
            compose.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            compose.setContent {
                EncoTheme {
                    state?.let { current ->
                        ScreenshotSchedulePanel(
                            current,
                            Modifier.fillMaxWidth().padding(4.dp).heightIn(max = maxHeight),
                            onDismiss,
                            onConfirm,
                        )
                    }
                }
            }
            windows.addView(compose, params)
            view = compose
            owner = contentOwner
            true
        } catch (error: RuntimeException) {
            Log.w("enco.device", "无法显示截图日程浮层：${error.javaClass.simpleName}")
            contentOwner.close()
            state = null
            false
        }
    }

    fun onConfigurationChanged() {
        updatePlacement()
        view?.let { if (it.isAttachedToWindow) windows.updateViewLayout(it, params) }
    }

    private fun updatePlacement() {
        val metrics = windows.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val density = context.resources.displayMetrics.density
        val margin = (12 * density).roundToInt()
        val availableWidth = metrics.bounds.width() - insets.left - insets.right - margin * 2
        params.width = minOf((440 * density).roundToInt(), availableWidth).coerceAtLeast(1)
        params.x = (insets.left - insets.right) / 2
        params.y = insets.top + margin
        maxHeight = ((metrics.bounds.height() - insets.top - insets.bottom - margin * 2) / density).coerceIn(40f, 420f).dp
    }

    val isVisible: Boolean get() = view?.let { it.isAttachedToWindow && it.visibility == View.VISIBLE } == true

    fun captureBounds() = view?.overlayBounds()

    fun setCaptureHidden(hidden: Boolean) {
        this.hidden = hidden
        val show = !hidden && power.isInteractive && !keyguard.isKeyguardLocked
        params.alpha = if (show) 1f else 0f
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or (if (show) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        view?.let {
            it.visibility = if (show) View.VISIBLE else View.INVISIBLE
            if (it.isAttachedToWindow) windows.updateViewLayout(it, params)
        }
    }

    fun close() {
        view?.let { if (it.isAttachedToWindow) windows.removeViewImmediate(it) }
        owner?.close()
        view = null
        owner = null
        state = null
    }
}

@Composable
private fun ScreenshotSchedulePanel(
    state: ScreenshotScheduleState,
    modifier: Modifier,
    onDismiss: () -> Unit,
    onConfirm: (CampusCard) -> Unit,
) {
    val colors = LocalEncoColors.current
    val draft = state as? ScreenshotScheduleState.Preview
    val saving = draft?.saving == true
    Column(
        modifier
            .floatingSurface(RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState())
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ControlIcon(ControlSymbol.CALENDAR, Modifier.size(17.dp), colors.accent)
            EncoText(stringResource(R.string.screenshot_schedule_title), size = 14.sp, weight = FontWeight.SemiBold, color = colors.accent)
        }
        when (state) {
            ScreenshotScheduleState.Loading -> {
                EncoText(stringResource(R.string.screenshot_schedule_working))
            }

            is ScreenshotScheduleState.Notice -> {
                EncoText(stringResource(state.message))
            }

            is ScreenshotScheduleState.Preview -> {
                val card = state.card
                val event = card.content as CampusCardContent.CalendarEvent
                val datePattern = stringResource(R.string.screenshot_schedule_date_format)
                val date = LocalDate.parse(checkNotNull(card.date)).format(DateTimeFormatter.ofPattern(datePattern))
                val clock = campusEventTime(card.time, event.endTime)
                EncoText(card.title, size = 20.sp, weight = FontWeight.Bold)
                EncoText(listOfNotNull(date, clock).joinToString(" · "), color = colors.accent, weight = FontWeight.SemiBold)
                if (event.location.isNotBlank()) EncoText(event.location, color = colors.muted)
                if (card.detail.isNotBlank()) EncoText(card.detail, size = 13.sp, color = colors.muted)
                if (state.failed) EncoText(stringResource(R.string.screenshot_schedule_save_failed), color = colors.error)
            }

            is ScreenshotScheduleState.Saved -> {
                EncoText(stringResource(R.string.screenshot_schedule_saved), color = colors.positive, weight = FontWeight.SemiBold)
                EncoText(state.card.title, size = 20.sp, weight = FontWeight.Bold)
                if (state.conflicts.isNotEmpty()) {
                    EncoText(
                        stringResource(R.string.screenshot_schedule_conflicts, state.conflicts.size),
                        color = colors.warning,
                        weight = FontWeight.SemiBold,
                    )
                    for (conflict in state.conflicts) {
                        val kind = if (conflict.isCourse) R.string.enco_tab_course else R.string.screenshot_schedule_conflict_event
                        EncoText(
                            stringResource(
                                R.string.screenshot_schedule_conflict_entry,
                                stringResource(kind),
                                conflict.title,
                                campusEventTime(conflict.start, conflict.end).orEmpty(),
                            ),
                            color = colors.muted,
                            size = 13.sp,
                        )
                    }
                }
                val event = state.card.content as CampusCardContent.CalendarEvent
                val missingTime =
                    when {
                        state.card.time == null -> R.string.screenshot_schedule_missing_start
                        event.endTime == null -> R.string.screenshot_schedule_missing_end
                        else -> null
                    }
                if (missingTime != null) EncoText(stringResource(missingTime), color = colors.warning, size = 13.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            PreviewAction(
                if (state is ScreenshotScheduleState.Notice || state is ScreenshotScheduleState.Saved) {
                    R.string.screenshot_schedule_close
                } else {
                    R.string.schedule_cancel
                },
                enabled = !saving,
                onClick = onDismiss,
            )
            if (draft != null) {
                PreviewAction(
                    if (saving) R.string.screenshot_schedule_saving else R.string.screenshot_schedule_confirm,
                    primary = true,
                    enabled = !saving,
                    onClick = { onConfirm(draft.card) },
                )
            }
        }
    }
}

@Composable
private fun PreviewAction(
    label: Int,
    enabled: Boolean,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (primary && enabled) colors.accent else colors.inset)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val color = if (primary && enabled) colors.onAccent else colors.text
        EncoText(stringResource(label), color = color, size = 13.sp, weight = FontWeight.SemiBold)
    }
}
