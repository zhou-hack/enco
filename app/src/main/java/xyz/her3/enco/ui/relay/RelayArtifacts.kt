package xyz.her3.enco.ui.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.her3.enco.R
import xyz.her3.enco.relay.RelayEvent
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.LocalEncoColors
import java.util.Locale

/** 产物卡片里的一项：要么是能下载的交付文件，要么是电脑改过但只在电脑上的文件。 */
internal data class RelayArtifact(
    val name: String,
    val size: Long?,
    val downloadable: Boolean,
    val expired: Boolean = false,
)

/**
 * 从一次任务的事件里找出电脑改过的文件路径。电脑用 edit_file 修改文件，
 * 路径在调用参数的 path 字段里。
 */
internal fun editedFiles(events: List<RelayEvent>): List<String> =
    events
        .filter { it.type == "tool_call" }
        .mapNotNull { event ->
            val call = event.payload["call"] as? JsonObject ?: return@mapNotNull null
            val name = (call["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            if (name != "edit_file") return@mapNotNull null
            val args = call["arguments"] as? JsonObject ?: return@mapNotNull null
            (args["path"] as? JsonPrimitive)?.content
        }.distinct()

/**
 * 本次任务的产物。交付文件可以下载；电脑改过的其他文件只列出路径。
 */
@Composable
internal fun RelayArtifacts(
    files: List<RelayArtifact>,
    edited: List<String>,
    busy: Boolean,
    onSave: (Int) -> Unit,
) {
    val colors = LocalEncoColors.current
    if (files.isEmpty() && edited.isEmpty()) return
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.panel)
            .border(1.dp, colors.line, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EncoText(stringResource(R.string.relay_artifacts), size = 14.sp, weight = FontWeight.SemiBold, color = colors.accent)
        files.forEachIndexed { index, file ->
            ArtifactRow(
                name = file.name,
                detail =
                    if (file.expired) {
                        stringResource(R.string.relay_expired_file)
                    } else {
                        file.size?.let { formatSize(it) } ?: fileType(file.name)
                    },
                enabled = !busy && !file.expired,
                action = if (file.expired) null else R.string.relay_download,
                onAction = { onSave(index) },
            )
        }
        edited
            .filter { path -> files.none { it.name == path.substringAfterLast('/') } }
            .forEach { path ->
                ArtifactRow(
                    name = path,
                    detail = stringResource(R.string.relay_artifact_on_computer),
                    enabled = false,
                    action = null,
                    onAction = {},
                )
            }
    }
}

@Composable
private fun ArtifactRow(
    name: String,
    detail: String,
    enabled: Boolean,
    action: Int?,
    onAction: () -> Unit,
) {
    val colors = LocalEncoColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.inset.copy(alpha = .5f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(34.dp).background(colors.accentTint, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ControlIcon(ControlSymbol.FILE, Modifier.size(17.dp), colors.accent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            EncoText(name, size = 14.sp, weight = FontWeight.Medium, maxLines = 1)
            EncoText(detail, size = 11.sp, color = colors.muted, maxLines = 1)
        }
        if (action != null) {
            EncoText(
                stringResource(action),
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (enabled) colors.accent else colors.inset)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onAction)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                size = 12.sp,
                color = if (enabled) colors.onAccent else colors.muted,
                weight = FontWeight.SemiBold,
            )
        }
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024)
}

private fun fileType(name: String): String =
    when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
        "md", "txt" -> "文本"
        "pdf" -> "PDF"
        "docx", "doc" -> "Word"
        "xlsx", "xls", "csv" -> "表格"
        "pptx", "ppt" -> "演示文稿"
        "png", "jpg", "jpeg", "webp", "gif" -> "图片"
        "zip", "rar", "7z" -> "压缩包"
        else -> "文件"
    }
