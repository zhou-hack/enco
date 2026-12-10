package xyz.her3.enco.ui.demo

import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.her3.enco.R
import xyz.her3.enco.device.demo.DemoRecordService
import xyz.her3.enco.memory.SkillStore
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.EncoContentPage
import xyz.her3.enco.ui.motion.pressScale
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors

private data class DemoApp(
    val packageName: String,
    val label: String,
)

/** 选择要演示的应用，并查看或删除已保存的技能。 */
@Composable
internal fun DemoPickScreen(
    canRecord: Boolean,
    canListApps: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalEncoColors.current
    val skillStore = remember { SkillStore(context) }
    val skills by skillStore.skills.collectAsState()
    var apps by remember { mutableStateOf<List<DemoApp>?>(null) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(canListApps) {
        apps =
            if (!canListApps) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        context.packageManager
                            .queryIntentActivities(launcher, 0)
                            .mapNotNull { entry -> entry.activityInfo?.packageName }
                            .filter { it != context.packageName }
                            .distinct()
                            .map { DemoApp(it, appName(context.packageManager, it)) }
                            .sortedBy { it.label }
                    } catch (error: RuntimeException) {
                        emptyList()
                    }
                }
            }
        loading = false
    }
    EncoContentPage {
        EncoText(stringResource(R.string.demo_pick_title), size = 26.sp, weight = FontWeight.Bold)
        EncoText(stringResource(R.string.demo_pick_intro), color = colors.muted, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
        if (!canRecord) {
            EncoText(stringResource(R.string.demo_pick_requires_control), color = colors.warning)
        }
        if (!canListApps) {
            EncoText(stringResource(R.string.demo_pick_requires_apps), color = colors.warning)
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchField(query, onChange = { query = it })
            val list = apps ?: emptyList()
            val shown = list.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
            when {
                loading -> {
                    EncoText(stringResource(R.string.demo_pick_loading), color = colors.muted)
                }

                list.isEmpty() -> {
                    EncoText(stringResource(R.string.demo_pick_empty), color = colors.muted)
                }

                else -> {
                    shown.forEach { app ->
                        AppRow(app.label, enabled = canRecord) {
                            if (DemoRecordService.canStart()) DemoRecordService.start(context, app.packageName)
                        }
                    }
                }
            }
            if (skills.isNotEmpty()) {
                EncoText(stringResource(R.string.demo_skills_title), weight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                skills.forEach { skill ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.panel)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            EncoText(skill.name, weight = FontWeight.SemiBold)
                            EncoText(skill.trigger, size = 12.sp, color = colors.muted)
                        }
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) {
                                scope.launch { skillStore.delete(skill.id) }
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            ControlIcon(ControlSymbol.CLOSE, Modifier.size(14.dp), colors.muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    onChange: (String) -> Unit,
) {
    val colors = LocalEncoColors.current
    val label = stringResource(R.string.demo_pick_search)
    BasicTextField(
        value,
        onChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label }
                .background(colors.inset, RoundedCornerShape(10.dp))
                .padding(10.dp),
        textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.accent),
        singleLine = true,
        decorationBox = { input ->
            Box {
                if (value.isEmpty()) EncoText(label, color = colors.muted, size = 16.sp)
                input()
            }
        },
    )
}

@Composable
private fun AppRow(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalEncoColors.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.panel)
            .pressScale(enabled = enabled, interaction = interaction)
            .clickable(interactionSource = interaction, enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EncoText(label, Modifier.weight(1f), color = if (enabled) colors.text else colors.muted)
        ControlIcon(ControlSymbol.NEXT, Modifier.size(16.dp), colors.muted)
    }
}

private fun appName(
    manager: PackageManager,
    packageName: String,
): String =
    try {
        manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
    } catch (error: PackageManager.NameNotFoundException) {
        packageName
    }
