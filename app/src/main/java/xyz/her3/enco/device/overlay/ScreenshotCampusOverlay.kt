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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.her3.enco.R
import xyz.her3.enco.campus.ScreenshotImportResult
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.campus.ScreenshotCampusDraft
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.campus.CampusCapturePanel
import xyz.her3.enco.ui.campus.CampusPreviewCards
import xyz.her3.enco.ui.campus.CampusScheduleWarnings
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.EncoTheme
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.time.LocalDate
import kotlin.math.roundToInt

internal sealed interface ScreenshotCampusState {
    data object Loading : ScreenshotCampusState

    data class Preview(
        val draft: ScreenshotCampusDraft,
        val saving: Boolean = false,
        val failed: Boolean = false,
        /** 发给模型之前，在本机遮盖的敏感内容处数。 */
        val redactedCount: Int = 0,
        /** 没能读取屏幕控件，这张截图未经遮盖检查。 */
        val unchecked: Boolean = false,
    ) : ScreenshotCampusState

    data class Notice(
        val message: Int,
    ) : ScreenshotCampusState

    data class Saved(
        val result: ScreenshotImportResult,
        val redactedCount: Int = 0,
    ) : ScreenshotCampusState
}

internal class ScreenshotCampusOverlay(
    private val context: Context,
    accessibilityWindow: Boolean,
    private val onDismiss: () -> Unit,
    private val onConfirm: () -> Unit,
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var view: ComposeView? = null
    private var owner: OverlayContentOwner? = null
    private var hidden = false
    private var maxHeight by mutableStateOf(420.dp)
    var state by mutableStateOf<ScreenshotCampusState?>(null)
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
                title = context.getString(R.string.screenshot_campus_title)
            }

    fun show(next: ScreenshotCampusState): Boolean {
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
                        ScreenshotCampusPanel(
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
            Log.w("enco.device", "无法显示截图识别浮层：${error.javaClass.simpleName}")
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
private fun ScreenshotCampusPanel(
    state: ScreenshotCampusState,
    modifier: Modifier,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val draft = state as? ScreenshotCampusState.Preview
    val saving = draft?.saving == true
    val finished = state is ScreenshotCampusState.Notice || state is ScreenshotCampusState.Saved
    CampusCapturePanel(
        R.string.screenshot_campus_title,
        ControlSymbol.CAPTURE,
        modifier,
        finished = finished,
        saving = saving,
        onDismiss = onDismiss,
        onConfirm = onConfirm.takeIf { draft != null },
    ) {
        when (state) {
            ScreenshotCampusState.Loading -> {
                EncoText(stringResource(R.string.screenshot_campus_working))
            }

            is ScreenshotCampusState.Notice -> {
                EncoText(stringResource(state.message))
            }

            is ScreenshotCampusState.Preview -> {
                val today = LocalDate.now()
                CampusPreviewCards(
                    R.string.enco_tab_course,
                    state.draft.timetable
                        ?.courses
                        .orEmpty(),
                    today,
                )
                CampusPreviewCards(
                    R.string.campus_board_important_dates,
                    state.draft.cards.filter { it.content is CampusCardContent.CalendarEvent },
                    today,
                )
                CampusPreviewCards(
                    R.string.campus_board_parcels,
                    state.draft.cards.filter { it.content is CampusCardContent.Parcel },
                    today,
                )
                CampusPreviewCards(
                    R.string.campus_board_tasks,
                    CampusCardScope.TASK.select(state.draft.cards, today),
                    today,
                )
                if (state.draft.unreadable > 0) {
                    EncoText(stringResource(R.string.screenshot_campus_unreadable, state.draft.unreadable), color = colors.warning)
                }
                if (state.failed) EncoText(stringResource(R.string.screenshot_schedule_save_failed), color = colors.error)
                if (state.redactedCount > 0) {
                    EncoText(stringResource(R.string.privacy_redacted_notice, state.redactedCount), color = colors.muted)
                }
                if (state.unchecked) {
                    EncoText(stringResource(R.string.privacy_capture_unchecked), color = colors.warning)
                }
            }

            is ScreenshotCampusState.Saved -> {
                val result = state.result
                if (result.tasks == 0 || result.courses.courses > 0 || result.events > 0 || result.parcels > 0) {
                    EncoText(
                        stringResource(R.string.screenshot_campus_saved, result.courses.courses, result.events, result.parcels),
                        color = colors.positive,
                        weight = FontWeight.SemiBold,
                    )
                }
                if (result.tasks > 0) {
                    EncoText(
                        stringResource(R.string.screenshot_campus_tasks_saved, result.tasks),
                        color = colors.positive,
                        weight = FontWeight.SemiBold,
                    )
                }
                if (result.courses.periods > 0) {
                    EncoText(stringResource(R.string.screenshot_campus_periods_added, result.courses.periods), color = colors.muted)
                }
                for (warning in result.warnings) CampusScheduleWarnings(warning)
            }
        }
    }
}
