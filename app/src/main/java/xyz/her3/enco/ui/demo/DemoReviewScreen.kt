package xyz.her3.enco.ui.demo

import android.content.Context
import android.util.Log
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import xyz.her3.enco.R
import xyz.her3.enco.core.demo.DemoCompressor
import xyz.her3.enco.device.demo.DemoRecorder
import xyz.her3.enco.device.demo.DemoRecordingState
import xyz.her3.enco.device.demo.DemoReviewOutcome
import xyz.her3.enco.memory.SkillStore
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

/**
 * 示教录制结束后的确认页：核对步骤、命名技能，然后保存。
 */
@Composable
internal fun DemoReviewScreen(
    outcome: DemoReviewOutcome,
    onDone: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val scope = rememberCoroutineScope()
    val finished = DemoRecorder.state.value as? DemoRecordingState.Finished
    val initialSteps =
        remember(finished) {
            finished?.let { DemoCompressor.describe(DemoCompressor.compress(it.recording)) }.orEmpty()
        }
    var steps by remember(finished) { mutableStateOf(initialSteps) }
    var name by remember(finished) { mutableStateOf("") }
    var trigger by remember(finished) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val packageName = finished?.recording?.packageName.orEmpty()
    val canSave = packageName.isNotBlank() && steps.size >= 2 && name.isNotBlank() && trigger.isNotBlank() && !saving

    EncoContentPage {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(colors.accentTint),
                contentAlignment = Alignment.Center,
            ) {
                ControlIcon(ControlSymbol.CAPTURE, Modifier.size(18.dp), colors.accent)
            }
            EncoText(stringResource(R.string.demo_review_title), size = 22.sp, weight = FontWeight.Bold)
        }
        val failure =
            when (outcome) {
                DemoReviewOutcome.REVIEW -> null
                DemoReviewOutcome.TOO_FEW_STEPS -> R.string.demo_review_failed
                DemoReviewOutcome.APP_NOT_OPENED -> R.string.demo_review_app_not_opened
            } ?: if (finished == null) R.string.demo_review_failed else null
        if (failure != null) {
            EncoText(stringResource(failure), color = colors.muted)
            ActionButton(stringResource(R.string.demo_review_back), enabled = true, primary = true) { onDone() }
            return@EncoContentPage
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EncoText(stringResource(R.string.demo_review_intro), color = colors.muted)
            Field(
                label = stringResource(R.string.demo_review_name),
                value = name,
                placeholder = stringResource(R.string.demo_review_name_hint),
                onChange = { name = it.take(40) },
            )
            Field(
                label = stringResource(R.string.demo_review_trigger),
                value = trigger,
                placeholder = stringResource(R.string.demo_review_trigger_hint),
                onChange = { trigger = it.take(80) },
            )
            EncoText(
                stringResource(R.string.demo_review_steps, steps.size),
                weight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp),
            )
            steps.forEachIndexed { index, step ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.panel)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    EncoText("${index + 1}", color = colors.accent, weight = FontWeight.Bold)
                    EncoText(step, Modifier.weight(1f), size = 13.sp)
                    Box(
                        Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) {
                            if (steps.size > 1) steps = steps.filterIndexed { other, _ -> other != index }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        ControlIcon(ControlSymbol.CLOSE, Modifier.size(14.dp), colors.muted)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(stringResource(R.string.demo_review_discard), Modifier.weight(1f), enabled = !saving, primary = false) {
                    DemoRecorder.discard()
                    onDone()
                }
                ActionButton(stringResource(R.string.demo_review_save), Modifier.weight(1f), enabled = canSave, primary = true) {
                    saving = true
                    scope.launch {
                        try {
                            val saved =
                                SkillStore(context).save(
                                    name = name,
                                    trigger = trigger,
                                    appPackage = packageName,
                                    steps = steps,
                                )
                            if (saved == null) {
                                // 没有保存成功时留在这一页，让用户知道，不能直接关掉。
                                saveFailed = true
                                saving = false
                            } else {
                                DemoRecorder.discard()
                                onDone()
                            }
                        } catch (error: kotlinx.coroutines.CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Log.w("enco.demo", "保存示教技能失败：${error.javaClass.simpleName}")
                            saveFailed = true
                            saving = false
                        }
                    }
                }
            }
            if (saveFailed) EncoText(stringResource(R.string.demo_review_save_failed), color = colors.error)
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
) {
    val colors = LocalEncoColors.current
    EncoText(label, color = colors.muted, size = 12.sp)
    BasicTextField(
        value,
        onChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.inset, RoundedCornerShape(10.dp))
                .padding(10.dp),
        textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.accent),
        singleLine = true,
        decorationBox = { input ->
            Box {
                if (value.isEmpty()) EncoText(placeholder, color = colors.muted, size = 16.sp)
                input()
            }
        },
    )
}

@Composable
private fun ActionButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary && enabled) colors.accent else colors.inset)
            .pressScale(enabled = enabled, interaction = interaction)
            .clickable(interactionSource = interaction, enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        EncoText(
            label,
            color = if (primary && enabled) colors.onAccent else colors.text,
            weight = FontWeight.SemiBold,
        )
    }
}
