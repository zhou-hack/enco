package xyz.her3.enco.ui.relay

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import xyz.her3.enco.R
import xyz.her3.enco.relay.RelayFile
import xyz.her3.enco.ui.share.ShareSummaryActivity
import java.io.File
import java.util.UUID

internal enum class RelayFileAction { OPEN, SAVE }

internal typealias RelayFileHandler = (RelayFile, RelayFileAction) -> Unit

internal fun relayMime(
    name: String,
    lookup: (String) -> String?,
): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "md", "markdown", "log" -> "text/plain"
        "" -> "*/*"
        else -> lookup(ext) ?: "*/*"
    }
}

internal fun relayViewer(
    context: Context,
    name: String,
    bytes: ByteArray,
): Intent {
    val root = File(context.cacheDir, "relay-open")
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    val ext = name.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,16}")) }
    val file = File(root, UUID.randomUUID().toString() + (ext?.let { "." + it } ?: ""))
    check(root.isDirectory || root.mkdirs())
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(context, context.packageName + ".relay.files", file, name)
    val mime = relayMime(name) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
    val view =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            clipData = ClipData.newRawUri(name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    val self = ComponentName(context, ShareSummaryActivity::class.java)
    if (context.packageManager
            .queryIntentActivities(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            .none { it.activityInfo.packageName != context.packageName }
    ) {
        throw android.content.ActivityNotFoundException()
    }
    return Intent
        .createChooser(view, context.getString(R.string.relay_open_with))
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(self))
}
