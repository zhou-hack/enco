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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import xyz.her3.enco.R
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.relay.RELAY_FILE_LIMIT
import xyz.her3.enco.relay.RelayEvent
import xyz.her3.enco.relay.RelayFile
import xyz.her3.enco.relay.RelayMessage
import xyz.her3.enco.ui.ControlIcon
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatBubble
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

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun safeName(name: String): Boolean =
    name.isNotBlank() && name == name.trim() && !name.startsWith('.') &&
        name.none { it.isISOControl() || it in "/\\:" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

internal fun RelayMessage.localNames(): List<String> =
    if (role != "assistant") {
        emptyList()
    } else {
        artifacts
            .filter { it.string("kind") == "local" }
            .mapNotNull { it.string("name") }
            .filter(::safeName)
            .distinct()
    }

internal fun RelayMessage.sharedFiles(): List<RelayFile> {
    if (role != "assistant" || clientMessageId.isNullOrBlank()) return emptyList()
    return artifacts
        .mapNotNull { item ->
            if (item.string("kind") != "file") return@mapNotNull null
            val file =
                try {
                    encoJson.decodeFromJsonElement<RelayFile>(item)
                } catch (_: SerializationException) {
                    return@mapNotNull null
                }
            file.takeIf {
                safeName(it.name) && it.size in 0L..RELAY_FILE_LIMIT.toLong() &&
                    it.id.matches(Regex("[a-f0-9-]{36}")) && it.sha256?.matches(Regex("[a-f0-9]{64}")) == true &&
                    it.expiresAt != null && it.expiresAt in 1..Long.MAX_VALUE / 1000
            }
        }.distinctBy { it.id }
}

@Composable
internal fun RelayMessageBubble(
    message: RelayMessage,
    busy: Boolean,
    onFile: RelayFileHandler,
) {
    val files = remember(message) { message.sharedFiles() }
    val now =
        produceState(System.currentTimeMillis(), files) {
            for (expiry in files
                .filterNot { it.expired }
                .mapNotNull { it.expiresAt }
                .distinct()
                .sorted()) {
                delay((expiry * 1000 - System.currentTimeMillis()).coerceAtLeast(0))
                value = System.currentTimeMillis()
            }
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChatBubble(message.content, user = message.role == "user")
        RelayArtifacts(
            files.map { RelayArtifact(it.name, it.size, true, it.expired || (it.expiresAt ?: 0) <= now.value / 1000) },
            message.localNames(),
            busy,
        ) { index, action -> onFile(files[index], action) }
    }
}

internal fun editedFiles(events: List<RelayEvent>): List<String> {
    val calls = mutableSetOf<Pair<String?, String>>()
    val names = linkedSetOf<String>()
    for (event in events) {
        val payload = event.payload
        val key = payload.string("agent_id") to (payload.string("call_id") ?: continue)
        when (event.type) {
            "tool_call" -> {
                calls.remove(key)
                if (payload.string("name") == "edit_file") calls.add(key)
            }

            "tool_result" -> {
                if (!calls.remove(key)) continue
                val result = payload["result"] as? JsonObject ?: continue
                val data = result["data"] as? JsonObject ?: continue
                if (result["ok"] != JsonPrimitive(true) || data["changed"] != JsonPrimitive(true)) continue
                val path = data.string("path")?.replace('\\', '/') ?: continue
                if (path.split('/').all(::safeName)) names.add(path.substringAfterLast('/'))
            }
        }
    }
    return names.toList()
}

/**
 * 本次任务的产物。交付文件可以下载；电脑改过的其他文件只列出路径。
 */
@Composable
internal fun RelayArtifacts(
    files: List<RelayArtifact>,
    edited: List<String>,
    busy: Boolean,
    onFile: (Int, RelayFileAction) -> Unit,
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
                enabled = file.downloadable && !busy && !file.expired,
                action =
                    when {
                        !file.downloadable || file.expired -> null
                        isRelayImage(file.name) -> R.string.relay_preview
                        else -> R.string.relay_open_file
                    },
                onAction = { onFile(index, RelayFileAction.OPEN) },
                onSave = { onFile(index, RelayFileAction.SAVE) },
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
    onSave: () -> Unit = {},
) {
    val colors = LocalEncoColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.inset.copy(alpha = .5f))
            .then(if (action != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onAction) else Modifier)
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
                stringResource(R.string.relay_download),
                Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onSave).padding(vertical = 8.dp),
                size = 12.sp,
                color = if (enabled) colors.accent else colors.muted,
            )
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
