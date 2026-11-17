package xyz.her3.enco.device.service

import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun resolveTaskApps(
    manager: PackageManager,
    names: List<String>,
    ownPackage: String,
): Map<String, String>? =
    withContext(Dispatchers.IO) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installed =
            manager
                .queryIntentActivities(launcher, 0)
                .mapNotNull { result ->
                    val pkg = result.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == ownPackage) return@mapNotNull null
                    pkg to result.loadLabel(manager).toString()
                }.distinctBy { it.first }
        val resolved = linkedMapOf<String, String>()
        for (name in names) {
            val match = matchInstalledTaskApp(installed, name) ?: return@withContext null
            resolved[match.first] = match.second
        }
        resolved.takeIf { it.isNotEmpty() }
    }

internal fun matchInstalledTaskApp(
    installed: List<Pair<String, String>>,
    name: String,
): Pair<String, String>? {
    val query = name.trim()
    val alias = appAliases[query.lowercase()] ?: query
    installed.firstOrNull { it.first.equals(alias, ignoreCase = true) }?.let { return it }
    val labels = installed.filter { it.second.equals(alias, ignoreCase = true) }
    if (labels.isNotEmpty()) return labels.singleOrNull()
    return installed.filter { it.first.substringAfterLast('.').equals(alias, ignoreCase = true) }.singleOrNull()
}

private val appAliases =
    mapOf(
        "设置" to "com.android.settings",
        "設定" to "com.android.settings",
        "系统设置" to "com.android.settings",
        "settings" to "com.android.settings",
        "ig" to "com.instagram.android",
        "instagram" to "com.instagram.android",
        "微信" to "com.tencent.mm",
        "wechat" to "com.tencent.mm",
        "gmail" to "com.google.android.gm",
    )
